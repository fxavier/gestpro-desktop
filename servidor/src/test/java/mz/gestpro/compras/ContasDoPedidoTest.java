package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import mz.gestpro.compras.Pedidos.Linha;
import mz.gestpro.nucleo.ContasAPagar.PorTaxa;
import org.junit.jupiter.api.Test;

/** O que cada recepção fica a dever. Os valores são contas à mão; os de P3 a P5, as do cenário de paridade. */
class ContasDoPedidoTest {
    /** «quantidade preço desconto taxa». */
    private static List<Linha> linhas(String... linhas) {
        return Stream.of(linhas).map(l -> l.split(" ")).map(l -> linha(new BigDecimal(l[0]).setScale(4), new BigDecimal(l[1]).setScale(2), new BigDecimal(l[2]).setScale(2), l[3])).toList();
    }

    private static Linha linha(BigDecimal quantidade, BigDecimal preco, BigDecimal desconto, String taxa) {
        return new Linha(null, "x", "un", quantidade, preco, desconto, new BigDecimal(taxa).setScale(6), null);
    }

    private static BigDecimal[] aceite(String quantidades) {
        return Arrays.stream(quantidades.split(" ")).map(BigDecimal::new).toArray(BigDecimal[]::new);
    }

    /** «taxa base iva», por taxa. */
    private static List<String> divida(List<Linha> linhas, String antes, String depois) {
        return ContasDoPedido.divida(linhas, aceite(antes), aceite(depois)).stream().map(l -> l.taxa().stripTrailingZeros().toPlainString() + " " + l.base() + " " + l.iva()).toList();
    }

    @Test
    void umPedidoEmTresRecepcoes() {
        var p3 = linhas("10 100 50 0.16", "3 33.33 0 0", "1 500 0 0.16");
        assertThat(divida(p3, "0 0 0", "3 1 0")).containsExactly("0.16 285.00 45.60", "0 33.33 0.00");
        assertThat(divida(p3, "3 1 0", "6 1 0")).containsExactly("0.16 285.00 45.60");
        assertThat(divida(p3, "6 1 0", "10 3 1")).containsExactly("0.16 880.00 140.80", "0 66.66 0.00");
    }

    @Test
    void oCentimoQueFaltaSaiNaRecepcaoSeguinte() {
        var p4 = linhas("3 33.33 1 0.16");
        assertThat(divida(p4, "0", "1")).containsExactly("0.16 33.00 5.28");
        assertThat(divida(p4, "1", "2")).containsExactly("0.16 32.99 5.28");
        assertThat(divida(p4, "2", "3")).containsExactly("0.16 33.00 5.28");
        var p5 = linhas("1.25 10.17 0 0.16");
        assertThat(divida(p5, "0", "0.5")).containsExactly("0.16 5.09 0.81");
        assertThat(divida(p5, "0.5", "1.25")).containsExactly("0.16 7.62 1.22");
        assertThat(divida(linhas("0.5 0.07 0 0.16"), "0", "0.5")).as("o pedido diz 0,04").containsExactly("0.16 0.04 0.01");
        var miudos = linhas("10 0.01 0 0");
        assertThat(divida(miudos, "0", "0.4")).as("0,004 não se deve ainda").isEmpty();
        assertThat(divida(miudos, "0.4", "0.5")).as("0,005 arredonda para cima").containsExactly("0 0.01 0.00");
    }

    @Test
    void oCentimoQueSobraFicaNaMaior() {
        // 0,005 + 0,005 = 0,01, mas cada uma sozinha dava 0,01: o que está a mais sai da primeira das iguais.
        assertThat(divida(linhas("1 0.01 0 0.16", "1 0.01 0 0.05"), "0 0", "0.5 0.5")).containsExactly("0.05 0.01 0.00");
        // 10,004 + 20,004 = 30,008 → 30,01: o cêntimo vai à base maior.
        assertThat(divida(linhas("2500 10 0 0", "2500 20 0 0.05"), "0 0", "1.0004 1.0002")).containsExactly("0.05 20.01 1.00", "0 10.00 0.00");
        // IVA 0,0048 + 0,0045 = 0,0093 → 0,01: vai a uma taxa que o tenha, e nunca à isenta, que é a da maior base.
        assertThat(divida(linhas("1 0.03 0 0.16", "1 0.09 0 0.05", "1 9 0 0"), "0 0 0", "1 1 1")).containsExactly("0.16 0.03 0.01", "0.05 0.09 0.00", "0 9.00 0.00");
    }

    @Test
    void oQueSeOfereceNaoSeDeve() {
        var p = linhas("4 25 100 0.16", "1 10 0 0.05");
        assertThat(divida(p, "0 0", "4 0")).isEmpty();
        assertThat(divida(p, "0 0", "4 1")).containsExactly("0.05 10.00 0.50");
        assertThat(divida(p, "0 1", "0 1")).isEmpty();
    }

    /** 3 × 0,025 ÷ 3 é 0,025 e arredonda para cima: com dízimas cortadas dava 0,02499… e perdia-se um cêntimo. */
    @Test
    void osTercosSomamUmInteiro() {
        assertThat(divida(linhas("7.5 0.01 0.05 0", "7.5 0.01 0.05 0", "7.5 0.01 0.05 0"), "0 0 0", "2.5 2.5 2.5")).containsExactly("0 0.03 0.00");
    }

    /** Recepções quaisquer, somadas, dão a base e o IVA do pedido ao cêntimo; em nenhuma há linhas negativas nem IVA numa isenta. */
    @Test
    void muitasRecepcoesPequenasSomamOPedido() {
        var acaso = new Random(20270102);
        for (int vez = 0; vez < 300; vez++) {
            var linhas = new ArrayList<Linha>();
            for (int i = 0, n = 1 + acaso.nextInt(4); i < n; i++) {
                var quantidade = BigDecimal.valueOf(1 + acaso.nextInt(90_000), 4);
                var preco = BigDecimal.valueOf(1 + acaso.nextInt(5_000), 2);
                var desconto = acaso.nextInt(4) > 0 ? new BigDecimal("0.00") : quantidade.multiply(preco).divide(BigDecimal.valueOf(3), 2, RoundingMode.DOWN);
                linhas.add(linha(quantidade, preco, desconto, List.of("0.16", "0.05", "0").get(acaso.nextInt(3))));
            }
            BigDecimal base = BigDecimal.ZERO, iva = BigDecimal.ZERO;
            var antes = linhas.stream().map(l -> BigDecimal.ZERO).toArray(BigDecimal[]::new);
            for (int faltam = 20; faltam > 0; faltam--) {
                var depois = antes.clone();
                for (int i = 0; i < antes.length; i++) {
                    var falta = linhas.get(i).quantidade().subtract(antes[i]);
                    depois[i] = antes[i].add(faltam == 1 ? falta : falta.multiply(BigDecimal.valueOf(acaso.nextInt(30), 2)).setScale(4, RoundingMode.DOWN));
                }
                var d = ContasDoPedido.divida(linhas, antes, depois);
                assertThat(d).allMatch(l -> l.base().signum() >= 0 && l.iva().signum() >= 0 && (l.taxa().signum() > 0 || l.iva().signum() == 0));
                base = d.stream().map(PorTaxa::base).reduce(base, BigDecimal::add);
                iva = d.stream().map(PorTaxa::iva).reduce(iva, BigDecimal::add);
                antes = depois;
            }
            var t = ContasDoPedido.totais(linhas);
            assertThat(base).as("%s", linhas).isEqualByComparingTo(t.subtotal().subtract(t.desconto()));
            assertThat(iva).as("%s", linhas).isEqualByComparingTo(t.iva());
        }
    }
}
