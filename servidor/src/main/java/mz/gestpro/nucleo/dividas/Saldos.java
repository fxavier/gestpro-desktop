package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_CANCELAMENTO;
import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Record2;
import org.jooq.Table;

/** O que se pagou de cada conta, o que falta e em que pé está. Nada disto se guarda: a lista, o documento e os indicadores lêem-no todos daqui. */
final class Saldos {
    static final Field<BigDecimal> NADA = inline(new BigDecimal("0.00"));

    private static final Table<Record2<UUID, BigDecimal>> PAGAMENTOS = select(PAGAMENTO_FORNECEDOR.CONTA, sum(PAGAMENTO_FORNECEDOR.VALOR).as("pago"))
        .from(PAGAMENTO_FORNECEDOR).groupBy(PAGAMENTO_FORNECEDOR.CONTA).asTable("pagamentos");

    static final Field<BigDecimal> PAGO = coalesce(PAGAMENTOS.field("pago", BigDecimal.class), NADA);
    /** Numa cancelada é o valor inteiro: quem soma dívidas junta-lhe {@link #CANCELADA}. */
    static final Field<BigDecimal> EM_FALTA = CONTA_PAGAR.VALOR.minus(PAGO);
    static final Condition CANCELADA = CONTA_PAGAR_CANCELAMENTO.CONTA.isNotNull();

    /** As contas, com o que estes campos precisam. */
    static final Table<? extends Record> CONTAS = CONTA_PAGAR.leftJoin(PAGAMENTOS).on(PAGAMENTOS.field(PAGAMENTO_FORNECEDOR.CONTA).eq(CONTA_PAGAR.ID))
        .leftJoin(CONTA_PAGAR_CANCELAMENTO).on(CONTA_PAGAR_CANCELAMENTO.CONTA.eq(CONTA_PAGAR.ID));

    private Saldos() {}
}
