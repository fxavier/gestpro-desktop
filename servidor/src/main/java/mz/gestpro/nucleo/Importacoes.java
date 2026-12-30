package mz.gestpro.nucleo;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/** Ler um .csv ou .xlsx e gravá-lo, tudo ou nada. O formato e as colunas estão em docs/contratos/importacao.md. */
public interface Importacoes {
    enum Tipo { PRODUTOS, CLIENTES, FORNECEDORES, STOCK_INICIAL }

    record Coluna(String nome, boolean obrigatoria) {}

    record Pedido(
        @NotNull(message = "É obrigatório.") @Pattern(regexp = "[^\\x00\\p{Cs}]{1,200}", message = "Use 1 a 200 caracteres, sem o carácter nulo.") String nomeFicheiro,
        @NotNull(message = "É obrigatório.") byte[] conteudo, @NotNull(message = "É obrigatório.") Boolean simular) {}

    /** @param coluna falta quando o erro é da linha inteira ou do cabeçalho */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Erro(int linha, String coluna, String mensagem) {}

    record Resultado(int linhas, int gravadas, List<Erro> erros) {}

    /** Uma linha com dados. Cada leitura que não consegue ler recusa a coluna e devolve {@code null}, tal como uma célula vazia. */
    interface Linha {
        int numero();

        String texto(String coluna);

        /** Sem separador de milhares e com ponto decimal, como os pedidos da API. */
        String decimal(String coluna);

        Boolean simOuNao(String coluna);

        /** O valor que corresponde ao que está escrito, sem ligar a maiúsculas nem acentos. As chaves são as do contrato. */
        String escolha(String coluna, Map<String, String> opcoes);

        /** Só fica o primeiro erro de cada coluna: os seguintes são quase sempre consequência dele. */
        void recusar(String coluna, String mensagem);

        /** As regras de quem cria à mão. {@code colunas} dá a coluna dos campos com outro nome. */
        void validar(Object dados, Map<String, String> colunas);
    }

    /**
     * Na transacção de quem chama. Recusa com {@code FICHEIRO_ILEGIVEL} ou {@code IMPORTACAO_REPETIDA}. Fica uma importação de cada tipo
     * a correr de cada vez, para duas não gravarem as mesmas chaves por ordens diferentes.
     *
     * @param preparar confere as linhas todas, recusando as erradas, sem gravar nada, e devolve o que grava. Isso só corre se nenhuma
     *                 linha tiver erros e não for uma simulação, e recebe o id da importação
     */
    Resultado importar(Tipo tipo, Pedido pedido, UUID autor, List<Coluna> colunas, Function<List<Linha>, Consumer<UUID>> preparar);

    /** Recusa a segunda linha, e as seguintes, com os mesmos valores nestas colunas. */
    static void semRepetir(List<Linha> linhas, String... colunas) {
        var vistas = new HashMap<List<String>, Integer>();
        for (var l : linhas) {
            var chave = Stream.of(colunas).map(l::texto).toList();
            if (chave.stream().anyMatch(Objects::isNull)) continue;
            var primeira = vistas.putIfAbsent(chave, l.numero());
            if (primeira != null) l.recusar(colunas[0], "Repetido: já está na linha " + primeira + ".");
        }
    }
}
