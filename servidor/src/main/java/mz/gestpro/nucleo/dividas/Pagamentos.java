package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.dividas.MeiosDePagamento.Meio;
import mz.gestpro.nucleo.dividas.SaldosDasContas.Situacao;
import mz.gestprobd.tables.records.PagamentoFornecedorRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que se paga a fornecedores. Um pagamento não se altera nem se anula. */
@Service
@Transactional
class Pagamentos {
    /** Nos lançamentos e nos movimentos de caixa. */
    static final String DOCUMENTO = "PagamentoFornecedor";

    /** Como fica gravado, para se comparar com um pedido repetido. */
    record NovoPagamento(UUID id, BigDecimal valor, Instant pagoEm, Meio meio, UUID contaBancaria, UUID sessaoCaixa, String referencia, String observacoes) {}

    private final DSLContext bd;
    private final Clock clock;
    private final ContasNaBase contas;
    private final SaldosDasContas saldos;
    private final MeiosDePagamento meios;
    private final Series series;
    private final Lancamentos lancamentos;

    Pagamentos(DSLContext bd, Clock clock, ContasNaBase contas, SaldosDasContas saldos, MeiosDePagamento meios, Series series, Lancamentos lancamentos) {
        this.bd = bd;
        this.clock = clock;
        this.contas = contas;
        this.saldos = saldos;
        this.meios = meios;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    /** Dois pagamentos ao mesmo tempo: o segundo espera pela conta e já conta com o primeiro. */
    PagamentoFornecedorRecord pagar(UUID conta, NovoPagamento p, UtilizadorAutenticado autor) {
        // O mesmo id pode vir para duas contas: a tranca da conta não chegava.
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val("pagamento:" + p.id()));
        var gravado = bd.fetchOne(PAGAMENTO_FORNECEDOR, PAGAMENTO_FORNECEDOR.ID.eq(p.id()));
        if (gravado != null) {
            if (!gravado.getConta().equals(conta) || !pedido(gravado).equals(p)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return gravado;
        }
        var c = contas.trancar(conta);
        var saldo = saldos.saldo(conta);
        if (saldo.situacao() == Situacao.CANCELADA || saldo.situacao() == Situacao.PAGA) throw new Recusa(CodigoErro.CONTA_A_PAGAR_TERMINADA);
        var agora = clock.instant();
        var dia = Maputo.dia(p.pagoEm());
        if (dia.isBefore(Maputo.dia(c.getDataEmissao()))) throw new Recusa(CodigoErro.PAGAMENTO_ANTERIOR_A_EMISSAO);
        if (dia.isAfter(Maputo.dia(agora))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (p.valor().compareTo(saldo.emFalta()) > 0) throw new Recusa(CodigoErro.PAGAMENTO_EXCEDE_SALDO);
        var saida = meios.resolver(p.meio(), p.contaBancaria(), p.sessaoCaixa(), autor);
        var emDinheiro = p.meio() == Meio.DINHEIRO;
        lancamentos.exigirPeriodoAberto(p.pagoEm(), false);
        if (emDinheiro) meios.exigirSaldo(p.sessaoCaixa(), autor.posto(), p.valor());

        var n = series.numerar(Series.Tipo.PAGAMENTO, p.pagoEm());
        var historico = "Pagamento " + n.texto() + " — " + c.getDescricao();
        var r = bd.newRecord(PAGAMENTO_FORNECEDOR);
        r.setId(p.id());
        r.setSerie(n.serie());
        r.setSequencia(n.sequencia());
        r.setNumero(n.texto());
        r.setConta(conta);
        r.setValor(p.valor());
        r.setPagoEm(p.pagoEm());
        r.setMeio(p.meio().name());
        r.setContaBancaria(p.contaBancaria());
        r.setSessaoCaixa(p.sessaoCaixa());
        r.setReferencia(p.referencia());
        r.setObservacoes(p.observacoes());
        r.setLancamento(lancamentos.registar(new Lancamento(saida.diario(), p.pagoEm(), "PAGAMENTO", DOCUMENTO, p.id(), historico, autor.id(),
            List.of(new Partida(ContasNaBase.FORNECEDORES, Lado.DEBITO, p.valor(), historico), new Partida(saida.conta(), Lado.CREDITO, p.valor(), historico)))));
        r.setAutor(autor.id());
        r.setRegistadoEm(agora);
        r.insert();
        if (emDinheiro) meios.tirar(p.sessaoCaixa(), p.valor(), historico, p.id(), autor.id());
        return r;
    }

    private static NovoPagamento pedido(PagamentoFornecedorRecord r) {
        return new NovoPagamento(r.getId(), r.getValor(), r.getPagoEm(), Meio.valueOf(r.getMeio()), r.getContaBancaria(), r.getSessaoCaixa(), r.getReferencia(), r.getObservacoes());
    }
}
