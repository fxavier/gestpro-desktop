package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CATEGORIA_PRODUTO;
import static mz.gestprobd.Tables.PRODUTO;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.StockDeProdutos;
import mz.gestprobd.Keys;
import mz.gestprobd.tables.records.ProdutoRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.OrderField;
import org.jooq.Records;
import org.jooq.impl.DSL;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ProdutosNaBase implements Produtos {
    private static final String CONTA_POR_OMISSAO = "711";

    /** O produto da API. Dinheiro, taxa e quantidade em texto, como o contrato os pede. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Ficha(UUID id, boolean activo, String sku, String nome, String unidadeMedida, String precoVenda, String categoriaIva, String taxaIva, UUID categoria,
        String codigoBarras, String stockMinimo, boolean controlaStock) {}

    record Pagina(List<Ficha> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final TaxasDeIvaNaBase taxas;
    private final CategoriasNaBase categorias;
    private final StockDeProdutos stock;
    private final Historico historico;

    ProdutosNaBase(DSLContext bd, Clock clock, TaxasDeIvaNaBase taxas, CategoriasNaBase categorias, StockDeProdutos stock, Historico historico) {
        this.bd = bd;
        this.clock = clock;
        this.taxas = taxas;
        this.categorias = categorias;
        this.stock = stock;
        this.historico = historico;
    }

    @Override
    public void exigir(Set<UUID> produtos) {
        if (bd.fetchCount(PRODUTO, PRODUTO.ID.in(produtos)) != produtos.size()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }

    @Override
    public Map<UUID, Produto> obter(Set<UUID> produtos) {
        return obter(produtos, hoje());
    }

    @Override
    public Map<UUID, Produto> obter(Set<UUID> produtos, Instant data) {
        taxas.prender();
        return obter(produtos, Maputo.dia(data));
    }

    private Map<UUID, Produto> obter(Set<UUID> produtos, LocalDate dia) {
        var obtidos = publicados(PRODUTO.ID.eq(DSL.any(produtos.toArray(UUID[]::new))), produtos.size(), dia, PRODUTO.ID)
            .stream().collect(Collectors.toMap(Produto::id, Function.identity()));
        if (obtidos.size() != produtos.size()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        return obtidos;
    }

    @Override
    public Map<String, Produto> porSku(Set<String> skus) {
        return publicados(PRODUTO.SKU.eq(DSL.any(skus.toArray(String[]::new))), skus.size(), hoje(), PRODUTO.ID).stream().collect(Collectors.toMap(Produto::sku, Function.identity()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Produto> trancar(Set<UUID> produtos) {
        bd.select(PRODUTO.ID).from(PRODUTO).where(PRODUTO.ID.eq(DSL.any(produtos.toArray(UUID[]::new)))).orderBy(PRODUTO.ID).forShare().fetch();
        return obter(produtos);
    }

    @Override
    public List<Produto> pesquisar(String texto, int limite) {
        var certo = DSL.field(PRODUTO.CODIGO_BARRAS.eq(texto).or(PRODUTO.SKU.equalIgnoreCase(texto)));
        return publicados(PRODUTO.ACTIVO.isTrue().and(filtro(texto)), limite, hoje(), DSL.coalesce(certo, DSL.inline(false)).desc(), PRODUTO.NOME, PRODUTO.ID);
    }

    @Override
    public List<UUID> queControlamStock(String pesquisa, UUID categoria) {
        if (categoria != null) categorias.exigir(categoria);
        return bd.select(PRODUTO.ID).from(PRODUTO).where(PRODUTO.CONTROLA_STOCK.isTrue(), filtro(pesquisa), categoria == null ? DSL.noCondition() : PRODUTO.CATEGORIA.eq(categoria))
            .orderBy(PRODUTO.NOME, PRODUTO.ID).fetch(PRODUTO.ID);
    }

    @Override
    public Map<UUID, BigDecimal> stockMinimos() {
        return bd.select(PRODUTO.ID, PRODUTO.STOCK_MINIMO).from(PRODUTO).where(PRODUTO.ACTIVO.isTrue(), PRODUTO.CONTROLA_STOCK.isTrue(), PRODUTO.STOCK_MINIMO.gt(BigDecimal.ZERO))
            .orderBy(PRODUTO.NOME, PRODUTO.ID).fetchMap(PRODUTO.ID, PRODUTO.STOCK_MINIMO);
    }

    Ficha consultar(UUID id) {
        return fichas(PRODUTO.ID.eq(id), 0).stream().findFirst().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    Ficha criar(OperacoesDeProdutos.DadosDoProduto d, UUID autor) {
        if (d.categoria() != null) categorias.exigir(d.categoria());
        return consultar(criar(List.of(d), autor).getFirst());
    }

    /** Ou todos ou nenhum. As categorias já existem. */
    List<UUID> criar(List<OperacoesDeProdutos.DadosDoProduto> dados, UUID autor) {
        var agora = clock.instant();
        var novos = dados.stream().map(d -> {
            var p = bd.newRecord(PRODUTO);
            p.setId(UUID.randomUUID());
            p.setCriadoEm(agora);
            preencher(p, d);
            return p;
        }).toList();
        semRepetir(() -> bd.batchInsert(novos).execute());
        historico.criar(novos, autor);
        return novos.stream().map(ProdutoRecord::getId).toList();
    }

    Ficha alterar(UUID id, OperacoesDeProdutos.DadosDoProduto d, UUID autor) {
        // Espera por quem o tem em trancar(), e quem vier a seguir espera por aqui e já o lê mudado.
        var p = trancar(id);
        var controlava = p.getControlaStock();
        if (d.categoria() != null) categorias.exigir(d.categoria());
        preencher(p, d);
        if (controlava && !p.getControlaStock() && stock.emUso(id)) throw new Recusa(CodigoErro.PRODUTO_COM_STOCK);
        historico.alterar(p, autor);
        semRepetir(p::update);
        return consultar(id);
    }

    void activar(UUID id, boolean activo, UUID autor) {
        var p = trancar(id);
        p.setActivo(activo);
        historico.activar(p, activo, autor);
        p.update();
    }

    Pagina listar(String pesquisa, int pagina) {
        var filtro = filtro(pesquisa);
        return new Pagina(fichas(filtro, pagina), bd.fetchCount(PRODUTO, filtro));
    }

    private List<Ficha> fichas(Condition filtro, int pagina) {
        return bd.select(PRODUTO, TaxasDeIvaNaBase.doProduto(hoje())).from(PRODUTO).where(filtro).orderBy(PRODUTO.NOME, PRODUTO.ID).limit(50).offset(pagina * 50L)
            .fetch(Records.mapping(ProdutosNaBase::ficha));
    }

    private LocalDate hoje() {
        return Maputo.dia(clock.instant());
    }

    /** O código de barras só serve inteiro: é o que o leitor manda. */
    private static Condition filtro(String pesquisa) {
        return pesquisa == null ? DSL.noCondition()
            : DSL.or(PRODUTO.NOME.containsIgnoreCase(pesquisa), PRODUTO.SKU.containsIgnoreCase(pesquisa), PRODUTO.CODIGO_BARRAS.eq(pesquisa));
    }

    private List<Produto> publicados(Condition filtro, int limite, LocalDate dia, OrderField<?>... ordem) {
        return bd.select(PRODUTO.ID, PRODUTO.SKU, PRODUTO.CODIGO_BARRAS, PRODUTO.NOME, PRODUTO.UNIDADE_MEDIDA, PRODUTO.PRECO_VENDA, TaxasDeIvaNaBase.doProduto(dia), PRODUTO.CONTROLA_STOCK,
                PRODUTO.ACTIVO, DSL.coalesce(CATEGORIA_PRODUTO.CONTA_VENDAS, CONTA_POR_OMISSAO))
            .from(PRODUTO).leftJoin(CATEGORIA_PRODUTO).on(CATEGORIA_PRODUTO.ID.eq(PRODUTO.CATEGORIA)).where(filtro).orderBy(ordem).limit(limite)
            .fetch(Records.mapping(Produto::new));
    }

    /** A base diz qual das duas restrições falhou; depois disso já não se lhe pode perguntar mais nada. */
    private static void semRepetir(Runnable gravar) {
        try {
            gravar.run();
        } catch (DuplicateKeyException e) {
            throw new Recusa(e.getMessage().contains(Keys.PRODUTO_CODIGO_BARRAS_KEY.getName()) ? CodigoErro.CODIGO_BARRAS_EM_USO : CodigoErro.SKU_EM_USO);
        }
    }

    private ProdutoRecord trancar(UUID id) {
        return bd.selectFrom(PRODUTO).where(PRODUTO.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private void preencher(ProdutoRecord p, OperacoesDeProdutos.DadosDoProduto d) {
        p.setSku(d.sku());
        p.setNome(d.nome());
        p.setUnidadeMedida(d.unidadeMedida());
        p.setPrecoVenda(new BigDecimal(d.precoVenda()));
        p.setCategoriaIva(d.categoriaIva());
        p.setCategoria(d.categoria());
        p.setCodigoBarras(d.codigoBarras());
        p.setStockMinimo(d.stockMinimo() == null ? BigDecimal.ZERO : new BigDecimal(d.stockMinimo()));
        p.setControlaStock(!Boolean.FALSE.equals(d.controlaStock()));
    }

    private static Ficha ficha(ProdutoRecord p, BigDecimal taxa) {
        return new Ficha(p.getId(), p.getActivo(), p.getSku(), p.getNome(), p.getUnidadeMedida(), p.getPrecoVenda().setScale(2).toPlainString(),
            p.getCategoriaIva(), taxa == null ? null : TaxasDeIvaNaBase.texto(taxa), p.getCategoria(), p.getCodigoBarras(), p.getStockMinimo().setScale(4).toPlainString(), p.getControlaStock());
    }
}
