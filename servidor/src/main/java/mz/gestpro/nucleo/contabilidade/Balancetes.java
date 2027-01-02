package mz.gestpro.nucleo.contabilidade;

import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import mz.gestpro.nucleo.Lancamentos.Lado;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.springframework.stereotype.Component;

/** O balancete de um intervalo: o que se consulta e o que o fecho grava são a mesma conta. */
@Component
class Balancetes {
    /** Os saldos seguem a natureza da conta. */
    record Conta(String codigo, String nome, BigDecimal saldoAnterior, BigDecimal debitos, BigDecimal creditos, BigDecimal saldo) {}

    private final DSLContext bd;

    Balancetes(DSLContext bd) {
        this.bd = bd;
    }

    /** As contas com movimento ou com saldo, por código. */
    List<Conta> entre(Instant inicio, Instant fim) {
        var antes = LANCAMENTO.DATA.lt(inicio);
        var durante = LANCAMENTO.DATA.ge(inicio);
        var debitos = soma(Lado.DEBITO, durante);
        var creditos = soma(Lado.CREDITO, durante);
        var anteriores = soma(Lado.DEBITO, antes).minus(soma(Lado.CREDITO, antes));
        return bd.select(CONTA_PGC.CODIGO, CONTA_PGC.NOME, CONTA_PGC.NATUREZA, anteriores, debitos, creditos)
            .from(PARTIDA).join(LANCAMENTO).on(LANCAMENTO.ID.eq(PARTIDA.LANCAMENTO)).join(CONTA_PGC).on(CONTA_PGC.CODIGO.eq(PARTIDA.CONTA))
            .where(LANCAMENTO.DATA.lt(fim))
            .groupBy(CONTA_PGC.CODIGO)
            .having(debitos.ne(BigDecimal.ZERO).or(creditos.ne(BigDecimal.ZERO)).or(anteriores.ne(BigDecimal.ZERO)))
            .orderBy(CONTA_PGC.CODIGO.collate("C"))
            .fetch(c -> {
                var devedora = c.value3().equals("DEVEDORA");
                var anterior = devedora ? c.value4() : c.value4().negate();
                var movimento = devedora ? c.value5().subtract(c.value6()) : c.value6().subtract(c.value5());
                return new Conta(c.value1(), c.value2(), anterior, c.value5(), c.value6(), anterior.add(movimento));
            });
    }

    static BigDecimal total(List<Conta> contas, Function<Conta, BigDecimal> coluna) {
        return contas.stream().map(coluna).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Field<BigDecimal> soma(Lado lado, Condition quando) {
        return coalesce(sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(lado.name()), quando), BigDecimal.ZERO);
    }
}
