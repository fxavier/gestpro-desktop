package mz.gestpro.compras;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashSet;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;

/** Os limites do contrato para os pedidos deste módulo. */
final class Campos {
    static final String FALTA = "É obrigatório.";
    /** Conta caracteres e não unidades UTF-16, e recusa o carácter nulo e os substitutos soltos, que a base não aceita. */
    private static final String CARACTER = "[^\\x00\\p{Cs}]";
    static final String DE_1_A_100 = CARACTER + "{1,100}", DE_1_A_100_INVALIDO = "Use 1 a 100 caracteres, sem o carácter nulo.";
    static final String PRECO = "[0-9]{1,12}(\\.[0-9]{1,2})?", PRECO_INVALIDO = "Indique um valor com até 2 casas decimais.";

    static final String PRECO_POSITIVO = "(?=.*[1-9])" + PRECO, PRECO_POSITIVO_INVALIDO = "Indique um preço maior do que zero, com até 2 casas decimais.";
    static final String PRAZO_INVALIDO = "Tem de ser de 1 a 365 dias.";
    static final String DE_1_A_30 = CARACTER + "{1,30}", DE_1_A_30_INVALIDO = "Use 1 a 30 caracteres, sem o carácter nulo.";
    static final String DE_1_A_200 = CARACTER + "{1,200}", DE_1_A_200_INVALIDO = "Use 1 a 200 caracteres, sem o carácter nulo.";
    static final String DE_1_A_500 = CARACTER + "{1,500}", DE_1_A_500_INVALIDO = "Use 1 a 500 caracteres, sem o carácter nulo.";
    static final String DE_10_A_2000 = CARACTER + "{10,2000}", DE_10_A_2000_INVALIDO = "Use 10 a 2000 caracteres, sem o carácter nulo.";
    static final String ATE_2000 = CARACTER + "{0,2000}", ATE_2000_INVALIDO = "No máximo 2000 caracteres, sem o carácter nulo.";
    static final String QUANTIDADE = "(?=.*[1-9])[0-9]{1,10}(\\.[0-9]{1,4})?", QUANTIDADE_INVALIDA = "Indique uma quantidade maior do que zero, com até 4 casas decimais.";
    static final String QUANTIDADE_OU_ZERO = "[0-9]{1,10}(\\.[0-9]{1,4})?", QUANTIDADE_OU_ZERO_INVALIDA = "Indique uma quantidade com até 4 casas decimais.";
    static final String TAXA = "0(\\.[0-9]{1,6})?", TAXA_INVALIDA = "Indique a taxa como fracção, por exemplo 0.16.";
    static final String SEM_LINHAS = "Tem de ter pelo menos uma linha.", LINHAS_A_MAIS = "Tem no máximo 200 linhas.";
    static final int POR_PAGINA = 50;

    /** Os parâmetros das listas. A página vem em texto para um valor errado ter a mensagem daqui. */
    record Filtro(@Pattern(regexp = CARACTER + "{0,100}", message = "No máximo 100 caracteres, sem o carácter nulo.") String pesquisa,
        @Pattern(regexp = "100000|[0-9]{1,5}", message = "Tem de ser um número de 0 a 100000.") String pagina) {

        Filtro {
            pesquisa = aparar(pesquisa);
        }

        long saltar() {
            return pagina == null ? 0 : Long.parseLong(pagina) * POR_PAGINA;
        }
    }

    record Motivo(@NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String motivo) {
        Motivo {
            motivo = aparar(motivo);
        }
    }

    record Decisao(@NotNull(message = FALTA) @Min(value = 1, message = "Tem de ser 1 ou mais.") Integer nivel, @NotNull(message = FALTA) Boolean aprovada,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        Decisao {
            observacoes = aparar(observacoes);
        }

        Aprovacoes.Decisao lida() {
            return new Aprovacoes.Decisao(nivel, aprovada, observacoes);
        }
    }

    private Campos() {}

    /** Vazio vale como ausente. */
    static String aparar(String texto) {
        if (texto == null) return null;
        var aparado = texto.strip();
        return aparado.isEmpty() ? null : aparado;
    }

    /** Sempre com 2 casas, para dois valores iguais serem iguais. */
    static BigDecimal dinheiro(String valor) {
        return new BigDecimal(valor).setScale(2);
    }

    static BigDecimal quantidade(String valor) {
        return new BigDecimal(valor).setScale(4);
    }

    /** Ao milissegundo, como a base guarda: repetir o pedido tem de dar o mesmo. */
    static Instant instante(Instant data) {
        dia(Maputo.dia(data));
        return data.truncatedTo(ChronoUnit.MILLIS);
    }

    /** De 2000 a 2100, como nos outros documentos. Nulo fica nulo. */
    static LocalDate dia(LocalDate dia) {
        if (dia != null && (dia.getYear() < 2000 || dia.getYear() > 2100)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return dia;
    }

    static void semRepetir(Collection<?> valores) {
        if (new HashSet<>(valores).size() != valores.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }
}
