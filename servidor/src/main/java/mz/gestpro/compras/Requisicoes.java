package mz.gestpro.compras;

import static mz.gestprobd.Tables.PEDIDO_COMPRA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA_LINHA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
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
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.RequisicaoCompraRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Quem muda uma requisição tranca primeiro a linha dela, e só depois lê o estado. Os estados estão em docs/contratos/compras.md. */
@Service
@Transactional
class Requisicoes {
    private static final String TABELA = "requisicao_compra";

    enum Estado { RASCUNHO, EM_APROVACAO, APROVADA, REJEITADA, CANCELADA, CONVERTIDA }

    enum Prioridade { BAIXA, MEDIA, ALTA, URGENTE }

    record Cabecalho(Instant data, String departamento, Prioridade prioridade, String justificacao, LocalDate entregaDesejada, String observacoes) {}

    record Linha(UUID produto, String descricao, String unidadeMedida, BigDecimal quantidade, BigDecimal precoEstimado, String observacoes) {
        BigDecimal subtotal() {
            return quantidade.multiply(precoEstimado).setScale(2, RoundingMode.HALF_UP);
        }
    }

    record Resumo(UUID id, String numero, Instant data, String solicitante, String departamento, Prioridade prioridade, Estado estado, String total) {}

    record Indicadores(int total, int pendentes, int aprovadas, String valor) {}

    record Pagina(List<Resumo> itens, int total, Indicadores indicadores) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinhaGravada(int ordem, UUID produto, String descricao, String unidadeMedida, String quantidade, String precoEstimado, String subtotal, String observacoes) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Requisicao(UUID id, String numero, Instant data, UUID solicitante, String solicitanteNome, String departamento, Prioridade prioridade, String justificacao, LocalDate entregaDesejada,
        String observacoes, String total, Estado estado, String motivoFim, Instant criadaEm, List<LinhaGravada> linhas, List<Aprovacoes.Nivel> niveis, Referencia pedido) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DocumentosDeCompra documentos;
    private final Aprovacoes aprovacoes;
    private final Produtos produtos;
    private final Series series;
    private final Auditoria auditoria;

    Requisicoes(DSLContext bd, Clock clock, DocumentosDeCompra documentos, Aprovacoes aprovacoes, Produtos produtos, Series series, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.aprovacoes = aprovacoes;
        this.produtos = produtos;
        this.series = series;
        this.auditoria = auditoria;
    }

    Requisicao criar(UUID id, Cabecalho c, List<Linha> linhas, UtilizadorAutenticado autor) {
        documentos.trancar("requisicao", id);
        var gravada = bd.fetchOne(REQUISICAO_COMPRA, REQUISICAO_COMPRA.ID.eq(id));
        if (gravada != null) {
            if (!gravada.getSolicitante().equals(autor.id()) || !cabecalho(gravada).equals(c) || !linhas(id).equals(linhas)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return requisicao(gravada);
        }
        documentos.exigirQueNaoSejaFutura(c.data());
        var total = linhas.stream().map(Linha::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        DocumentosDeCompra.exigirValor(total);
        produtos.exigir(linhas.stream().map(Linha::produto).filter(Objects::nonNull).collect(Collectors.toSet()));

        // Por fim: a série fica trancada até ao fim da transacção.
        var numero = series.numerar(Series.Tipo.REQUISICAO_COMPRA, c.data());
        var r = bd.newRecord(REQUISICAO_COMPRA);
        r.setId(id);
        r.setSerie(numero.serie());
        r.setSequencia(numero.sequencia());
        r.setNumero(numero.texto());
        r.setSolicitante(autor.id());
        r.setSolicitanteNome(autor.nome());
        preencher(r, c);
        r.setTotal(total);
        r.setEstado(Estado.RASCUNHO.name());
        r.setCriadaEm(clock.instant());
        r.insert();
        bd.batchInsert(IntStream.range(0, linhas.size()).mapToObj(i -> {
            var l = linhas.get(i);
            var g = bd.newRecord(REQUISICAO_COMPRA_LINHA);
            g.setRequisicao(id);
            g.setOrdem(i + 1);
            g.setProduto(l.produto());
            g.setDescricao(l.descricao());
            g.setUnidadeMedida(l.unidadeMedida());
            g.setQuantidade(l.quantidade());
            g.setPrecoEstimado(l.precoEstimado());
            g.setSubtotal(l.subtotal());
            g.setObservacoes(l.observacoes());
            return g;
        }).toList()).execute();
        return consultar(id);
    }

    Requisicao alterar(UUID id, Cabecalho novo, UUID autor) {
        var r = trancarEm(id, Set.of(Estado.RASCUNHO));
        documentos.exigirQueNaoSejaFutura(novo.data());
        // O número é do ano dela.
        if (Maputo.dia(novo.data()).getYear() != Maputo.dia(r.getData()).getYear()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var antes = cabecalho(r);
        if (!antes.equals(novo)) {
            preencher(r, novo);
            r.update();
            auditoria.registar(TABELA, id.toString(), "ALTERAR", mudou(antes, novo), mudou(novo, antes), autor);
        }
        return requisicao(r);
    }

    Requisicao submeter(UUID id, UUID autor) {
        var circuito = aprovacoes.trancarCircuito(Aprovavel.REQUISICAO_COMPRA);
        var r = trancarEm(id, Set.of(Estado.RASCUNHO));
        return passar(r, aprovacoes.abrir(circuito, id, r.getTotal()) ? Estado.EM_APROVACAO : Estado.APROVADA, null, "SUBMETER", autor);
    }

    /** Não vai à auditoria: a decisão diz quem a tomou. */
    Requisicao decidir(UUID id, Aprovacoes.Decisao d, UUID autor) {
        var r = trancar(id);
        if (Estado.valueOf(r.getEstado()) != Estado.EM_APROVACAO) throw Aprovacoes.encerrada();
        switch (aprovacoes.decidir(Aprovavel.REQUISICAO_COMPRA, id, d, autor)) {
            case ESPERA -> { }
            case APROVADO -> gravarEstado(r, Estado.APROVADA, null);
            case REJEITADO -> gravarEstado(r, Estado.REJEITADA, d.observacoes());
        }
        return requisicao(r);
    }

    Requisicao cancelar(UUID id, String motivo, UUID autor) {
        return passar(trancarEm(id, EnumSet.of(Estado.RASCUNHO, Estado.EM_APROVACAO, Estado.APROVADA)), Estado.CANCELADA, motivo, "CANCELAR", autor);
    }

    /** Só {@link Pedidos#converter} a chama, na mesma transacção. */
    void converter(UUID id, UUID autor) {
        passar(trancarEm(id, Set.of(Estado.APROVADA)), Estado.CONVERTIDA, null, "CONVERTER", autor);
    }

    @Transactional(readOnly = true)
    Requisicao consultar(UUID id) {
        return requisicao(bd.fetchOptional(REQUISICAO_COMPRA, REQUISICAO_COMPRA.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    @Transactional(readOnly = true)
    Pagina listar(Campos.Filtro f, Estado estado, Prioridade prioridade) {
        var filtro = DSL.noCondition();
        if (f.pesquisa() != null) filtro = filtro.and(DSL.or(REQUISICAO_COMPRA.NUMERO.containsIgnoreCase(f.pesquisa()), REQUISICAO_COMPRA.DEPARTAMENTO.containsIgnoreCase(f.pesquisa()),
            REQUISICAO_COMPRA.SOLICITANTE_NOME.containsIgnoreCase(f.pesquisa())));
        if (estado != null) filtro = filtro.and(REQUISICAO_COMPRA.ESTADO.eq(estado.name()));
        if (prioridade != null) filtro = filtro.and(REQUISICAO_COMPRA.PRIORIDADE.eq(prioridade.name()));
        var itens = bd.selectFrom(REQUISICAO_COMPRA).where(filtro).orderBy(REQUISICAO_COMPRA.CRIADA_EM.desc(), REQUISICAO_COMPRA.SEQUENCIA.desc(), REQUISICAO_COMPRA.ID)
            .limit(Campos.POR_PAGINA).offset(f.saltar()).fetch(r -> new Resumo(r.getId(), r.getNumero(), r.getData(), r.getSolicitanteNome(), r.getDepartamento(), Prioridade.valueOf(r.getPrioridade()),
                Estado.valueOf(r.getEstado()), r.getTotal().toPlainString()));
        var indicadores = bd.select(DSL.count(), DSL.count().filterWhere(REQUISICAO_COMPRA.ESTADO.eq(Estado.EM_APROVACAO.name())), DSL.count().filterWhere(REQUISICAO_COMPRA.ESTADO.eq(Estado.APROVADA.name())),
            DSL.coalesce(DSL.sum(REQUISICAO_COMPRA.TOTAL), BigDecimal.ZERO)).from(REQUISICAO_COMPRA).fetchSingle(r -> new Indicadores(r.value1(), r.value2(), r.value3(), r.value4().setScale(2).toPlainString()));
        return new Pagina(itens, bd.fetchCount(REQUISICAO_COMPRA, filtro), indicadores);
    }

    private RequisicaoCompraRecord trancar(UUID id) {
        return bd.selectFrom(REQUISICAO_COMPRA).where(REQUISICAO_COMPRA.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private RequisicaoCompraRecord trancarEm(UUID id, Set<Estado> estados) {
        var r = trancar(id);
        if (!estados.contains(Estado.valueOf(r.getEstado()))) throw DocumentosDeCompra.noutroEstado(Series.Tipo.REQUISICAO_COMPRA, r.getNumero(), r.getEstado());
        return r;
    }

    /** A requisição não diz quem lhe mudou o estado: fica na auditoria. */
    private Requisicao passar(RequisicaoCompraRecord r, Estado estado, String motivo, String operacao, UUID autor) {
        var depois = new LinkedHashMap<String, String>();
        depois.put("estado", estado.name());
        if (motivo != null) depois.put("motivo", motivo);
        auditoria.registar(TABELA, r.getId().toString(), operacao, Map.of("estado", r.getEstado()), depois, autor);
        gravarEstado(r, estado, motivo);
        return requisicao(r);
    }

    private static void gravarEstado(RequisicaoCompraRecord r, Estado estado, String motivo) {
        r.setEstado(estado.name());
        r.setMotivoFim(motivo);
        r.update();
    }

    private static void preencher(RequisicaoCompraRecord r, Cabecalho c) {
        r.setData(c.data());
        r.setDepartamento(c.departamento());
        r.setPrioridade(c.prioridade().name());
        r.setJustificacao(c.justificacao());
        r.setEntregaDesejada(c.entregaDesejada());
        r.setObservacoes(c.observacoes());
    }

    private static Cabecalho cabecalho(RequisicaoCompraRecord r) {
        return new Cabecalho(r.getData(), r.getDepartamento(), Prioridade.valueOf(r.getPrioridade()), r.getJustificacao(), r.getEntregaDesejada(), r.getObservacoes());
    }

    /** O que {@code deste} tem de diferente do outro. */
    private static Map<String, Object> mudou(Cabecalho deste, Cabecalho outro) {
        var m = new LinkedHashMap<String, Object>();
        mudou(m, "data", deste.data(), outro.data());
        mudou(m, "departamento", deste.departamento(), outro.departamento());
        mudou(m, "prioridade", deste.prioridade(), outro.prioridade());
        mudou(m, "justificacao", deste.justificacao(), outro.justificacao());
        mudou(m, "entregaDesejada", deste.entregaDesejada(), outro.entregaDesejada());
        mudou(m, "observacoes", deste.observacoes(), outro.observacoes());
        return m;
    }

    private static void mudou(Map<String, Object> m, String campo, Object este, Object outro) {
        if (!Objects.equals(este, outro)) m.put(campo, Objects.toString(este, ""));
    }

    private List<Linha> linhas(UUID requisicao) {
        return bd.selectFrom(REQUISICAO_COMPRA_LINHA).where(REQUISICAO_COMPRA_LINHA.REQUISICAO.eq(requisicao)).orderBy(REQUISICAO_COMPRA_LINHA.ORDEM)
            .fetch(l -> new Linha(l.getProduto(), l.getDescricao(), l.getUnidadeMedida(), l.getQuantidade(), l.getPrecoEstimado(), l.getObservacoes()));
    }

    private Requisicao requisicao(RequisicaoCompraRecord r) {
        var linhas = linhas(r.getId());
        var pedido = bd.select(PEDIDO_COMPRA.ID, PEDIDO_COMPRA.NUMERO).from(PEDIDO_COMPRA).where(PEDIDO_COMPRA.REQUISICAO.eq(r.getId())).fetchOne(p -> new Referencia(p.value1(), p.value2()));
        return new Requisicao(r.getId(), r.getNumero(), r.getData(), r.getSolicitante(), r.getSolicitanteNome(), r.getDepartamento(), Prioridade.valueOf(r.getPrioridade()), r.getJustificacao(),
            r.getEntregaDesejada(), r.getObservacoes(), r.getTotal().toPlainString(), Estado.valueOf(r.getEstado()), r.getMotivoFim(), r.getCriadaEm(), IntStream.range(0, linhas.size()).mapToObj(i -> {
                var l = linhas.get(i);
                return new LinhaGravada(i + 1, l.produto(), l.descricao(), l.unidadeMedida(), l.quantidade().toPlainString(), l.precoEstimado().toPlainString(), l.subtotal().toPlainString(), l.observacoes());
            }).toList(), aprovacoes.niveis(Aprovavel.REQUISICAO_COMPRA, r.getId(), r.getEstado().equals(Estado.EM_APROVACAO.name())), pedido);
    }
}
