package mz.gestpro.compras;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import mz.gestpro.compras.Pedidos.Linha;
import mz.gestpro.nucleo.ContasAPagar.PorTaxa;

/** O que um pedido custa, e o que cada recepção dele fica a dever. */
final class ContasDoPedido {
    private static final BigDecimal CENTIMO = new BigDecimal("0.01");

    record Totais(BigDecimal subtotal, BigDecimal desconto, BigDecimal iva, BigDecimal total) {}

    private record Valor(BigDecimal base, BigDecimal iva) {
        Valor menos(Valor outro) {
            return new Valor(base.subtract(outro.base), iva.subtract(outro.iva));
        }
    }

    private ContasDoPedido() {}

    /** O total arredonda-se de uma vez, como no gespro: pode não ser a soma das partes. */
    static Totais totais(List<Linha> linhas) {
        var subtotal = somar(linhas, l -> l.quantidade().multiply(l.precoUnitario()));
        var desconto = somar(linhas, Linha::desconto);
        var iva = somar(linhas, l -> l.liquido().multiply(l.taxaIva()));
        return new Totais(centimos(subtotal), centimos(desconto), centimos(iva), centimos(subtotal.subtract(desconto).add(iva)));
    }

    /**
     * O acumulado depois menos o acumulado antes, sobre o pedido inteiro: muitas recepções pequenas somam exactamente o pedido.
     *
     * @param antes  o aceite de cada linha do pedido até aqui, pela ordem delas
     * @param depois o mesmo, já com o desta recepção
     * @return uma linha por taxa, da maior para a menor, sem as que dão zero; vazia se não há nada a dever
     */
    static List<PorTaxa> divida(List<Linha> linhas, BigDecimal[] antes, BigDecimal[] depois) {
        var total = ate(linhas, depois, l -> true).menos(ate(linhas, antes, l -> true));
        var taxas = IntStream.range(0, linhas.size()).filter(i -> depois[i].compareTo(antes[i]) > 0 && linhas.get(i).liquido().signum() > 0).mapToObj(i -> linhas.get(i).taxaIva())
            .distinct().sorted(Comparator.reverseOrder()).toList();
        var porTaxa = taxas.stream().map(t -> {
            Predicate<Linha> desta = l -> l.taxaIva().equals(t);
            return ate(linhas, depois, desta).menos(ate(linhas, antes, desta));
        }).toList();
        var bases = acertar(porTaxa.stream().map(Valor::base).toList(), total.base());
        var ivas = acertar(porTaxa.stream().map(Valor::iva).toList(), total.iva());
        return IntStream.range(0, taxas.size()).mapToObj(i -> new PorTaxa(taxas.get(i), bases.get(i), ivas.get(i))).filter(l -> l.base().signum() > 0 || l.iva().signum() > 0).toList();
    }

    private static Valor ate(List<Linha> linhas, BigDecimal[] aceite, Predicate<Linha> quais) {
        BigDecimal base = BigDecimal.ZERO, iva = BigDecimal.ZERO;
        for (int i = 0; i < linhas.size(); i++) {
            var l = linhas.get(i);
            if (!quais.test(l)) continue;
            var valor = aceite[i].multiply(l.liquido()).divide(l.quantidade(), 40, RoundingMode.HALF_UP);
            base = base.add(valor);
            iva = iva.add(valor.multiply(l.taxaIva()));
        }
        return new Valor(centimos(base), centimos(iva));
    }

    /** Cada parte arredondou-se sozinha: o cêntimo que sobre vai à maior, e o que falte sai da maior que o tenha. Em igualdade, à primeira. */
    private static List<BigDecimal> acertar(List<BigDecimal> partes, BigDecimal total) {
        var certas = new ArrayList<>(partes);
        var ordem = IntStream.range(0, partes.size()).boxed().sorted(Comparator.comparing(partes::get, Comparator.reverseOrder())).toList();
        for (var falta = total.subtract(somar(partes, p -> p)); falta.signum() != 0; ) {
            var passo = falta.signum() > 0 ? CENTIMO : CENTIMO.negate();
            int i = ordem.stream().filter(o -> certas.get(o).add(passo).signum() >= 0).findFirst().orElseThrow();
            certas.set(i, certas.get(i).add(passo));
            falta = falta.subtract(passo);
        }
        return certas;
    }

    /** Primeiro a 30 casas: três terços de 0,005 voltam a ser 0,005, e arredondam para cima. */
    private static BigDecimal centimos(BigDecimal valor) {
        return valor.setScale(30, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP);
    }

    private static <T> BigDecimal somar(List<T> de, Function<T, BigDecimal> parcela) {
        return de.stream().map(parcela).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
