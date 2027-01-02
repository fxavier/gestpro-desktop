package mz.gestpro.compras;

import static mz.gestprobd.Tables.COTACAO_COMPRA;
import static mz.gestprobd.Tables.COTACAO_COMPRA_FORNECEDOR;
import static mz.gestprobd.Tables.COTACAO_COMPRA_LINHA;
import static mz.gestprobd.Tables.COTACAO_COMPRA_RESPOSTA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.compras.DocumentosDeCompra.Referencia;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Fornecedores;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.CotacaoCompraFornecedorRecord;
import mz.gestprobd.tables.records.CotacaoCompraRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Quem muda uma cotação tranca primeiro a linha dela, e só depois lê o estado e a validade. */
@Service
@Transactional
class Cotacoes {
    private static final String TABELA = "cotacao_compra";

    enum Estado { RASCUNHO, ENVIADA, RESPONDIDA, ADJUDICADA, CANCELADA }

    enum Filtrado { RASCUNHO, ENVIADA, RESPONDIDA, ADJUDICADA, CANCELADA, VENCIDA }

    private static final Set<Estado> POR_FECHAR = EnumSet.of(Estado.RASCUNHO, Estado.ENVIADA, Estado.RESPONDIDA);

    record Linha(UUID produto, String descricao, String unidadeMedida, BigDecimal quantidade, String especificacoes) {}

    record Nova(UUID requisicao, LocalDate validaAte, String observacoes, Set<UUID> fornecedores, List<Linha> linhas) {}

    /** @param prazoEntregaDias nulo: o da resposta */
    record Preco(int ordem, BigDecimal precoUnitario, Integer prazoEntregaDias, String marca, String observacoes) {}

    record Resposta(int prazoEntregaDias, String condicoesPagamento, String observacoes, List<Preco> linhas) {}

    /** O que o vencedor propôs. Os preços vêm pela ordem das linhas. */
    record Proposta(UUID fornecedor, int prazoEntregaDias, String condicoesPagamento, List<Linha> linhas, List<BigDecimal> precos) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Resumo(UUID id, String numero, Instant data, Estado estado, boolean vencida, LocalDate validaAte, Referencia requisicao, int convidados, int respostas) {}

    record Indicadores(int total, int emAberto, int comResposta, int adjudicadas) {}

    record Pagina(List<Resumo> itens, int total, Indicadores indicadores) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinhaGravada(int ordem, UUID produto, String descricao, String unidadeMedida, String quantidade, String especificacoes) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinhaDaResposta(int ordem, String precoUnitario, String subtotal, int prazoEntregaDias, String marca, String observacoes) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Convidado(UUID fornecedor, String nome, Instant respondidaEm, String total, Integer prazoEntregaDias, String condicoesPagamento, String observacoes, List<LinhaDaResposta> linhas) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Cotacao(UUID id, String numero, Instant data, Referencia requisicao, LocalDate validaAte, Estado estado, boolean vencida, UUID vencedor, Referencia pedido, String observacoes, String motivoFim,
        Instant criadaEm, List<LinhaGravada> linhas, List<Convidado> convidados) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DocumentosDeCompra documentos;
    private final Fornecedores fornecedores;
    private final Produtos produtos;
    private final Series series;
    private final Auditoria auditoria;

    Cotacoes(DSLContext bd, Clock clock, DocumentosDeCompra documentos, Fornecedores fornecedores, Produtos produtos, Series series, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.fornecedores = fornecedores;
        this.produtos = produtos;
        this.series = series;
        this.auditoria = auditoria;
    }

    Cotacao criar(UUID id, Nova n, UUID autor) {
        documentos.trancar("cotacao", id);
        var gravada = bd.fetchOne(COTACAO_COMPRA, COTACAO_COMPRA.ID.eq(id));
        if (gravada != null) {
            if (!new Nova(gravada.getRequisicao(), gravada.getValidaAte(), gravada.getObservacoes(), convites(id).keySet(), linhas(id)).equals(n)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return cotacao(gravada);
        }
        if (n.validaAte().isBefore(documentos.hoje())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (n.requisicao() != null && !bd.fetchExists(REQUISICAO_COMPRA, REQUISICAO_COMPRA.ID.eq(n.requisicao()))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        if (!fornecedores.obter(n.fornecedores()).values().stream().allMatch(Fornecedores.Fornecedor::activo)) throw new Recusa(CodigoErro.FORNECEDOR_INACTIVO);
        produtos.exigir(n.linhas().stream().map(Linha::produto).filter(Objects::nonNull).collect(Collectors.toSet()));

        // Por fim: a série fica trancada até ao fim da transacção.
        var agora = Campos.instante(clock.instant());
        var numero = series.numerar(Series.Tipo.COTACAO_RFQ, agora);
        var r = bd.newRecord(COTACAO_COMPRA);
        r.setId(id);
        r.setSerie(numero.serie());
        r.setSequencia(numero.sequencia());
        r.setNumero(numero.texto());
        r.setData(agora);
        r.setRequisicao(n.requisicao());
        r.setValidaAte(n.validaAte());
        r.setEstado(Estado.RASCUNHO.name());
        r.setObservacoes(n.observacoes());
        r.setCriadaPor(autor);
        r.setCriadaEm(agora);
        r.insert();
        bd.batchInsert(IntStream.range(0, n.linhas().size()).mapToObj(i -> {
            var l = n.linhas().get(i);
            var g = bd.newRecord(COTACAO_COMPRA_LINHA);
            g.setCotacao(id);
            g.setOrdem(i + 1);
            g.setProduto(l.produto());
            g.setDescricao(l.descricao());
            g.setUnidadeMedida(l.unidadeMedida());
            g.setQuantidade(l.quantidade());
            g.setEspecificacoes(l.especificacoes());
            return g;
        }).toList()).execute();
        bd.batchInsert(n.fornecedores().stream().map(f -> {
            var g = bd.newRecord(COTACAO_COMPRA_FORNECEDOR);
            g.setCotacao(id);
            g.setFornecedor(f);
            return g;
        }).toList()).execute();
        return cotacao(r);
    }

    Cotacao enviar(UUID id, UUID autor) {
        var r = trancarValidaEm(id, EnumSet.of(Estado.RASCUNHO));
        if (convites(id).isEmpty()) throw new Recusa(CodigoErro.COTACAO_SEM_FORNECEDORES);
        return passar(r, Estado.ENVIADA, "ENVIAR", Map.of(), autor);
    }

    Cotacao responder(UUID id, UUID fornecedor, Resposta nova, UUID autor) {
        var r = trancarValidaEm(id, EnumSet.of(Estado.ENVIADA, Estado.RESPONDIDA));
        var convite = convite(id, fornecedor);
        var pedidas = linhas(id);
        if (nova.linhas().stream().anyMatch(p -> p.ordem() > pedidas.size())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var precos = nova.linhas().stream().map(p -> {
            var g = bd.newRecord(COTACAO_COMPRA_RESPOSTA);
            g.setCotacao(id);
            g.setFornecedor(fornecedor);
            g.setOrdem(p.ordem());
            g.setPrecoUnitario(p.precoUnitario());
            g.setSubtotal(pedidas.get(p.ordem() - 1).quantidade().multiply(p.precoUnitario()).setScale(2, RoundingMode.HALF_UP));
            g.setPrazoEntregaDias(Objects.requireNonNullElse(p.prazoEntregaDias(), nova.prazoEntregaDias()));
            g.setMarca(p.marca());
            g.setObservacoes(p.observacoes());
            return g;
        }).toList();
        var total = precos.stream().map(p -> p.getSubtotal()).reduce(BigDecimal.ZERO, BigDecimal::add);
        DocumentosDeCompra.exigirValor(total);

        convite.setRespondidaEm(clock.instant());
        convite.setTotal(total);
        convite.setPrazoEntregaDias(nova.prazoEntregaDias());
        convite.setCondicoesPagamento(nova.condicoesPagamento());
        convite.setObservacoes(nova.observacoes());
        convite.update();
        bd.deleteFrom(COTACAO_COMPRA_RESPOSTA).where(COTACAO_COMPRA_RESPOSTA.COTACAO.eq(id)).and(COTACAO_COMPRA_RESPOSTA.FORNECEDOR.eq(fornecedor)).execute();
        bd.batchInsert(precos).execute();
        return passar(r, Estado.RESPONDIDA, "RESPONDER", Map.of("fornecedor", fornecedor.toString(), "total", total.toPlainString()), autor);
    }

    Cotacao adjudicar(UUID id, UUID fornecedor, UUID autor) {
        var r = trancarValidaEm(id, EnumSet.of(Estado.RESPONDIDA));
        if (convite(id, fornecedor).getRespondidaEm() == null) throw new Recusa(CodigoErro.VENCEDOR_SEM_RESPOSTA);
        if (bd.fetchCount(COTACAO_COMPRA_RESPOSTA, COTACAO_COMPRA_RESPOSTA.COTACAO.eq(id).and(COTACAO_COMPRA_RESPOSTA.FORNECEDOR.eq(fornecedor))) != linhas(id).size()) throw new Recusa(CodigoErro.COTACAO_INCOMPLETA);
        r.setVencedor(fornecedor);
        return passar(r, Estado.ADJUDICADA, "ADJUDICAR", Map.of("fornecedor", fornecedor.toString()), autor);
    }

    Cotacao cancelar(UUID id, String motivo, UUID autor) {
        var r = trancarEm(id, POR_FECHAR);
        r.setMotivoFim(motivo);
        return passar(r, Estado.CANCELADA, "CANCELAR", Map.of("motivo", motivo), autor);
    }

    /** Tranca a cotação até ao fim da transacção: só dá um pedido. */
    Proposta adjudicada(UUID id, UUID requisicao) {
        var r = trancarEm(id, EnumSet.of(Estado.ADJUDICADA));
        if (r.getRequisicao() != null && !r.getRequisicao().equals(requisicao)) throw new Recusa(CodigoErro.COTACAO_DE_OUTRA_REQUISICAO);
        if (bd.fetchExists(PEDIDO_COMPRA, PEDIDO_COMPRA.COTACAO.eq(id))) throw new Recusa(CodigoErro.COTACAO_JA_CONVERTIDA);
        var pedidas = linhas(id);
        var precos = bd.selectFrom(COTACAO_COMPRA_RESPOSTA).where(COTACAO_COMPRA_RESPOSTA.COTACAO.eq(id)).and(COTACAO_COMPRA_RESPOSTA.FORNECEDOR.eq(r.getVencedor())).orderBy(COTACAO_COMPRA_RESPOSTA.ORDEM)
            .fetch(COTACAO_COMPRA_RESPOSTA.PRECO_UNITARIO);
        // Por defesa: adjudicar já o recusa.
        if (precos.size() != pedidas.size()) throw new Recusa(CodigoErro.COTACAO_INCOMPLETA);
        var c = convite(id, r.getVencedor());
        return new Proposta(r.getVencedor(), c.getPrazoEntregaDias(), c.getCondicoesPagamento(), pedidas, precos);
    }

    @Transactional(readOnly = true)
    Cotacao consultar(UUID id) {
        return cotacao(bd.fetchOptional(COTACAO_COMPRA, COTACAO_COMPRA.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    @Transactional(readOnly = true)
    Pagina listar(Campos.Filtro f, Filtrado estado, UUID requisicao) {
        var vencida = COTACAO_COMPRA.ESTADO.in(POR_FECHAR.stream().map(Enum::name).toList()).and(COTACAO_COMPRA.VALIDA_ATE.lt(documentos.hoje()));
        var filtro = DSL.noCondition();
        if (f.pesquisa() != null) filtro = filtro.and(COTACAO_COMPRA.NUMERO.containsIgnoreCase(f.pesquisa()));
        if (estado != null) filtro = filtro.and(estado == Filtrado.VENCIDA ? vencida : COTACAO_COMPRA.ESTADO.eq(estado.name()));
        if (requisicao != null) filtro = filtro.and(COTACAO_COMPRA.REQUISICAO.eq(requisicao));
        var convidados = convites(DSL.noCondition());
        var respostas = convites(COTACAO_COMPRA_FORNECEDOR.RESPONDIDA_EM.isNotNull());
        var itens = bd.select(COTACAO_COMPRA.ID, COTACAO_COMPRA.NUMERO, COTACAO_COMPRA.DATA, COTACAO_COMPRA.ESTADO, COTACAO_COMPRA.VALIDA_ATE, COTACAO_COMPRA.REQUISICAO, REQUISICAO_COMPRA.NUMERO, convidados, respostas)
            .from(COTACAO_COMPRA).leftJoin(REQUISICAO_COMPRA).on(REQUISICAO_COMPRA.ID.eq(COTACAO_COMPRA.REQUISICAO)).where(filtro)
            .orderBy(COTACAO_COMPRA.CRIADA_EM.desc(), COTACAO_COMPRA.SEQUENCIA.desc(), COTACAO_COMPRA.ID).limit(Campos.POR_PAGINA).offset(f.saltar())
            .fetch(r -> new Resumo(r.value1(), r.value2(), r.value3(), Estado.valueOf(r.value4()), vencida(Estado.valueOf(r.value4()), r.value5()), r.value5(),
                r.value6() == null ? null : new Referencia(r.value6(), r.value7()), r.value8(), r.value9()));
        var indicadores = bd.select(DSL.count(), contar(Estado.ENVIADA, vencida), contar(Estado.RESPONDIDA, vencida), contar(Estado.ADJUDICADA, vencida)).from(COTACAO_COMPRA)
            .fetchSingle(r -> new Indicadores(r.value1(), r.value2(), r.value3(), r.value4()));
        return new Pagina(itens, bd.fetchCount(COTACAO_COMPRA, filtro), indicadores);
    }

    private static Field<Integer> contar(Estado estado, Condition vencida) {
        return DSL.count().filterWhere(COTACAO_COMPRA.ESTADO.eq(estado.name()).andNot(vencida));
    }

    private Field<Integer> convites(Condition quais) {
        return DSL.field(bd.selectCount().from(COTACAO_COMPRA_FORNECEDOR).where(COTACAO_COMPRA_FORNECEDOR.COTACAO.eq(COTACAO_COMPRA.ID)).and(quais));
    }

    private CotacaoCompraRecord trancarEm(UUID id, Set<Estado> estados) {
        var r = bd.selectFrom(COTACAO_COMPRA).where(COTACAO_COMPRA.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (!estados.contains(Estado.valueOf(r.getEstado()))) throw DocumentosDeCompra.noutroEstado(Series.Tipo.COTACAO_RFQ, r.getNumero(), r.getEstado());
        return r;
    }

    private CotacaoCompraRecord trancarValidaEm(UUID id, Set<Estado> estados) {
        var r = trancarEm(id, estados);
        if (vencida(Estado.valueOf(r.getEstado()), r.getValidaAte())) throw new Recusa(CodigoErro.COTACAO_VENCIDA);
        return r;
    }

    private boolean vencida(Estado estado, LocalDate validaAte) {
        return POR_FECHAR.contains(estado) && validaAte.isBefore(documentos.hoje());
    }

    /** A cotação não diz quem lhe mexeu: fica na auditoria. */
    private Cotacao passar(CotacaoCompraRecord r, Estado estado, String operacao, Map<String, String> mais, UUID autor) {
        var depois = new LinkedHashMap<String, String>(mais);
        depois.put("estado", estado.name());
        auditoria.registar(TABELA, r.getId().toString(), operacao, Map.of("estado", r.getEstado()), depois, autor);
        r.setEstado(estado.name());
        r.update();
        return cotacao(r);
    }

    private Map<UUID, CotacaoCompraFornecedorRecord> convites(UUID cotacao) {
        return bd.selectFrom(COTACAO_COMPRA_FORNECEDOR).where(COTACAO_COMPRA_FORNECEDOR.COTACAO.eq(cotacao)).fetchMap(COTACAO_COMPRA_FORNECEDOR.FORNECEDOR);
    }

    private CotacaoCompraFornecedorRecord convite(UUID cotacao, UUID fornecedor) {
        var convite = convites(cotacao).get(fornecedor);
        if (convite == null) throw new Recusa(CodigoErro.FORNECEDOR_NAO_CONVIDADO);
        return convite;
    }

    private List<Linha> linhas(UUID cotacao) {
        return bd.selectFrom(COTACAO_COMPRA_LINHA).where(COTACAO_COMPRA_LINHA.COTACAO.eq(cotacao)).orderBy(COTACAO_COMPRA_LINHA.ORDEM)
            .fetch(l -> new Linha(l.getProduto(), l.getDescricao(), l.getUnidadeMedida(), l.getQuantidade(), l.getEspecificacoes()));
    }

    private Cotacao cotacao(CotacaoCompraRecord r) {
        var requisicao = r.getRequisicao() == null ? null : bd.select(REQUISICAO_COMPRA.ID, REQUISICAO_COMPRA.NUMERO).from(REQUISICAO_COMPRA).where(REQUISICAO_COMPRA.ID.eq(r.getRequisicao()))
            .fetchSingle(q -> new Referencia(q.value1(), q.value2()));
        var pedido = bd.select(PEDIDO_COMPRA.ID, PEDIDO_COMPRA.NUMERO).from(PEDIDO_COMPRA).where(PEDIDO_COMPRA.COTACAO.eq(r.getId())).fetchOne(p -> new Referencia(p.value1(), p.value2()));
        var estado = Estado.valueOf(r.getEstado());
        var linhas = linhas(r.getId());
        return new Cotacao(r.getId(), r.getNumero(), r.getData(), requisicao, r.getValidaAte(), estado, vencida(estado, r.getValidaAte()), r.getVencedor(), pedido, r.getObservacoes(), r.getMotivoFim(), r.getCriadaEm(),
            IntStream.range(0, linhas.size()).mapToObj(i -> {
                var l = linhas.get(i);
                return new LinhaGravada(i + 1, l.produto(), l.descricao(), l.unidadeMedida(), l.quantidade().toPlainString(), l.especificacoes());
            }).toList(), convidados(r.getId()));
    }

    private List<Convidado> convidados(UUID cotacao) {
        var convites = convites(cotacao);
        var nomes = fornecedores.obter(convites.keySet());
        var precos = bd.selectFrom(COTACAO_COMPRA_RESPOSTA).where(COTACAO_COMPRA_RESPOSTA.COTACAO.eq(cotacao)).orderBy(COTACAO_COMPRA_RESPOSTA.ORDEM).fetch().stream()
            .collect(Collectors.groupingBy(p -> p.getFornecedor(), Collectors.mapping(p -> new LinhaDaResposta(p.getOrdem(), p.getPrecoUnitario().toPlainString(), p.getSubtotal().toPlainString(), p.getPrazoEntregaDias(),
                p.getMarca(), p.getObservacoes()), Collectors.toList())));
        return convites.values().stream().map(c -> new Convidado(c.getFornecedor(), nomes.get(c.getFornecedor()).nome(), c.getRespondidaEm(), c.getTotal() == null ? null : c.getTotal().toPlainString(), c.getPrazoEntregaDias(),
            c.getCondicoesPagamento(), c.getObservacoes(), precos.getOrDefault(c.getFornecedor(), List.of()))).sorted(Comparator.comparing(Convidado::nome).thenComparing(Convidado::fornecedor)).toList();
    }
}
