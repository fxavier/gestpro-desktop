package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.NOTA_CREDITO_LIQUIDACAO;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Meios.Escolha;
import mz.gestpro.faturacao.NotasDeCredito.Estado;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.Gaveta.Movimento;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestprobd.tables.records.NotaCreditoLiquidacaoRecord;
import mz.gestprobd.tables.records.NotaCreditoRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que se faz ao valor de uma nota de crédito: abate-se primeiro ao que a fatura tem em aberto, e o resto devolve-se. */
@Service
@Transactional
class Liquidacoes {
    /** Uma parte da devolução, com a conta de onde sai. */
    record Saida(Escolha por, String conta, BigDecimal valor) {}

    private final DSLContext bd;
    private final Clock clock;
    private final NotasDeCredito notas;
    private final Saldos saldos;
    private final Meios meios;
    private final Lancamentos lancamentos;

    Liquidacoes(DSLContext bd, Clock clock, NotasDeCredito notas, Saldos saldos, Meios meios, Lancamentos lancamentos) {
        this.bd = bd;
        this.clock = clock;
        this.notas = notas;
        this.saldos = saldos;
        this.meios = meios;
        this.lancamentos = lancamentos;
    }

    /**
     * @param por só se usa se houver o que devolver; {@code null} se não se escolheu
     * @return a sessão de caixa de onde saiu dinheiro; {@code null} se não saiu de nenhuma
     */
    UUID liquidar(UUID nota, Escolha por, UtilizadorAutenticado autor) {
        var n = notas.trancar(nota);
        if (notas.estado(nota) != Estado.EMITIDA) throw new Recusa(CodigoErro.NOTA_JA_TERMINADA);
        var agora = agora();
        Recebimentos.exigirDepoisDaEmissao(agora, n.getDataEmissao());
        var aDevolver = aDevolver(n.getFatura(), n.getTotal());
        var saidas = new ArrayList<Saida>();
        // Também para só abater: não lança nada, mas muda o que o mês deixa em aberto.
        lancamentos.exigirPeriodoAberto(agora, false);
        if (aDevolver.signum() > 0) {
            if (por == null) throw new Recusa(CodigoErro.DEVOLUCAO_SEM_MEIO, Map.of("aDevolver", aDevolver.toPlainString()));
            saidas.add(new Saida(por, meios.resolver(por, autor).conta(), aDevolver));
            if (por.meio() == Meio.DINHEIRO) meios.exigirAbertaComSaldo(por.sessaoCaixa(), autor.posto(), aDevolver);
        }
        gravar(n, saidas, "Devolução da nota de crédito " + n.getNumero(), "Devolução da nota de crédito " + n.getNumero(), agora, autor.id());
        return saidas.isEmpty() ? null : por.sessaoCaixa();
    }

    /** Com a fatura trancada. O que uma nota deste valor deixa por devolver depois de abatida a dívida. */
    BigDecimal aDevolver(UUID fatura, BigDecimal total) {
        return total.subtract(saldos.daFatura(fatura).emAberto().max(BigDecimal.ZERO)).max(BigDecimal.ZERO).setScale(2);
    }

    /** Quem chama já trancou a nota e as sessões de caixa. Tudo o que se devolve vai num só lançamento, como no gespro. */
    void gravar(NotaCreditoRecord nota, List<Saida> saidas, String historico, String descricaoNaCaixa, Instant quando, UUID autor) {
        var devolvido = Documento.somar(saidas, Saida::valor);
        var abatido = nota.getTotal().subtract(devolvido);
        if (abatido.signum() > 0) linha(nota.getId(), "COMPENSACAO", abatido, null, null, quando, autor);
        if (saidas.isEmpty()) return;

        var porConta = new LinkedHashMap<String, BigDecimal>();
        for (var s : saidas) porConta.merge(s.conta(), s.valor(), BigDecimal::add);
        var partidas = new ArrayList<Partida>();
        partidas.add(new Partida(Contas.CLIENTES, Lado.DEBITO, devolvido, historico));
        porConta.forEach((conta, valor) -> partidas.add(new Partida(conta, Lado.CREDITO, valor, historico)));
        var temDinheiro = saidas.stream().anyMatch(s -> s.por().meio() == Meio.DINHEIRO);
        var lancamento = lancamentos.registar(new Lancamento(temDinheiro ? "CX" : "BN", quando, "PAGAMENTO", Especie.NOTA_CREDITO.documento, nota.getId(), historico, autor, partidas));
        for (var s : saidas) {
            linha(nota.getId(), "DEVOLUCAO", s.valor(), s.por(), lancamento, quando, autor);
            if (s.por().meio() == Meio.DINHEIRO) meios.registar(s.por().sessaoCaixa(), Movimento.DEVOLUCAO, s.valor(), descricaoNaCaixa, Especie.NOTA_CREDITO.documento, nota.getId(), autor);
        }
    }

    private void linha(UUID nota, String forma, BigDecimal valor, Escolha por, UUID lancamento, Instant quando, UUID autor) {
        var l = bd.newRecord(NOTA_CREDITO_LIQUIDACAO);
        l.setId(UUID.randomUUID());
        l.setNota(nota);
        l.setForma(forma);
        l.setValor(valor);
        if (por != null) {
            l.setMeio(por.meio().name());
            l.setContaBancaria(por.contaBancaria());
            l.setSessaoCaixa(por.sessaoCaixa());
        }
        l.setLancamento(lancamento);
        l.setAutor(autor);
        l.setLiquidadaEm(quando);
        l.insert();
    }

    /** Ao milissegundo, como a base guarda. */
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    @Transactional(readOnly = true)
    List<NotaCreditoLiquidacaoRecord> daNota(UUID nota) {
        return bd.selectFrom(NOTA_CREDITO_LIQUIDACAO).where(NOTA_CREDITO_LIQUIDACAO.NOTA.eq(nota)).orderBy(NOTA_CREDITO_LIQUIDACAO.FORMA, NOTA_CREDITO_LIQUIDACAO.ID).fetch();
    }
}
