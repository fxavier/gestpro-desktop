package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;

/**
 * O hash do gespro, octeto a octeto: SHA-256 do {@code JSON.stringify} do documento seguido do hash do anterior da
 * mesma série. Mudar aqui um carácter invalida todas as faturas já emitidas.
 */
final class HashDaFatura {
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private HashDaFatura() {}

    /** @param anterior hash do documento anterior da série, ou vazio no primeiro */
    static String calcular(String serializacao, String anterior) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((serializacao + anterior).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String serializar(String numero, Instant dataEmissao, String nuitEmitente, String nuitCliente, BigDecimal subtotal, BigDecimal iva, BigDecimal total, List<LinhaDeFatura> linhas) {
        return lista(texto(numero), texto("FATURA"), texto("MZN"), texto(ISO.format(dataEmissao)), texto(nuitEmitente), texto(nuitCliente),
            decimal(subtotal), decimal(iva), decimal(total),
            linhas.stream().map(l -> lista(texto(l.descricao()), decimal(l.quantidade()), decimal(l.precoUnitario()), decimal(l.desconto()), decimal(l.taxaIva()),
                decimal(l.subtotal()), decimal(l.iva()), decimal(l.total()), texto(l.motivoIsencao() == null ? "" : l.motivoIsencao())))
                .collect(Collectors.joining(",", "[", "]")));
    }

    private static String lista(String... campos) {
        return "[" + String.join(",", campos) + "]";
    }

    private static String decimal(BigDecimal valor) {
        return texto(valor.stripTrailingZeros().toPlainString());
    }

    /** Só escapa o que o JavaScript escapa: aspas, barra invertida e os controlos abaixo de U+0020. */
    private static String texto(String valor) {
        var s = new StringBuilder("\"");
        for (var c : valor.toCharArray())
            switch (c) {
                case '"' -> s.append("\\\"");
                case '\\' -> s.append("\\\\");
                case '\b' -> s.append("\\b");
                case '\f' -> s.append("\\f");
                case '\n' -> s.append("\\n");
                case '\r' -> s.append("\\r");
                case '\t' -> s.append("\\t");
                default -> { if (c < 0x20) s.append("\\u%04x".formatted((int) c)); else s.append(c); }
            }
        return s.append('"').toString();
    }
}
