package mz.gestpro.faturacao;

import java.util.function.Function;
import java.util.stream.Collectors;
import mz.gestpro.nucleo.MudancasDeSituacao;
import mz.gestpro.nucleo.MudancasDeSituacao.Situacao;
import org.jooq.Record6;
import static org.jooq.impl.DSL.val;
import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_CREDITO;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_CREDITO_LIQUIDACAO;
import static mz.gestprobd.Tables.NOTA_DEBITO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO_ANULACAO;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.least;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.faturacao.Vendas.AvisoDeCredito;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.DividaDeClientes;
import mz.gestpro.nucleo.Maputo;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record1;
import org.jooq.Select;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que está por receber. Nada disto se guarda: sai sempre dos recebimentos, das anulações e das liquidações. */
@Service
@Transactional(readOnly = true)
class Saldos implements DividaDeClientes {
    private static final BigDecimal NADA = new BigDecimal("0.00");
    static final Condition RECEBIMENTO_VIVO = notExists(selectOne().from(RECEBIMENTO_ANULACAO).where(RECEBIMENTO_ANULACAO.RECEBIMENTO.eq(RECEBIMENTO.ID)));
    static final Condition NC_CANCELADA = exists(selectOne().from(NOTA_CREDITO_CANCELAMENTO).where(NOTA_CREDITO_CANCELAMENTO.NOTA.eq(NOTA_CREDITO.ID)));
    static final Condition NC_LIQUIDADA = exists(selectOne().from(NOTA_CREDITO_LIQUIDACAO).where(NOTA_CREDITO_LIQUIDACAO.NOTA.eq(NOTA_CREDITO.ID)));
    static final Condition ND_CANCELADA = exists(selectOne().from(NOTA_DEBITO_CANCELAMENTO).where(NOTA_DEBITO_CANCELAMENTO.NOTA.eq(NOTA_DEBITO.ID)));
    static final Condition ND_RECEBIDA = exists(selectOne().from(RECEBIMENTO).where(RECEBIMENTO.NOTA_DEBITO.eq(NOTA_DEBITO.ID), RECEBIMENTO_VIVO));

    /** Na emissão e depois, sem o que se anulou. */
    private static final Field<BigDecimal> RECEBIDO = FATURA.RECEBIDO_NA_EMISSAO
        .plus(soma(select(sum(RECEBIMENTO.VALOR)).from(RECEBIMENTO).where(RECEBIMENTO.FATURA.eq(FATURA.ID), RECEBIMENTO_VIVO)));

    /** Do total de uma fatura: menos o que se recebeu e não se anulou, menos as notas que se abateram. As por liquidar não contam. */
    static final Field<BigDecimal> EM_ABERTO = FATURA.TOTAL.minus(RECEBIDO).minus(liquidado("COMPENSACAO"));

    private static final Field<BigDecimal> POR_LIQUIDAR = soma(select(sum(NOTA_CREDITO.TOTAL)).from(NOTA_CREDITO)
        .where(NOTA_CREDITO.FATURA.eq(FATURA.ID), DSL.not(NC_LIQUIDADA), DSL.not(NC_CANCELADA)));

    record DaFatura(BigDecimal emAberto, BigDecimal notasPorLiquidar) {
        /** Receber mais do que isto obrigava a devolver logo a seguir. */
        BigDecimal aReceber() {
            return emAberto.subtract(notasPorLiquidar);
        }
    }

    record DoCliente(BigDecimal emAberto, BigDecimal vencido, BigDecimal creditoUtilizado, BigDecimal limiteCredito) {}

    record Movimento(UUID documento, String tipo, String numero, Instant data, BigDecimal debito, BigDecimal credito) {}

    record Conta(DoCliente saldos, List<Movimento> itens, int total) {}

    /**
     * Do histórico: um documento, ou uma mudança de situação, que não tem número nem valores. Numa compensação, que não
     * é partida nenhuma, o débito leva o valor compensado e {@code abatida} é o número da fatura.
     */
    record Facto(Movimento movimento, String venda, UUID autor, String motivo, String abatida) {}

    record Historico(List<Facto> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Clientes clientes;
    private final MudancasDeSituacao mudancas;
    private final VendasNosDocumentos vendas;

    Saldos(DSLContext bd, Clock clock, Clientes clientes, MudancasDeSituacao mudancas, VendasNosDocumentos vendas) {
        this.bd = bd;
        this.clock = clock;
        this.clientes = clientes;
        this.mudancas = mudancas;
        this.vendas = vendas;
    }

    DaFatura daFatura(UUID fatura) {
        return bd.select(EM_ABERTO, POR_LIQUIDAR).from(FATURA).where(FATURA.ID.eq(fatura)).fetchSingle(r -> new DaFatura(r.value1(), r.value2()));
    }

    /** O que se recebeu desta fatura, e o que disso voltou ao cliente por notas de crédito. */
    record Entradas(BigDecimal recebido, BigDecimal devolvido) {}

    Entradas entradas(UUID fatura) {
        return bd.select(RECEBIDO, liquidado("DEVOLUCAO")).from(FATURA).where(FATURA.ID.eq(fatura)).fetchSingle(r -> new Entradas(r.value1(), r.value2()));
    }

    /**
     * Se, sem este valor, ainda ficava recebido o que já se devolveu; ou se só se volta ao ponto em que um recebimento não
     * cobrado deixou a fatura, sem devoluções desde então: é o que desfaz um engano lançado depois.
     */
    boolean podeAnular(UUID fatura, BigDecimal valor) {
        var e = entradas(fatura);
        var fica = e.recebido().subtract(valor);
        return fica.compareTo(e.devolvido()) >= 0 || bd.fetchExists(RECEBIMENTO_ANULACAO.join(RECEBIMENTO).on(RECEBIMENTO.ID.eq(RECEBIMENTO_ANULACAO.RECEBIMENTO)),
            RECEBIMENTO.FATURA.eq(fatura), RECEBIMENTO_ANULACAO.FICOU_DEVOLVIDO.eq(e.devolvido()), RECEBIMENTO_ANULACAO.FICOU_RECEBIDO.le(fica));
    }

    boolean vencida(Instant vencimento, BigDecimal emAberto) {
        return emAberto.signum() > 0 && Maputo.dia(clock.instant()).isAfter(Maputo.dia(vencimento));
    }

    @Override
    public boolean temPorPagar(UUID cliente) {
        return emAberto(cliente).signum() > 0;
    }

    private BigDecimal emAberto(UUID cliente) {
        return bd.select(soma(select(sum(EM_ABERTO)).from(FATURA).where(FATURA.CLIENTE.eq(cliente))).plus(
            soma(select(sum(NOTA_DEBITO.TOTAL)).from(NOTA_DEBITO).where(NOTA_DEBITO.CLIENTE.eq(cliente), DSL.not(ND_RECEBIDA), DSL.not(ND_CANCELADA))))).fetchSingle().value1();
    }

    /** O que ele deve, sem o que as notas de crédito por liquidar já cobrem. */
    private BigDecimal creditoUtilizado(UUID cliente) {
        return emAberto(cliente).subtract(bd.select(coalesce(sum(least(EM_ABERTO, POR_LIQUIDAR)), NADA)).from(FATURA).where(FATURA.CLIENTE.eq(cliente)).fetchSingle().value1());
    }

    /** Depois de lhe dar crédito. Igual ao limite não avisa, e zero é não ter limite. Nulo se não houver o que avisar. */
    AvisoDeCredito avisoDeCredito(UUID cliente) {
        var limite = clientes.obter(cliente).limiteCredito();
        if (limite.signum() == 0) return null;
        var utilizado = creditoUtilizado(cliente);
        return utilizado.compareTo(limite) > 0 ? new AvisoDeCredito(utilizado.setScale(2), limite.setScale(2)) : null;
    }

    /** Cada linha é uma partida na conta do cliente: a soma dos débitos menos os créditos é o que ele deve, menos as notas por liquidar. */
    Conta contaCorrente(UUID cliente, int pagina) {
        var limite = clientes.obter(cliente).limiteCredito();
        var hoje = Maputo.dia(clock.instant()).atStartOfDay(Maputo.FUSO).toInstant();
        var aberto = emAberto(cliente);
        var vencido = bd.select(coalesce(sum(EM_ABERTO).filterWhere(FATURA.DATA_VENCIMENTO.lt(hoje)), NADA)).from(FATURA).where(FATURA.CLIENTE.eq(cliente)).fetchSingle().value1();
        var tudo = movimentos(cliente);
        return new Conta(new DoCliente(aberto, vencido, creditoUtilizado(cliente), limite), pagina(tudo, pagina), bd.fetchCount(tudo));
    }

    /** Os documentos do cliente e as suas mudanças de situação. Não há tabela: assim não pode divergir deles. */
    Historico historico(UUID cliente, int pagina) {
        clientes.obter(cliente);
        var situacoes = mudancas.doCliente(cliente).stream().collect(Collectors.toMap(Situacao::id, Function.identity()));
        // Só aqui: na conta-corrente seria um segundo crédito da mesma nota.
        var tudo = movimentos(cliente).unionAll(select(NOTA_CREDITO.ID, inline("COMPENSACAO"), NOTA_CREDITO.NUMERO, NOTA_CREDITO_LIQUIDACAO.LIQUIDADA_EM, sum(NOTA_CREDITO_LIQUIDACAO.VALOR), inline(NADA))
            .from(NOTA_CREDITO_LIQUIDACAO).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(NOTA_CREDITO_LIQUIDACAO.NOTA))
            .where(NOTA_CREDITO.CLIENTE.eq(cliente), NOTA_CREDITO_LIQUIDACAO.FORMA.eq("COMPENSACAO")).groupBy(NOTA_CREDITO.ID, NOTA_CREDITO_LIQUIDACAO.LIQUIDADA_EM));
        for (var s : situacoes.values())
            tudo = tudo.unionAll(select(val(s.id()), val(s.activo() ? "ACTIVACAO" : "DESACTIVACAO"), inline((String) null), val(s.em(), FATURA.DATA_EMISSAO), inline(NADA), inline(NADA)));
        var itens = pagina(tudo, pagina);
        var numeros = vendas.numeros(itens.stream().map(Movimento::documento).toList());
        var abatidas = bd.select(NOTA_CREDITO.ID, FATURA.NUMERO).from(NOTA_CREDITO).join(FATURA).on(FATURA.ID.eq(NOTA_CREDITO.FATURA))
            .where(NOTA_CREDITO.ID.in(itens.stream().filter(m -> m.tipo().equals("COMPENSACAO")).map(Movimento::documento).toList())).fetchMap(NOTA_CREDITO.ID, FATURA.NUMERO);
        return new Historico(itens.stream().map(m -> {
            var s = situacoes.get(m.documento());
            return new Facto(m, numeros.get(m.documento()), s == null ? null : s.autor(), s == null ? null : s.motivo(),
                m.tipo().equals("COMPENSACAO") ? abatidas.get(m.documento()) : null);
        }).toList(), bd.fetchCount(tudo));
    }

    private List<Movimento> pagina(Select<Record6<UUID, String, String, Instant, BigDecimal, BigDecimal>> movimentos, int pagina) {
        return bd.selectFrom(movimentos.asTable("movimento")).orderBy(field("data").desc(), field("documento"), field("tipo")).limit(Faturas.POR_PAGINA)
            .offset((long) pagina * Faturas.POR_PAGINA).fetch(r -> new Movimento((UUID) r.get(0), (String) r.get(1), (String) r.get(2), r.get(3, Instant.class), (BigDecimal) r.get(4), (BigDecimal) r.get(5)));
    }

    private Select<Record6<UUID, String, String, Instant, BigDecimal, BigDecimal>> movimentos(UUID cliente) {
        var zero = inline(NADA);
        var recebimentos = RECEBIMENTO.leftJoin(FATURA).on(FATURA.ID.eq(RECEBIMENTO.FATURA)).leftJoin(NOTA_DEBITO).on(NOTA_DEBITO.ID.eq(RECEBIMENTO.NOTA_DEBITO));
        var numeroRecebido = coalesce(FATURA.NUMERO, NOTA_DEBITO.NUMERO);
        var doCliente = coalesce(FATURA.CLIENTE, NOTA_DEBITO.CLIENTE).eq(cliente);
        return select(FATURA.ID.as("documento"), FATURA.TIPO.as("tipo"), FATURA.NUMERO.as("numero"), FATURA.DATA_EMISSAO.as("data"), FATURA.TOTAL.as("debito"), FATURA.RECEBIDO_NA_EMISSAO.as("credito"))
                .from(FATURA).where(FATURA.CLIENTE.eq(cliente))
            .unionAll(select(NOTA_CREDITO.ID, inline("NOTA_CREDITO"), NOTA_CREDITO.NUMERO, NOTA_CREDITO.DATA_EMISSAO, zero, NOTA_CREDITO.TOTAL).from(NOTA_CREDITO).where(NOTA_CREDITO.CLIENTE.eq(cliente)))
            .unionAll(select(NOTA_DEBITO.ID, inline("NOTA_DEBITO"), NOTA_DEBITO.NUMERO, NOTA_DEBITO.DATA_EMISSAO, NOTA_DEBITO.TOTAL, zero).from(NOTA_DEBITO).where(NOTA_DEBITO.CLIENTE.eq(cliente)))
            .unionAll(select(RECEBIMENTO.ID, inline("RECEBIMENTO"), numeroRecebido, RECEBIMENTO.RECEBIDO_EM, zero, RECEBIMENTO.VALOR).from(recebimentos).where(doCliente))
            .unionAll(select(RECEBIMENTO.ID, inline("ANULACAO"), numeroRecebido, RECEBIMENTO_ANULACAO.ANULADO_EM, RECEBIMENTO.VALOR, zero)
                .from(recebimentos.join(RECEBIMENTO_ANULACAO).on(RECEBIMENTO_ANULACAO.RECEBIMENTO.eq(RECEBIMENTO.ID))).where(doCliente))
            .unionAll(select(NOTA_CREDITO.ID, inline("DEVOLUCAO"), NOTA_CREDITO.NUMERO, NOTA_CREDITO_LIQUIDACAO.LIQUIDADA_EM, sum(NOTA_CREDITO_LIQUIDACAO.VALOR), zero)
                .from(NOTA_CREDITO_LIQUIDACAO).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(NOTA_CREDITO_LIQUIDACAO.NOTA))
                .where(NOTA_CREDITO.CLIENTE.eq(cliente), NOTA_CREDITO_LIQUIDACAO.FORMA.eq("DEVOLUCAO")).groupBy(NOTA_CREDITO.ID, NOTA_CREDITO_LIQUIDACAO.LIQUIDADA_EM))
            .unionAll(select(NOTA_CREDITO.ID, inline("CANCELAMENTO"), NOTA_CREDITO.NUMERO, NOTA_CREDITO_CANCELAMENTO.CANCELADA_EM, NOTA_CREDITO.TOTAL, zero)
                .from(NOTA_CREDITO_CANCELAMENTO).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(NOTA_CREDITO_CANCELAMENTO.NOTA)).where(NOTA_CREDITO.CLIENTE.eq(cliente)))
            .unionAll(select(NOTA_DEBITO.ID, inline("CANCELAMENTO"), NOTA_DEBITO.NUMERO, NOTA_DEBITO_CANCELAMENTO.CANCELADA_EM, zero, NOTA_DEBITO.TOTAL)
                .from(NOTA_DEBITO_CANCELAMENTO).join(NOTA_DEBITO).on(NOTA_DEBITO.ID.eq(NOTA_DEBITO_CANCELAMENTO.NOTA)).where(NOTA_DEBITO.CLIENTE.eq(cliente)));
    }

    /** Das notas de crédito desta fatura, o que se abateu à dívida ({@code COMPENSACAO}) ou se devolveu ({@code DEVOLUCAO}). */
    private static Field<BigDecimal> liquidado(String forma) {
        return soma(select(sum(NOTA_CREDITO_LIQUIDACAO.VALOR)).from(NOTA_CREDITO_LIQUIDACAO).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(NOTA_CREDITO_LIQUIDACAO.NOTA))
            .where(NOTA_CREDITO.FATURA.eq(FATURA.ID), NOTA_CREDITO_LIQUIDACAO.FORMA.eq(forma)));
    }

    private static Field<BigDecimal> soma(Select<Record1<BigDecimal>> parcelas) {
        return coalesce(field(parcelas), NADA);
    }
}
