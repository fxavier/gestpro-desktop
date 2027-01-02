package mz.gestpro.nucleo.dividas;

import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_CANCELAMENTO;
import static mz.gestprobd.Tables.CONTA_PAGAR_IVA;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.FORNECEDOR;
import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.Fornecedores;
import mz.gestpro.nucleo.Fornecedores.Fornecedor;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.ContaPagarRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Records;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** As dívidas a fornecedores. Uma conta não se altera: cancela-se, com o lançamento contrário. */
@Service
@Transactional
class ContasNaBase implements ContasAPagar {
    static final String FORNECEDORES = "421";
    private static final String MERCADORIAS = "211", IVA_SUPORTADO = "44311";

    /** Meios financeiros, os próprios fornecedores e o IVA: não são o que se comprou. */
    private static final Condition SERVE_PARA_DEBITAR = CONTA_PGC.ACEITA_LANCAMENTO.isTrue().and(CONTA_PGC.CODIGO.notLikeRegex("^(11|12|42|443)"));
    /** Por taxa. */
    private static final BigDecimal FOLGA = new BigDecimal("1.00");

    /**
     * Como fica gravado, para se comparar com um pedido repetido.
     *
     * @param documentoNumero em maiúsculas e sem espaços à volta; nulo sem documento
     * @param iva             por taxa, da menor para a maior; vazio se a factura não o diz
     */
    record NovaConta(UUID id, UUID fornecedor, String descricao, BigDecimal valor, String contaDebito, Instant emitidaEm, Instant venceEm, String observacoes,
        String documentoNumero, Instant documentoData, String tipoAquisicao, List<PorTaxa> iva) {}

    record ContaADebitar(String codigo, String nome) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Fornecedores fornecedores;
    private final TaxasDeIva taxas;
    private final Series series;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;

    ContasNaBase(DSLContext bd, Clock clock, Fornecedores fornecedores, TaxasDeIva taxas, Series series, Lancamentos lancamentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.fornecedores = fornecedores;
        this.taxas = taxas;
        this.series = series;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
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
        var c = nova(UUID.randomUUID(), f, clock.instant(), autor);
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
        return bd.select(CONTA_PAGAR.ORIGEM_ID, CONTA_PAGAR.ID, CONTA_PAGAR.NUMERO, CONTA_PAGAR.VALOR, SaldosDasContas.EM_FALTA, CONTA_PAGAR.DATA_VENCIMENTO).from(SaldosDasContas.CONTAS)
            .where(CONTA_PAGAR.ORIGEM_TIPO.eq(gravada(origem)), CONTA_PAGAR.ORIGEM_ID.in(ids))
            .fetchMap(CONTA_PAGAR.ORIGEM_ID, r -> new Resumo(r.value2(), r.value3(), r.value4(), r.value5(), r.value6()));
    }

    @Transactional(readOnly = true)
    List<ContaADebitar> contasADebitar() {
        return bd.select(CONTA_PGC.CODIGO, CONTA_PGC.NOME).from(CONTA_PGC).where(SERVE_PARA_DEBITAR).orderBy(CONTA_PGC.CODIGO).fetch(Records.mapping(ContaADebitar::new));
    }

    /** Regista uma dívida que não nasceu de uma recepção. Repetir o mesmo pedido não faz nada. */
    void registar(NovaConta p, UUID autor) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val("conta-pagar:" + p.id()));
        var gravada = bd.fetchOptional(CONTA_PAGAR, CONTA_PAGAR.ID.eq(p.id()));
        if (gravada.isPresent()) {
            if (!pedido(gravada.get()).equals(p)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return;
        }
        var agora = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var hoje = Maputo.dia(agora);
        if (Maputo.dia(p.emitidaEm()).isAfter(hoje) || p.documentoData() != null && Maputo.dia(p.documentoData()).isAfter(hoje)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (p.venceEm().isBefore(p.emitidaEm())) throw new Recusa(CodigoErro.VENCIMENTO_ANTERIOR_A_EMISSAO);
        if (!p.iva().isEmpty()) conferirIva(p);
        if (!bd.fetchExists(CONTA_PGC, CONTA_PGC.CODIGO.eq(p.contaDebito()), SERVE_PARA_DEBITAR)) throw new Recusa(CodigoErro.CONTA_DEBITO_INVALIDA);

        if (p.documentoNumero() != null) exigirDocumentoNovo(p);
        var c = nova(p.id(), fornecedor(p.fornecedor()), agora, autor);
        c.setDescricao(p.descricao());
        c.setValor(p.valor());
        c.setContaDebito(p.contaDebito());
        c.setDataEmissao(p.emitidaEm());
        c.setDataVencimento(p.venceEm());
        c.setObservacoes(p.observacoes());
        c.setDocumentoNumero(p.documentoNumero());
        c.setDocumentoData(p.documentoData());
        c.setTipoAquisicao(p.tipoAquisicao());
        if (!p.iva().isEmpty()) separar(c, daTaxaNormal(p));

        // Uma factura que chega depois do fecho guarda a data dela, mas só já pode entrar nas contas de hoje.
        var lancaEm = p.documentoData() == null ? p.emitidaEm() : p.documentoData();
        if (!lancamentos.aceitaLancamento(lancaEm, false)) {
            lancaEm = agora;
            lancamentos.exigirPeriodoAberto(agora, false);
        }
        gravar(c, p.iva(), lancaEm);
    }

    /** Quem paga e quem cancela esperam aqui um pelo outro. O que já se pagou lê-se depois, noutra instrução. */
    ContaPagarRecord trancar(UUID id) {
        return bd.selectFrom(CONTA_PAGAR).where(CONTA_PAGAR.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    /** A de uma recepção não se cancela: a mercadoria está em stock. */
    void cancelar(UUID id, String motivo, UUID autor) {
        var c = trancar(id);
        if (c.getOrigemTipo() != null) throw new Recusa(CodigoErro.CONTA_DE_RECEPCAO);
        if (bd.fetchExists(CONTA_PAGAR_CANCELAMENTO, CONTA_PAGAR_CANCELAMENTO.CONTA.eq(id))) throw new Recusa(CodigoErro.CONTA_A_PAGAR_TERMINADA);
        if (bd.fetchExists(PAGAMENTO_FORNECEDOR, PAGAMENTO_FORNECEDOR.CONTA.eq(id))) throw new Recusa(CodigoErro.CONTA_COM_PAGAMENTOS);
        var agora = clock.instant();
        lancamentos.exigirPeriodoAberto(agora, false);
        var fim = bd.newRecord(CONTA_PAGAR_CANCELAMENTO);
        fim.setConta(id);
        fim.setMotivo(motivo);
        fim.setLancamento(lancamentos.estornar(c.getLancamento(), agora, autor));
        fim.setAutor(autor);
        fim.setCanceladaEm(agora);
        fim.insert();
        auditoria.registar("conta_pagar", id.toString(), "CANCELAR", Map.of("cancelada", false), Map.of("cancelada", true, "motivo", motivo), autor);
    }

    private NovaConta pedido(ContaPagarRecord c) {
        return new NovaConta(c.getId(), c.getFornecedor(), c.getDescricao(), c.getValor(), c.getContaDebito(), c.getDataEmissao(), c.getDataVencimento(), c.getObservacoes(),
            c.getDocumentoNumero(), c.getDocumentoData(), c.getTipoAquisicao(),
            bd.selectFrom(CONTA_PAGAR_IVA).where(CONTA_PAGAR_IVA.CONTA.eq(c.getId())).orderBy(CONTA_PAGAR_IVA.TAXA).fetch(l -> new PorTaxa(l.getTaxa(), l.getBase(), l.getIva())));
    }

    /** O fornecedor pode ter arredondado linha a linha, e por isso há folga em cada taxa; a soma tem de ser exacta. */
    private static void conferirIva(NovaConta p) {
        var vistas = new HashSet<BigDecimal>();
        for (var l : p.iva()) if (!vistas.add(l.taxa()) || l.base().signum() == 0 && l.iva().signum() == 0) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var certo = p.iva().stream().allMatch(l -> l.iva().subtract(l.base().multiply(l.taxa())).abs().compareTo(FOLGA) <= 0);
        if (!certo || somar(p.iva(), PorTaxa::base).add(somar(p.iva(), PorTaxa::iva)).compareTo(p.valor()) != 0) throw new Recusa(CodigoErro.IVA_NAO_BATE);
    }

    /** O fornecedor fica trancado: de duas contas com a mesma factura, a segunda espera e vê a primeira. */
    private void exigirDocumentoNovo(NovaConta p) {
        bd.select(FORNECEDOR.ID).from(FORNECEDOR).where(FORNECEDOR.ID.eq(p.fornecedor())).forNoKeyUpdate().fetch();
        var ano = Year.from(Maputo.dia(p.documentoData()));
        if (bd.fetchExists(CONTA_PAGAR, CONTA_PAGAR.FORNECEDOR.eq(p.fornecedor()), CONTA_PAGAR.DOCUMENTO_NUMERO.eq(p.documentoNumero()),
            CONTA_PAGAR.DOCUMENTO_DATA.ge(inicio(ano)), CONTA_PAGAR.DOCUMENTO_DATA.lt(inicio(ano.plusYears(1))),
            notExists(selectOne().from(CONTA_PAGAR_CANCELAMENTO).where(CONTA_PAGAR_CANCELAMENTO.CONTA.eq(CONTA_PAGAR.ID))))) throw new Recusa(CodigoErro.DOCUMENTO_DO_FORNECEDOR_REPETIDO);
    }

    private static Instant inicio(Year ano) {
        return ano.atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
    }

    /** Só este IVA se pode vir a deduzir: o das outras taxas é gasto. */
    private BigDecimal daTaxaNormal(NovaConta p) {
        taxas.exigirVigentes(p.iva().stream().map(PorTaxa::taxa).collect(Collectors.toSet()), p.documentoData());
        var normal = taxas.vigente("NORMAL", p.documentoData());
        return p.iva().stream().filter(l -> normal != null && l.taxa().compareTo(normal) == 0).map(PorTaxa::iva).findFirst().orElse(BigDecimal.ZERO);
    }

    private Fornecedor fornecedor(UUID id) {
        return fornecedores.obter(Set.of(id)).get(id);
    }

    private ContaPagarRecord nova(UUID id, Fornecedor f, Instant agora, UUID autor) {
        var c = bd.newRecord(CONTA_PAGAR);
        c.setId(id);
        c.setFornecedor(f.id());
        c.setFornecedorNome(f.nome());
        c.setFornecedorNuit(f.nuit());
        c.setCriadaPor(autor);
        c.setCriadaEm(agora);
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
