package mz.gestpro.compras;

import static mz.gestprobd.Tables.COTACAO_COMPRA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA_LINHA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA_LINHA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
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
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.Fornecedores;
import mz.gestpro.nucleo.Fornecedores.Fornecedor;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.PedidoCompraRecord;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Quem muda um pedido tranca primeiro a linha dele, e só depois lê o estado e o que já se recebeu. Receber está em {@link Recepcoes}. */
@Service
@Transactional
class Pedidos {
    private static final String TABELA = "pedido_compra";

    enum Estado { RASCUNHO, ENVIADO, CONFIRMADO, EM_TRANSITO, RECEBIDO_PARCIAL, RECEBIDO_TOTAL, FECHADO_EM_FALTA, CANCELADO }

    private static final Set<Estado> EM_ANDAMENTO = EnumSet.of(Estado.ENVIADO, Estado.CONFIRMADO, Estado.EM_TRANSITO, Estado.RECEBIDO_PARCIAL);

    /** O que se pode editar. */
    record Cabecalho(String condicoesPagamento, int prazoEntregaDias, LocalDate entregaPrevista, String enderecoEntrega, String observacoes) {}

    /** @param taxaIva num pedido novo, nula com produto: é a dele no dia */
    record Linha(UUID produto, String descricao, String unidadeMedida, BigDecimal quantidade, BigDecimal precoUnitario, BigDecimal desconto, BigDecimal taxaIva, String observacoes) {
        /** Exacto, sem IVA. */
        BigDecimal liquido() {
            return quantidade.multiply(precoUnitario).subtract(desconto);
        }

        BigDecimal total() {
            return liquido().multiply(BigDecimal.ONE.add(taxaIva)).setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal custoUnitario() {
            return liquido().divide(quantidade, 6, RoundingMode.HALF_UP);
        }

        Linha comTaxa(BigDecimal taxa) {
            return new Linha(produto, descricao, unidadeMedida, quantidade, precoUnitario, desconto, taxa, observacoes);
        }
    }

    record Novo(UUID fornecedor, Instant data, Cabecalho cabecalho, List<Linha> linhas) {}

    record Resumo(UUID id, String numero, Instant data, UUID fornecedor, String fornecedorNome, Estado estado, String total, LocalDate entregaPrevista) {}

    record Indicadores(int total, int emAndamento, int recebidos, String valor) {}

    record Pagina(List<Resumo> itens, int total, Indicadores indicadores) {}

    /**
     * @param recebida      só o que se aceitou
     * @param controlaStock o do produto de hoje; falso sem produto. Serve ao ecrã para pedir o armazém: quem decide é {@link Recepcoes}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinhaGravada(int ordem, UUID produto, String descricao, String unidadeMedida, String quantidade, String precoUnitario, String desconto, String taxaIva, String total, String observacoes,
        String recebida, String emFalta, boolean controlaStock) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LinhaDaRecepcao(int ordem, int pedidoLinha, String recebida, String aceite, String rejeitada, String motivoRejeicao, String observacoes) {}

    record Divida(UUID id, String numero, String valor, String emFalta, Instant venceEm) {}

    /** @param conta nula se não deu dívida */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Recepcao(UUID id, Instant data, UUID armazem, String guia, String observacoes, UUID responsavel, String responsavelNome, Instant registadaEm, boolean comDivergencia, List<LinhaDaRecepcao> linhas, Divida conta) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Pedido(UUID id, String numero, Instant data, UUID fornecedor, String fornecedorNome, Referencia requisicao, Referencia cotacao, String subtotal, String desconto, String iva, String total,
        String condicoesPagamento, int prazoEntregaDias, LocalDate entregaPrevista, String enderecoEntrega, String observacoes, Estado estado, String motivoFim, Instant criadoEm, List<LinhaGravada> linhas,
        List<Aprovacoes.Nivel> niveis, List<Recepcao> recepcoes) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DocumentosDeCompra documentos;
    private final Aprovacoes aprovacoes;
    private final Requisicoes requisicoes;
    private final Cotacoes cotacoes;
    private final Fornecedores fornecedores;
    private final Produtos produtos;
    private final TaxasDeIva taxas;
    private final Series series;
    private final ContasAPagar contas;
    private final Auditoria auditoria;

    Pedidos(DSLContext bd, Clock clock, DocumentosDeCompra documentos, Aprovacoes aprovacoes, Requisicoes requisicoes, Cotacoes cotacoes, Fornecedores fornecedores, Produtos produtos, TaxasDeIva taxas, Series series, ContasAPagar contas, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.aprovacoes = aprovacoes;
        this.requisicoes = requisicoes;
        this.cotacoes = cotacoes;
        this.fornecedores = fornecedores;
        this.produtos = produtos;
        this.taxas = taxas;
        this.series = series;
        this.contas = contas;
        this.auditoria = auditoria;
    }

    Pedido criar(UUID id, Novo n, UUID autor) {
        documentos.trancar("pedido", id);
        var gravado = bd.fetchOne(PEDIDO_COMPRA, PEDIDO_COMPRA.ID.eq(id));
        if (gravado != null) {
            if (gravado.getCotacao() != null || !novo(gravado).equals(n)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return pedido(gravado);
        }
        documentos.exigirQueNaoSejaFutura(n.data());
        exigirActivo(n.fornecedor());
        if (n.linhas().stream().anyMatch(l -> l.liquido().signum() < 0)) throw new Recusa(CodigoErro.DESCONTO_EXCEDE_A_LINHA);
        return gravar(id, n.fornecedor(), n.data(), n.cabecalho(), comTaxas(n.linhas(), n.data()), null, null, autor);
    }

    /** As linhas são as da cotação e os preços os do vencedor. Cancelar depois o pedido não devolve a requisição. */
    Pedido converter(UUID id, UUID requisicao, UUID cotacao, UUID autor) {
        documentos.trancar("pedido", id);
        var gravado = bd.fetchOne(PEDIDO_COMPRA, PEDIDO_COMPRA.ID.eq(id));
        if (gravado != null) {
            if (!cotacao.equals(gravado.getCotacao()) || !requisicao.equals(gravado.getRequisicao())) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return pedido(gravado);
        }
        requisicoes.converter(requisicao, autor);
        var p = cotacoes.adjudicada(cotacao, requisicao);
        exigirActivo(p.fornecedor());
        var agora = Campos.instante(clock.instant());
        var normal = p.linhas().stream().allMatch(l -> l.produto() != null) ? null : taxas.vigente("NORMAL", agora);
        var linhas = IntStream.range(0, p.linhas().size()).mapToObj(i -> {
            var l = p.linhas().get(i);
            if (l.produto() == null && normal == null) throw new Recusa(CodigoErro.TAXA_IVA_SEM_VIGENCIA);
            return new Linha(l.produto(), l.descricao(), l.unidadeMedida(), l.quantidade(), p.precos().get(i), new BigDecimal("0.00"), l.produto() == null ? normal : null, null);
        }).toList();
        var cabecalho = new Cabecalho(Objects.requireNonNullElse(p.condicoesPagamento(), "30 dias"), p.prazoEntregaDias(), documentos.hoje().plusDays(p.prazoEntregaDias()), "A definir", null);
        return gravar(id, p.fornecedor(), agora, cabecalho, comTaxas(linhas, agora), requisicao, cotacao, autor);
    }

    private void exigirActivo(UUID fornecedor) {
        if (!fornecedores.obter(Set.of(fornecedor)).get(fornecedor).activo()) throw new Recusa(CodigoErro.FORNECEDOR_INACTIVO);
    }

    private List<Linha> comTaxas(List<Linha> linhas, Instant data) {
        var livres = linhas.stream().filter(l -> l.produto() == null).map(Linha::taxaIva).collect(Collectors.toSet());
        if (!livres.isEmpty()) taxas.exigirVigentes(livres, data);
        var doDia = produtos.obter(linhas.stream().map(Linha::produto).filter(Objects::nonNull).collect(Collectors.toSet()), data);
        if (doDia.values().stream().anyMatch(p -> p.taxaIva() == null)) throw new Recusa(CodigoErro.TAXA_IVA_SEM_VIGENCIA);
        return linhas.stream().map(l -> l.produto() == null ? l : l.comTaxa(doDia.get(l.produto()).taxaIva())).toList();
    }

    /** No fim das verificações: a série fica trancada até ao fim da transacção. */
    private Pedido gravar(UUID id, UUID fornecedor, Instant data, Cabecalho c, List<Linha> linhas, UUID requisicao, UUID cotacao, UUID autor) {
        var totais = ContasDoPedido.totais(linhas);
        DocumentosDeCompra.exigirValor(totais.total());
        var numero = series.numerar(Series.Tipo.PEDIDO_COMPRA, data);
        var r = bd.newRecord(PEDIDO_COMPRA);
        r.setId(id);
        r.setSerie(numero.serie());
        r.setSequencia(numero.sequencia());
        r.setNumero(numero.texto());
        r.setData(data);
        r.setFornecedor(fornecedor);
        r.setRequisicao(requisicao);
        r.setCotacao(cotacao);
        r.setSubtotal(totais.subtotal());
        r.setDesconto(totais.desconto());
        r.setIva(totais.iva());
        r.setTotal(totais.total());
        preencher(r, c);
        r.setEstado(Estado.RASCUNHO.name());
        r.setCriadoPor(autor);
        r.setCriadoEm(clock.instant());
        r.insert();
        bd.batchInsert(IntStream.range(0, linhas.size()).mapToObj(i -> {
            var l = linhas.get(i);
            var g = bd.newRecord(PEDIDO_COMPRA_LINHA);
            g.setPedido(id);
            g.setOrdem(i + 1);
            g.setProduto(l.produto());
            g.setDescricao(l.descricao());
            g.setUnidadeMedida(l.unidadeMedida());
            g.setQuantidade(l.quantidade());
            g.setPrecoUnitario(l.precoUnitario());
            g.setDesconto(l.desconto());
            g.setTaxaIva(l.taxaIva());
            g.setTotal(l.total());
            g.setObservacoes(l.observacoes());
            return g;
        }).toList()).execute();
        return consultar(id);
    }

    Pedido alterar(UUID id, Cabecalho novo, UUID autor) {
        var r = trancarEm(id, Set.of(Estado.RASCUNHO));
        var antes = cabecalho(r);
        if (!antes.equals(novo)) {
            preencher(r, novo);
            r.update();
            auditoria.registar(TABELA, id.toString(), "ALTERAR", mudou(antes, novo), mudou(novo, antes), autor);
        }
        return pedido(r);
    }

    /** Com circuito, fica à espera das aprovações; sem ele, confirma-se à mão. */
    Pedido enviar(UUID id, UUID autor) {
        var circuito = aprovacoes.trancarCircuito(Aprovavel.PEDIDO_COMPRA);
        var r = trancarEm(id, Set.of(Estado.RASCUNHO));
        exigirActivo(r.getFornecedor());
        aprovacoes.abrir(circuito, id, r.getTotal());
        return passar(r, Estado.ENVIADO, null, "ENVIAR", autor);
    }

    /** Não vai à auditoria: a decisão diz quem a tomou. */
    Pedido decidir(UUID id, Aprovacoes.Decisao d, UUID autor) {
        var r = trancar(id);
        if (Estado.valueOf(r.getEstado()) != Estado.ENVIADO) throw Aprovacoes.encerrada();
        switch (aprovacoes.decidir(Aprovavel.PEDIDO_COMPRA, id, d, autor)) {
            case ESPERA -> { }
            case APROVADO -> gravarEstado(r, Estado.CONFIRMADO, null);
            case REJEITADO -> gravarEstado(r, Estado.CANCELADO, d.observacoes());
        }
        return pedido(r);
    }

    Pedido confirmar(UUID id, UUID autor) {
        var r = trancarEm(id, Set.of(Estado.ENVIADO));
        if (aprovacoes.niveis(Aprovavel.PEDIDO_COMPRA, id, true).stream().anyMatch(Aprovacoes.Nivel::corrente)) throw new Recusa(CodigoErro.PEDIDO_EM_APROVACAO);
        return passar(r, Estado.CONFIRMADO, null, "CONFIRMAR", autor);
    }

    Pedido porEmTransito(UUID id, UUID autor) {
        return passar(trancarEm(id, Set.of(Estado.CONFIRMADO)), Estado.EM_TRANSITO, null, "POR_EM_TRANSITO", autor);
    }

    /** A requisição de que nasceu fica CONVERTIDA. */
    Pedido cancelar(UUID id, String motivo, UUID autor) {
        return passar(trancarEm(id, EnumSet.of(Estado.RASCUNHO, Estado.ENVIADO, Estado.CONFIRMADO)), Estado.CANCELADO, motivo, "CANCELAR", autor);
    }

    /** O que falta já não vem. Não lança nada: cada recepção já deixou a sua dívida. */
    Pedido fecharEmFalta(UUID id, String motivo, UUID autor) {
        return passar(trancarEm(id, Set.of(Estado.RECEBIDO_PARCIAL)), Estado.FECHADO_EM_FALTA, motivo, "FECHAR_EM_FALTA", autor);
    }

    @Transactional(readOnly = true)
    Pedido consultar(UUID id) {
        return pedido(bd.fetchOptional(PEDIDO_COMPRA, PEDIDO_COMPRA.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    @Transactional(readOnly = true)
    Pagina listar(Campos.Filtro f, Estado estado, UUID fornecedor) {
        var filtro = DSL.noCondition();
        if (f.pesquisa() != null) filtro = filtro.and(PEDIDO_COMPRA.NUMERO.containsIgnoreCase(f.pesquisa()).or(PEDIDO_COMPRA.FORNECEDOR.in(comNome(f.pesquisa()))));
        if (estado != null) filtro = filtro.and(PEDIDO_COMPRA.ESTADO.eq(estado.name()));
        if (fornecedor != null) filtro = filtro.and(PEDIDO_COMPRA.FORNECEDOR.eq(fornecedor));
        var pagina = bd.selectFrom(PEDIDO_COMPRA).where(filtro).orderBy(PEDIDO_COMPRA.CRIADO_EM.desc(), PEDIDO_COMPRA.SEQUENCIA.desc(), PEDIDO_COMPRA.ID).limit(Campos.POR_PAGINA).offset(f.saltar()).fetch();
        var nomes = fornecedores.obter(Set.copyOf(pagina.getValues(PEDIDO_COMPRA.FORNECEDOR)));
        var itens = pagina.map(r -> new Resumo(r.getId(), r.getNumero(), r.getData(), r.getFornecedor(), nomes.get(r.getFornecedor()).nome(), Estado.valueOf(r.getEstado()), r.getTotal().toPlainString(), r.getEntregaPrevista()));
        var indicadores = bd.select(DSL.count(), DSL.count().filterWhere(PEDIDO_COMPRA.ESTADO.in(EM_ANDAMENTO.stream().map(Enum::name).toList())), DSL.count().filterWhere(PEDIDO_COMPRA.ESTADO.eq(Estado.RECEBIDO_TOTAL.name())),
            DSL.coalesce(DSL.sum(PEDIDO_COMPRA.TOTAL), BigDecimal.ZERO)).from(PEDIDO_COMPRA).fetchSingle(r -> new Indicadores(r.value1(), r.value2(), r.value3(), r.value4().setScale(2).toPlainString()));
        return new Pagina(itens, bd.fetchCount(PEDIDO_COMPRA, filtro), indicadores);
    }

    /** O nome é do Núcleo, que só responde por id. ponytail: lê os fornecedores todos a quem já se comprou; com milhares, o Núcleo que procure. */
    private Set<UUID> comNome(String parte) {
        var todos = bd.selectDistinct(PEDIDO_COMPRA.FORNECEDOR).from(PEDIDO_COMPRA).fetchSet(PEDIDO_COMPRA.FORNECEDOR);
        return fornecedores.obter(todos).values().stream().filter(f -> f.nome().toLowerCase().contains(parte.toLowerCase())).map(Fornecedor::id).collect(Collectors.toSet());
    }

    private PedidoCompraRecord trancar(UUID id) {
        return bd.selectFrom(PEDIDO_COMPRA).where(PEDIDO_COMPRA.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    PedidoCompraRecord trancarEm(UUID id, Set<Estado> estados) {
        var r = trancar(id);
        if (!estados.contains(Estado.valueOf(r.getEstado()))) throw DocumentosDeCompra.noutroEstado(Series.Tipo.PEDIDO_COMPRA, r.getNumero(), r.getEstado());
        return r;
    }

    /** O pedido não diz quem lhe mudou o estado: fica na auditoria. */
    private Pedido passar(PedidoCompraRecord r, Estado estado, String motivo, String operacao, UUID autor) {
        var depois = new LinkedHashMap<String, String>();
        depois.put("estado", estado.name());
        if (motivo != null) depois.put("motivo", motivo);
        auditoria.registar(TABELA, r.getId().toString(), operacao, Map.of("estado", r.getEstado()), depois, autor);
        gravarEstado(r, estado, motivo);
        return pedido(r);
    }

    private static void gravarEstado(PedidoCompraRecord r, Estado estado, String motivo) {
        r.setEstado(estado.name());
        r.setMotivoFim(motivo);
        r.update();
    }

    private static void preencher(PedidoCompraRecord r, Cabecalho c) {
        r.setCondicoesPagamento(c.condicoesPagamento());
        r.setPrazoEntregaDias(c.prazoEntregaDias());
        r.setEntregaPrevista(c.entregaPrevista());
        r.setEnderecoEntrega(c.enderecoEntrega());
        r.setObservacoes(c.observacoes());
    }

    private static Cabecalho cabecalho(PedidoCompraRecord r) {
        return new Cabecalho(r.getCondicoesPagamento(), r.getPrazoEntregaDias(), r.getEntregaPrevista(), r.getEnderecoEntrega(), r.getObservacoes());
    }

    /** Como veio no pedido: a taxa de um produto não se pediu. */
    private Novo novo(PedidoCompraRecord r) {
        return new Novo(r.getFornecedor(), r.getData(), cabecalho(r), linhas(r.getId()).stream().map(l -> l.produto() == null ? l : l.comTaxa(null)).toList());
    }

    /** O que {@code deste} tem de diferente do outro. */
    private static Map<String, Object> mudou(Cabecalho deste, Cabecalho outro) {
        var m = new LinkedHashMap<String, Object>();
        mudou(m, "condicoesPagamento", deste.condicoesPagamento(), outro.condicoesPagamento());
        mudou(m, "prazoEntregaDias", deste.prazoEntregaDias(), outro.prazoEntregaDias());
        mudou(m, "entregaPrevista", deste.entregaPrevista(), outro.entregaPrevista());
        mudou(m, "enderecoEntrega", deste.enderecoEntrega(), outro.enderecoEntrega());
        mudou(m, "observacoes", deste.observacoes(), outro.observacoes());
        return m;
    }

    private static void mudou(Map<String, Object> m, String campo, Object este, Object outro) {
        if (!Objects.equals(este, outro)) m.put(campo, Objects.toString(este, ""));
    }

    List<Linha> linhas(UUID pedido) {
        return bd.selectFrom(PEDIDO_COMPRA_LINHA).where(PEDIDO_COMPRA_LINHA.PEDIDO.eq(pedido)).orderBy(PEDIDO_COMPRA_LINHA.ORDEM)
            .fetch(l -> new Linha(l.getProduto(), l.getDescricao(), l.getUnidadeMedida(), l.getQuantidade(), l.getPrecoUnitario(), l.getDesconto(), l.getTaxaIva(), l.getObservacoes()));
    }

    /** O que já se aceitou de cada linha, pela ordem delas. Para decidir, só com o pedido trancado. */
    BigDecimal[] aceite(UUID pedido, int linhas) {
        var aceite = new BigDecimal[linhas];
        Arrays.fill(aceite, new BigDecimal("0.0000"));
        var soma = DSL.sum(RECEPCAO_COMPRA_LINHA.ACEITE);
        bd.select(RECEPCAO_COMPRA_LINHA.PEDIDO_ORDEM, soma).from(RECEPCAO_COMPRA_LINHA).where(RECEPCAO_COMPRA_LINHA.PEDIDO.eq(pedido)).groupBy(RECEPCAO_COMPRA_LINHA.PEDIDO_ORDEM)
            .forEach(r -> aceite[r.value1() - 1] = r.value2());
        return aceite;
    }

    private Pedido pedido(PedidoCompraRecord r) {
        var linhas = linhas(r.getId());
        var aceite = aceite(r.getId(), linhas.size());
        var fichas = produtos.obter(linhas.stream().map(Linha::produto).filter(Objects::nonNull).collect(Collectors.toSet()));
        return new Pedido(r.getId(), r.getNumero(), r.getData(), r.getFornecedor(), fornecedores.obter(Set.of(r.getFornecedor())).get(r.getFornecedor()).nome(),
            referencia(REQUISICAO_COMPRA, REQUISICAO_COMPRA.ID, REQUISICAO_COMPRA.NUMERO, r.getRequisicao()), referencia(COTACAO_COMPRA, COTACAO_COMPRA.ID, COTACAO_COMPRA.NUMERO, r.getCotacao()),
            r.getSubtotal().toPlainString(), r.getDesconto().toPlainString(), r.getIva().toPlainString(), r.getTotal().toPlainString(), r.getCondicoesPagamento(), r.getPrazoEntregaDias(), r.getEntregaPrevista(),
            r.getEnderecoEntrega(), r.getObservacoes(), Estado.valueOf(r.getEstado()), r.getMotivoFim(), r.getCriadoEm(), IntStream.range(0, linhas.size()).mapToObj(i -> {
                var l = linhas.get(i);
                return new LinhaGravada(i + 1, l.produto(), l.descricao(), l.unidadeMedida(), l.quantidade().toPlainString(), l.precoUnitario().toPlainString(), l.desconto().toPlainString(),
                    l.taxaIva().stripTrailingZeros().toPlainString(), l.total().toPlainString(), l.observacoes(), aceite[i].toPlainString(), l.quantidade().subtract(aceite[i]).toPlainString(),
                    l.produto() != null && fichas.get(l.produto()).controlaStock());
            }).toList(), aprovacoes.niveis(Aprovavel.PEDIDO_COMPRA, r.getId(), r.getEstado().equals(Estado.ENVIADO.name())), recepcoes(r.getId()));
    }

    private Referencia referencia(Table<?> tabela, Field<UUID> chave, Field<String> numero, UUID id) {
        return id == null ? null : bd.select(numero).from(tabela).where(chave.eq(id)).fetchSingle(n -> new Referencia(id, n.value1()));
    }

    private List<Recepcao> recepcoes(UUID pedido) {
        var gravadas = bd.selectFrom(RECEPCAO_COMPRA).where(RECEPCAO_COMPRA.PEDIDO.eq(pedido)).orderBy(RECEPCAO_COMPRA.REGISTADA_EM, RECEPCAO_COMPRA.ID).fetch();
        var linhas = bd.selectFrom(RECEPCAO_COMPRA_LINHA).where(RECEPCAO_COMPRA_LINHA.PEDIDO.eq(pedido)).orderBy(RECEPCAO_COMPRA_LINHA.ORDEM).fetchGroups(RECEPCAO_COMPRA_LINHA.RECEPCAO);
        var dividas = contas.daOrigem(ContasAPagar.Origem.RECEBIMENTO_COMPRA, Set.copyOf(gravadas.getValues(RECEPCAO_COMPRA.ID)));
        return gravadas.map(r -> {
            var suas = linhas.get(r.getId());
            var d = dividas.get(r.getId());
            return new Recepcao(r.getId(), r.getData(), r.getArmazem(), r.getGuia(), r.getObservacoes(), r.getResponsavel(), r.getResponsavelNome(), r.getRegistadaEm(), suas.stream().anyMatch(l -> l.getRejeitada().signum() > 0),
                suas.map(l -> new LinhaDaRecepcao(l.getOrdem(), l.getPedidoOrdem(), l.getRecebida().toPlainString(), l.getAceite().toPlainString(), l.getRejeitada().toPlainString(), l.getMotivoRejeicao(), l.getObservacoes())),
                d == null ? null : new Divida(d.conta(), d.numero(), d.valor().toPlainString(), d.emFalta().toPlainString(), d.vencimento()));
        });
    }
}
