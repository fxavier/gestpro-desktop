package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_CANCELAMENTO;
import static mz.gestprobd.Tables.CONTA_PAGAR_IVA;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestprobd.tables.records.ContaPagarCancelamentoRecord;
import mz.gestprobd.tables.records.ContaPagarIvaRecord;
import mz.gestprobd.tables.records.ContaPagarRecord;
import mz.gestprobd.tables.records.PagamentoFornecedorRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Record2;
import org.jooq.Table;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que se pagou de cada conta, o que falta e em que pé está. Nada disto se guarda: a lista, o documento e os indicadores lêem-no todos daqui. */
@Service
@Transactional(readOnly = true)
class SaldosDasContas {
    enum Situacao { ABERTA, PARCIALMENTE_PAGA, VENCIDA, PAGA, CANCELADA }

    private static final Field<BigDecimal> NADA = inline(new BigDecimal("0.00"));

    private static final Table<Record2<UUID, BigDecimal>> PAGAMENTOS = select(PAGAMENTO_FORNECEDOR.CONTA, sum(PAGAMENTO_FORNECEDOR.VALOR).as("pago"))
        .from(PAGAMENTO_FORNECEDOR).groupBy(PAGAMENTO_FORNECEDOR.CONTA).asTable("pagamentos");

    private static final Field<BigDecimal> PAGO = coalesce(PAGAMENTOS.field("pago", BigDecimal.class), NADA);
    /** Numa cancelada é o valor inteiro: quem soma dívidas junta-lhe {@link #CANCELADA}. */
    static final Field<BigDecimal> EM_FALTA = CONTA_PAGAR.VALOR.minus(PAGO);
    private static final Condition CANCELADA = CONTA_PAGAR_CANCELAMENTO.CONTA.isNotNull();

    /** As contas, com o que estes campos precisam. */
    static final Table<? extends Record> CONTAS = CONTA_PAGAR.leftJoin(PAGAMENTOS).on(PAGAMENTOS.field(PAGAMENTO_FORNECEDOR.CONTA).eq(CONTA_PAGAR.ID))
        .leftJoin(CONTA_PAGAR_CANCELAMENTO).on(CONTA_PAGAR_CANCELAMENTO.CONTA.eq(CONTA_PAGAR.ID));

    record Saldo(BigDecimal pago, BigDecimal emFalta, Situacao situacao) {}

    /** @param cancelamento nulo se está de pé */
    record Conta(ContaPagarRecord conta, Saldo saldo, Instant lancadaEm, List<ContaPagarIvaRecord> iva, List<PagamentoFornecedorRecord> pagamentos, ContaPagarCancelamentoRecord cancelamento) {}

    private final DSLContext bd;
    private final Clock clock;

    SaldosDasContas(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    private Instant hoje() {
        return Maputo.dia(clock.instant()).atStartOfDay(Maputo.FUSO).toInstant();
    }

    private static Field<String> situacao(Instant hoje) {
        return when(CANCELADA, inline(Situacao.CANCELADA.name())).when(EM_FALTA.le(NADA), inline(Situacao.PAGA.name()))
            .when(CONTA_PAGAR.DATA_VENCIMENTO.lt(hoje), inline(Situacao.VENCIDA.name()))
            .when(PAGO.gt(NADA), inline(Situacao.PARCIALMENTE_PAGA.name())).otherwise(inline(Situacao.ABERTA.name()));
    }

    Saldo saldo(UUID id) {
        return bd.select(PAGO, EM_FALTA, situacao(hoje())).from(CONTAS).where(CONTA_PAGAR.ID.eq(id))
            .fetchOptional(r -> new Saldo(r.value1(), r.value2(), Situacao.valueOf(r.value3()))).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    /** O documento inteiro. */
    Conta conta(UUID id) {
        var saldo = saldo(id);
        var conta = bd.fetchSingle(CONTA_PAGAR, CONTA_PAGAR.ID.eq(id));
        return new Conta(conta, saldo, bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(conta.getLancamento())).getData(),
            bd.selectFrom(CONTA_PAGAR_IVA).where(CONTA_PAGAR_IVA.CONTA.eq(id)).orderBy(CONTA_PAGAR_IVA.TAXA.desc()).fetch(),
            bd.selectFrom(PAGAMENTO_FORNECEDOR).where(PAGAMENTO_FORNECEDOR.CONTA.eq(id)).orderBy(PAGAMENTO_FORNECEDOR.REGISTADO_EM, PAGAMENTO_FORNECEDOR.ID).fetch(),
            bd.fetchOne(CONTA_PAGAR_CANCELAMENTO, CONTA_PAGAR_CANCELAMENTO.CONTA.eq(id)));
    }
}
