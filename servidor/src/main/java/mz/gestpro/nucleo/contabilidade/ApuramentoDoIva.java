package mz.gestpro.nucleo.contabilidade;

import static java.math.RoundingMode.HALF_UP;
import static java.math.RoundingMode.UNNECESSARY;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Partida;

/**
 * As contas do apuramento do IVA de um mês, sem base de dados (gespro ADR-0034 §2 e §3).
 *
 * <p>Ao contrário do gespro, uma conta com o saldo do lado contrário também se salda: num mês em que as devoluções passam
 * as vendas, o IVA a favor da empresa vai para a 4438, em vez de ficar esquecido na 4433x. Por isso os totais têm sinal.
 *
 * @param partidas        vazias se não há nada a apurar: nesse caso não há lançamento
 * @param regularizacoes  positivas a favor do Estado
 * @param saldo           positivo a favor do Estado (4437), negativo a favor da empresa (4438)
 */
record ApuramentoDoIva(List<Partida> partidas, BigDecimal liquidado, BigDecimal dedutivel, BigDecimal regularizacoes,
    BigDecimal creditoAnterior, BigDecimal saldo) {

    private static final String APURAMENTO = "4435", A_PAGAR = "4437", A_RECUPERAR = "4438";
    private static final String HISTORICO = "Apuramento do IVA";
    private static final BigDecimal TOLERANCIA = new BigDecimal("0.01");

    /** O que o mês lançou numa conta do IVA, fora o próprio apuramento. */
    record Movimento(String conta, BigDecimal debitos, BigDecimal creditos) {
        Movimento {
            debitos = dinheiro(debitos);
            creditos = dinheiro(creditos);
        }

        private BigDecimal saldoDevedor() {
            return debitos.subtract(creditos);
        }
    }

    /**
     * Cada grupo de contas sai pela ordem de {@code mes}. Não se mexe na 4431x, onde o IVA das compras espera até se saber
     * quanto se deduz, nem na 4436, na 4437 e na 4439, que são dívidas e reembolsos: o saldo delas fica no balancete.
     *
     * @param creditoAnterior o saldo devedor da 4438 antes do mês
     * @throws IllegalArgumentException se alguma conta tiver um saldo que o apuramento não sabe tratar
     */
    static ApuramentoDoIva calcular(List<Movimento> mes, BigDecimal creditoAnterior) {
        for (var m : mes)
            exigir(m.saldoDevedor().signum() == 0 || m.conta().matches("443[123].*|4434[12]|443[679]"), "Saldo que o apuramento do IVA não trata na conta " + m.conta());
        var credito = dinheiro(creditoAnterior);

        var partidas = new ArrayList<Partida>();
        var liquidado = saldar(mes, "4433", partidas).negate();
        var dedutivel = saldar(mes, "4432", partidas);
        var regularizacoes = saldar(mes, "4434", partidas).negate();

        var doMes = liquidado.subtract(dedutivel).add(regularizacoes);
        lancar(partidas, APURAMENTO, doMes.negate());
        lancar(partidas, APURAMENTO, credito);
        lancar(partidas, A_RECUPERAR, credito.negate());

        var saldo = doMes.subtract(credito);
        if (saldo.signum() < 0) {
            lancar(partidas, A_RECUPERAR, saldo.negate());
            lancar(partidas, APURAMENTO, saldo);
        } else {
            lancar(partidas, APURAMENTO, saldo);
            lancar(partidas, A_PAGAR, saldo.negate());
        }
        return new ApuramentoDoIva(List.copyOf(partidas), liquidado, dedutivel, regularizacoes, credito, saldo);
    }

    /**
     * Quanto o imposto lançado se afasta da base vezes a taxa, ou {@code null} se não passar de um cêntimo ou se não houver
     * base ou taxa. Num mês de devoluções a base e o imposto vêm ambos negativos.
     */
    static BigDecimal divergencia(BigDecimal base, BigDecimal taxa, BigDecimal imposto) {
        if (base == null || taxa == null) return null;
        var diferenca = base.multiply(taxa).setScale(2, HALF_UP).subtract(imposto).abs();
        return diferenca.compareTo(TOLERANCIA) > 0 ? diferenca.setScale(2, HALF_UP) : null;
    }

    /** Põe a zero as contas do grupo e devolve o saldo devedor que tinham, todas juntas. */
    private static BigDecimal saldar(List<Movimento> mes, String grupo, List<Partida> partidas) {
        var total = dinheiro(BigDecimal.ZERO);
        for (var m : mes) {
            if (!m.conta().startsWith(grupo)) continue;
            lancar(partidas, m.conta(), m.saldoDevedor().negate());
            total = total.add(m.saldoDevedor());
        }
        return total;
    }

    /** Positivo a débito, negativo a crédito; zero não gera partida. */
    private static void lancar(List<Partida> partidas, String conta, BigDecimal valor) {
        if (valor.signum() != 0) partidas.add(new Partida(conta, valor.signum() > 0 ? Lado.DEBITO : Lado.CREDITO, valor.abs(), HISTORICO));
    }

    private static BigDecimal dinheiro(BigDecimal valor) {
        exigir(valor.signum() >= 0 && valor.stripTrailingZeros().scale() <= 2, "Valor inválido no apuramento do IVA");
        return valor.setScale(2, UNNECESSARY);
    }

    private static void exigir(boolean condicao, String defeito) {
        if (!condicao) throw new IllegalArgumentException(defeito);
    }
}
