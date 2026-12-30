package mz.gestpro.faturacao;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;

/** O que os pedidos e as respostas dos vários documentos têm em comum. */
final class Campos {
    static final String FALTA = "É obrigatório.", PRECO = "[0-9]{1,12}(\\.[0-9]{1,2})?", DUAS_CASAS = "Indique um valor com até 2 casas decimais.";
    static final String QUANTIDADE = "[0-9]{1,10}(\\.[0-9]{1,4})?", QUATRO_CASAS = "Indique uma quantidade com até 4 casas decimais.", POSITIVO = "Tem de ser maior do que zero.";
    static final String TAXA = "0(\\.[0-9]{1,6})?", FRACCAO = "Indique a taxa como fracção, por exemplo 0.16.";
    static final String ATE_500 = "Tem no máximo 500 caracteres.", DE_1_A_500 = "Tem de ter entre 1 e 500 caracteres.", DE_5_A_500 = "Tem de ter entre 5 e 500 caracteres.";

    /** Os anos de um documento no gespro: de 2000 a 2100. */
    private static final Instant DESDE = Instant.parse("2000-01-01T00:00:00Z"), ATE = Instant.parse("2101-01-01T00:00:00Z");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(UUID produto, String descricao, String quantidade, String precoUnitario, String desconto, String taxaIva, String motivoIsencao, String subtotal, String iva, String total) {
        static Linha de(LinhaDeFatura l) {
            return new Linha(l.produto(), l.descricao(), l.quantidade().toPlainString(), l.precoUnitario().toPlainString(), l.desconto().toPlainString(),
                l.taxaIva().stripTrailingZeros().toPlainString(), l.motivoIsencao(), l.subtotal().toPlainString(), l.iva().toPlainString(), l.total().toPlainString());
        }
    }

    private Campos() {}

    /** Ao milissegundo, como a base guarda e como entra no hash. */
    static Instant data(Instant data) {
        if (data.isBefore(DESDE) || !data.isBefore(ATE)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return data.truncatedTo(ChronoUnit.MILLIS);
    }

    /** O PostgreSQL não guarda o carácter nulo, e meio par substituto mudava ao gravar: o hash deixava de bater. */
    static String guardavel(String texto) {
        if (texto != null && (texto.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(texto))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return texto;
    }

    /** Em branco vale como ausente. */
    static String opcional(String texto) {
        return texto == null || texto.isBlank() ? null : guardavel(texto);
    }

    /** Em branco não vale, mas não se apara: o motivo de uma nota entra no hash como foi escrito. */
    static String obrigatorio(String texto) {
        if (texto.isBlank()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return guardavel(texto);
    }

    static void pagina(int pagina) {
        if (pagina < 0 || pagina > 100_000) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    static String pesquisa(String texto) {
        if (texto.length() > 100) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return guardavel(texto);
    }
}
