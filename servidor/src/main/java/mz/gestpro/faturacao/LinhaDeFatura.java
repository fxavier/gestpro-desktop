package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.jooq.Record;

/** Uma linha com as contas feitas e as escalas da base, para duas linhas iguais serem iguais. */
public record LinhaDeFatura(UUID produto, String descricao, BigDecimal quantidade, BigDecimal precoUnitario, BigDecimal desconto, BigDecimal taxaIva,
        String motivoIsencao, BigDecimal subtotal, BigDecimal iva, BigDecimal total) {

    /** O que o {@code trim} do JavaScript tira das pontas. O {@code strip} do Java tira outros, e o motivo entra no hash. */
    private static final String BRANCO = "[\\t-\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+";
    private static final Pattern APARAR = Pattern.compile("\\A" + BRANCO + "|" + BRANCO + "\\z");

    /** Arredonda por linha, a 2 casas e meio para cima; o IVA incide sobre o subtotal já arredondado. O documento só soma. */
    static LinhaDeFatura calcular(UUID produto, String descricao, BigDecimal quantidade, BigDecimal precoUnitario, BigDecimal desconto, BigDecimal taxaIva, String motivoIsencao) {
        motivoIsencao = motivoIsencao == null ? "" : APARAR.matcher(motivoIsencao).replaceAll("");
        var isenta = taxaIva.signum() == 0;
        if (isenta && motivoIsencao.isEmpty()) throw new Recusa(CodigoErro.MOTIVO_ISENCAO_EM_FALTA);
        var base = quantidade.multiply(precoUnitario).subtract(desconto);
        if (base.signum() < 0) throw new Recusa(CodigoErro.DESCONTO_EXCEDE_A_LINHA);
        var subtotal = base.setScale(2, RoundingMode.HALF_UP);
        var iva = subtotal.multiply(taxaIva).setScale(2, RoundingMode.HALF_UP);
        return new LinhaDeFatura(produto, descricao, quantidade.setScale(4), precoUnitario.setScale(2), desconto.setScale(2), taxaIva.setScale(6),
            isenta ? motivoIsencao : null, subtotal, iva, subtotal.add(iva));
    }

    static Set<BigDecimal> taxas(List<LinhaDeFatura> linhas) {
        return linhas.stream().map(LinhaDeFatura::taxaIva).collect(Collectors.toSet());
    }

    LinhaDeFatura comIva(BigDecimal outro) {
        return new LinhaDeFatura(produto, descricao, quantidade, precoUnitario, desconto, taxaIva, motivoIsencao, subtotal, outro, subtotal.add(outro));
    }

    static LinhaDeFatura de(Record r) {
        return new LinhaDeFatura(r.field("produto") == null ? null : r.get("produto", UUID.class), r.get("descricao", String.class), r.get("quantidade", BigDecimal.class),
            r.get("preco_unitario", BigDecimal.class), r.get("desconto", BigDecimal.class), r.get("taxa_iva", BigDecimal.class), r.get("motivo_isencao", String.class),
            r.get("subtotal", BigDecimal.class), r.get("iva", BigDecimal.class), r.get("total", BigDecimal.class));
    }

    /** Preenche o registo de uma linha de qualquer documento. O que for só dessa espécie fica para quem chama. */
    <R extends Record> R em(R registo, int ordem) {
        var campos = new HashMap<String, Object>();
        campos.put("ordem", ordem);
        campos.put("produto", produto);
        campos.put("descricao", descricao);
        campos.put("quantidade", quantidade);
        campos.put("preco_unitario", precoUnitario);
        campos.put("desconto", desconto);
        campos.put("taxa_iva", taxaIva);
        campos.put("motivo_isencao", motivoIsencao);
        campos.put("subtotal", subtotal);
        campos.put("iva", iva);
        campos.put("total", total);
        registo.fromMap(campos);
        return registo;
    }
}
