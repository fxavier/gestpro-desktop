package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_IVA;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.Fornecedores;
import mz.gestpro.nucleo.Fornecedores.Fornecedor;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.ContaPagarRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** As dívidas a fornecedores. Uma conta não se altera: cancela-se, com o lançamento contrário. */
@Service
@Transactional
class ContasNaBase implements ContasAPagar {
    static final String FORNECEDORES = "421";
    private static final String MERCADORIAS = "211", IVA_SUPORTADO = "44311";

    private final DSLContext bd;
    private final Clock clock;
    private final Fornecedores fornecedores;
    private final Series series;
    private final Lancamentos lancamentos;

    ContasNaBase(DSLContext bd, Clock clock, Fornecedores fornecedores, Series series, Lancamentos lancamentos) {
        this.bd = bd;
        this.clock = clock;
        this.fornecedores = fornecedores;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    private static String gravada(Origem origem) {
        return switch (origem) {
            case RECEBIMENTO_COMPRA -> "RecebimentoCompra";
        };
    }

    /** Sem a transacção de quem recebe, a dívida ficava mesmo que o stock falhasse. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Reconhecida reconhecer(Divida d, UUID autor) {
        var linhas = d.linhas().stream().filter(l -> l.base().signum() != 0 || l.iva().signum() != 0).toList();
        if (linhas.isEmpty()) throw new IllegalArgumentException("Uma recepção sem valor não gera dívida");
        var data = d.data().truncatedTo(ChronoUnit.MILLIS);
        var f = fornecedor(d.fornecedor());
        var c = nova(UUID.randomUUID(), f, autor);
        var iva = somar(linhas, PorTaxa::iva);
        c.setDescricao(d.descricao());
        c.setValor(somar(linhas, PorTaxa::base).add(iva));
        separar(c, iva);
        c.setContaDebito(MERCADORIAS);
        c.setDataEmissao(data);
        c.setDataVencimento(data.plus(Duration.ofDays(f.diasPagamento())));
        c.setOrigemTipo(gravada(d.origem()));
        c.setOrigemId(d.origemId());
        gravar(c, linhas, data);
        return new Reconhecida(c.getId(), c.getNumero());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Resumo> daOrigem(Origem origem, Set<UUID> ids) {
        return bd.select(CONTA_PAGAR.ORIGEM_ID, CONTA_PAGAR.ID, CONTA_PAGAR.NUMERO, CONTA_PAGAR.VALOR, Saldos.EM_FALTA, CONTA_PAGAR.DATA_VENCIMENTO).from(Saldos.CONTAS)
            .where(CONTA_PAGAR.ORIGEM_TIPO.eq(gravada(origem)), CONTA_PAGAR.ORIGEM_ID.in(ids))
            .fetchMap(CONTA_PAGAR.ORIGEM_ID, r -> new Resumo(r.value2(), r.value3(), r.value4(), r.value5(), r.value6()));
    }

    private Fornecedor fornecedor(UUID id) {
        return fornecedores.obter(Set.of(id)).get(id);
    }

    private ContaPagarRecord nova(UUID id, Fornecedor f, UUID autor) {
        var c = bd.newRecord(CONTA_PAGAR);
        c.setId(id);
        c.setFornecedor(f.id());
        c.setFornecedorNome(f.nome());
        c.setFornecedorNuit(f.nuit());
        c.setCriadaPor(autor);
        c.setCriadaEm(clock.instant());
        return c;
    }

    /** A base e o IVA só ficam na conta se algum se separou. */
    private static void separar(ContaPagarRecord c, BigDecimal iva) {
        if (iva.signum() == 0) return;
        c.setBase(c.getValor().subtract(iva));
        c.setIva(iva);
    }

    /** Tranca a série e depois o diário: só falta isto, e tudo o resto já se verificou. O lançamento vem primeiro porque a conta não se altera. */
    private void gravar(ContaPagarRecord c, List<PorTaxa> linhas, Instant lancaEm) {
        var n = series.numerar(Series.Tipo.CONTA_PAGAR, c.getDataEmissao());
        c.setSerie(n.serie());
        c.setSequencia(n.sequencia());
        c.setNumero(n.texto());
        var historico = "Reconhecimento " + n.texto() + " — " + c.getDescricao();
        var partidas = new ArrayList<Partida>();
        debitar(partidas, c.getContaDebito(), c.getIva() == null ? c.getValor() : c.getBase(), historico);
        if (c.getIva() != null) debitar(partidas, IVA_SUPORTADO, c.getIva(), historico);
        partidas.add(new Partida(FORNECEDORES, Lado.CREDITO, c.getValor(), historico));
        c.setLancamento(lancamentos.registar(new Lancamento("CP", lancaEm, "COMPRA", "ContaPagar", c.getId(), historico, c.getCriadaPor(), partidas)));
        c.insert();
        for (var l : linhas)
            bd.insertInto(CONTA_PAGAR_IVA, CONTA_PAGAR_IVA.CONTA, CONTA_PAGAR_IVA.TAXA, CONTA_PAGAR_IVA.BASE, CONTA_PAGAR_IVA.IVA).values(c.getId(), l.taxa(), l.base(), l.iva()).execute();
    }

    private static void debitar(List<Partida> partidas, String conta, BigDecimal valor, String historico) {
        if (valor.signum() > 0) partidas.add(new Partida(conta, Lado.DEBITO, valor, historico));
    }

    private static BigDecimal somar(List<PorTaxa> linhas, Function<PorTaxa, BigDecimal> parcela) {
        return linhas.stream().map(parcela).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.UNNECESSARY);
    }
}
