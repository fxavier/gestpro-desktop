package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_CANCELAMENTO;
import static mz.gestprobd.Tables.CONTA_PAGAR_IVA;
import static mz.gestprobd.Tables.FORNECEDOR;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.not;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectFrom;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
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
import org.jooq.Records;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * O que se pagou de cada conta, o que falta e em que pé está. Nada disto se guarda: a lista, o documento e os indicadores lêem-no todos daqui.
 * O que um pagamento muda lê-se numa só instrução: em duas, um que entrasse no meio aparecia numa e faltava na outra.
 */
@Service
@Transactional(readOnly = true)
class SaldosDasContas {
    enum Situacao { ABERTA, PARCIALMENTE_PAGA, VENCIDA, PAGA, CANCELADA }

    private static final int POR_PAGINA = 50;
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

    /**
     * @param documento nulo sem factura do fornecedor
     */
    record Resumo(UUID id, String numero, UUID fornecedor, String fornecedorNome, String descricao, String documento, Instant emitidaEm, Instant venceEm, BigDecimal valor, BigDecimal emFalta, String situacao) {}

    /** Dias civis de Maputo, os dois incluídos. Nulo em qualquer campo é sem esse filtro. */
    record Filtros(String pesquisa, Situacao situacao, UUID fornecedor, LocalDate venceDesde, LocalDate venceAte) {}

    /** @param total de todas as contas, e não só das filtradas, como os outros três */
    record Indicadores(int total, BigDecimal emDivida, int vencidas, int liquidadas) {}

    /** @param total das que passam os filtros */
    record Pagina(List<Resumo> itens, int total, Indicadores indicadores) {}

    /** O que falta pagar a um fornecedor, pelos dias civis de Maputo que passaram do vencimento. */
    record Antiguidade(UUID fornecedor, String nome, BigDecimal corrente, BigDecimal de1a30, BigDecimal de31a60, BigDecimal de61a90, BigDecimal mais90, BigDecimal total) {}

    private final DSLContext bd;
    private final Clock clock;

    SaldosDasContas(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    private Instant hoje() {
        return inicio(Maputo.dia(clock.instant()));
    }

    private static Instant inicio(LocalDate dia) {
        return dia.atStartOfDay(Maputo.FUSO).toInstant();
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
        var pagamentos = multiset(selectFrom(PAGAMENTO_FORNECEDOR).where(PAGAMENTO_FORNECEDOR.CONTA.eq(CONTA_PAGAR.ID)).orderBy(PAGAMENTO_FORNECEDOR.REGISTADO_EM, PAGAMENTO_FORNECEDOR.ID));
        var r = bd.select(CONTA_PAGAR, PAGO, EM_FALTA, situacao(hoje()), CONTA_PAGAR_CANCELAMENTO, pagamentos).from(CONTAS).where(CONTA_PAGAR.ID.eq(id))
            .fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        var conta = r.value1();
        var fim = r.value5();
        // Estes dois nunca mudam.
        return new Conta(conta, new Saldo(r.value2(), r.value3(), Situacao.valueOf(r.value4())), bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(conta.getLancamento())).getData(),
            bd.selectFrom(CONTA_PAGAR_IVA).where(CONTA_PAGAR_IVA.CONTA.eq(id)).orderBy(CONTA_PAGAR_IVA.TAXA.desc()).fetch(), r.value6(), fim == null || fim.getConta() == null ? null : fim);
    }

    /** Da que vence primeiro para a que vence depois. */
    Pagina listar(Filtros f, int pagina) {
        var situacao = situacao(hoje());
        var filtro = DSL.and(
            f.pesquisa() == null ? noCondition() : DSL.or(CONTA_PAGAR.NUMERO.containsIgnoreCase(f.pesquisa()), CONTA_PAGAR.DOCUMENTO_NUMERO.containsIgnoreCase(f.pesquisa()), CONTA_PAGAR.FORNECEDOR_NOME.containsIgnoreCase(f.pesquisa())),
            f.situacao() == null ? noCondition() : situacao.eq(f.situacao().name()),
            f.fornecedor() == null ? noCondition() : CONTA_PAGAR.FORNECEDOR.eq(f.fornecedor()),
            f.venceDesde() == null ? noCondition() : CONTA_PAGAR.DATA_VENCIMENTO.ge(inicio(f.venceDesde())),
            f.venceAte() == null ? noCondition() : CONTA_PAGAR.DATA_VENCIMENTO.lt(inicio(f.venceAte().plusDays(1))));
        var itens = multiset(select(CONTA_PAGAR.ID, CONTA_PAGAR.NUMERO, CONTA_PAGAR.FORNECEDOR, CONTA_PAGAR.FORNECEDOR_NOME, CONTA_PAGAR.DESCRICAO, CONTA_PAGAR.DOCUMENTO_NUMERO, CONTA_PAGAR.DATA_EMISSAO, CONTA_PAGAR.DATA_VENCIMENTO,
                CONTA_PAGAR.VALOR, EM_FALTA, situacao)
            .from(CONTAS).where(filtro).orderBy(CONTA_PAGAR.DATA_VENCIMENTO, CONTA_PAGAR.ID).limit(POR_PAGINA).offset((long) pagina * POR_PAGINA)).convertFrom(r -> r.map(Records.mapping(Resumo::new)));
        // ponytail: soma todas as contas a cada página; se pesar, os indicadores passam a pedir-se à parte
        return bd.select(count().filterWhere(filtro), count(), coalesce(sum(EM_FALTA).filterWhere(not(CANCELADA)), NADA), count().filterWhere(situacao.eq(Situacao.VENCIDA.name())), count().filterWhere(situacao.eq(Situacao.PAGA.name())), itens)
            .from(CONTAS).fetchSingle(r -> new Pagina(r.value6(), r.value1(), new Indicadores(r.value2(), r.value3(), r.value4(), r.value5())));
    }

    /** Só quem tem alguma coisa a receber, pelo nome que tem agora. */
    List<Antiguidade> antiguidade() {
        var hoje = Maputo.dia(clock.instant());
        var vence = CONTA_PAGAR.DATA_VENCIMENTO;
        Instant d0 = inicio(hoje), d30 = inicio(hoje.minusDays(30)), d60 = inicio(hoje.minusDays(60)), d90 = inicio(hoje.minusDays(90));
        return bd.select(FORNECEDOR.ID, FORNECEDOR.NOME, emFaltaSe(vence.ge(d0)), emFaltaSe(vence.ge(d30).and(vence.lt(d0))), emFaltaSe(vence.ge(d60).and(vence.lt(d30))), emFaltaSe(vence.ge(d90).and(vence.lt(d60))),
                emFaltaSe(vence.lt(d90)), sum(EM_FALTA))
            .from(CONTAS).join(FORNECEDOR).on(FORNECEDOR.ID.eq(CONTA_PAGAR.FORNECEDOR)).where(not(CANCELADA)).and(EM_FALTA.gt(NADA))
            .groupBy(FORNECEDOR.ID).orderBy(FORNECEDOR.NOME, FORNECEDOR.ID).fetch(Records.mapping(Antiguidade::new));
    }

    private static Field<BigDecimal> emFaltaSe(Condition quando) {
        return coalesce(sum(EM_FALTA).filterWhere(quando), NADA);
    }
}
