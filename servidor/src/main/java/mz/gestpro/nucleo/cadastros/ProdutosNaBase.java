package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CATEGORIA_PRODUTO;
import static mz.gestprobd.Tables.PRODUTO;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.ProdutoRecord;
import org.jooq.DSLContext;
import org.jooq.Records;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ProdutosNaBase implements Produtos {
    /** Dinheiro e taxa em texto, como o contrato os pede. */
    record Produto(UUID id, boolean activo, String sku, String nome, String unidadeMedida, String precoVenda, String taxaIva) {}

    record Pagina(List<Produto> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final TaxasDeIva taxas;

    ProdutosNaBase(DSLContext bd, Clock clock, TaxasDeIva taxas) {
        this.bd = bd;
        this.clock = clock;
        this.taxas = taxas;
    }

    @Override
    public void exigir(Set<UUID> produtos) {
        if (bd.fetchCount(PRODUTO, PRODUTO.ID.in(produtos)) != produtos.size()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }

    @Override
    public Map<UUID, Produtos.Produto> obter(Set<UUID> produtos) {
        var encontrados = bd.select(PRODUTO.ID, PRODUTO.SKU, PRODUTO.NOME, PRODUTO.UNIDADE_MEDIDA, PRODUTO.PRECO_VENDA, PRODUTO.TAXA_IVA, PRODUTO.CONTROLA_STOCK, PRODUTO.ACTIVO,
                DSL.coalesce(CATEGORIA_PRODUTO.CONTA_VENDAS, "711"))
            .from(PRODUTO).leftJoin(CATEGORIA_PRODUTO).on(CATEGORIA_PRODUTO.ID.eq(PRODUTO.CATEGORIA)).where(PRODUTO.ID.in(produtos))
            .fetchMap(PRODUTO.ID, Records.mapping(Produtos.Produto::new));
        if (encontrados.size() != produtos.size()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        return encontrados;
    }

    Produto consultar(UUID id) {
        return produto(registo(id));
    }

    Produto criar(OperacoesDeProdutos.DadosDoProduto d) {
        var p = bd.newRecord(PRODUTO);
        p.setId(UUID.randomUUID());
        p.setCriadoEm(clock.instant());
        preencher(p, d);
        Campos.semRepetir(CodigoErro.SKU_EM_USO, p::insert);
        return consultar(p.getId());
    }

    Produto alterar(UUID id, OperacoesDeProdutos.DadosDoProduto d) {
        var p = registo(id);
        preencher(p, d);
        Campos.semRepetir(CodigoErro.SKU_EM_USO, p::update);
        return consultar(id);
    }

    void activar(UUID id, boolean activo) {
        if (bd.update(PRODUTO).set(PRODUTO.ACTIVO, activo).where(PRODUTO.ID.eq(id)).execute() == 0) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }

    Pagina listar(String pesquisa, int pagina) {
        var filtro = pesquisa == null ? DSL.noCondition() : DSL.or(PRODUTO.NOME.containsIgnoreCase(pesquisa), PRODUTO.SKU.containsIgnoreCase(pesquisa));
        var itens = bd.selectFrom(PRODUTO).where(filtro).orderBy(PRODUTO.NOME, PRODUTO.ID).limit(50).offset(pagina * 50L).fetch(ProdutosNaBase::produto);
        return new Pagina(itens, bd.fetchCount(PRODUTO, filtro));
    }

    private ProdutoRecord registo(UUID id) {
        return bd.selectFrom(PRODUTO).where(PRODUTO.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private void preencher(ProdutoRecord p, OperacoesDeProdutos.DadosDoProduto d) {
        p.setSku(d.sku());
        p.setNome(d.nome());
        p.setUnidadeMedida(d.unidadeMedida());
        p.setPrecoVenda(new BigDecimal(d.precoVenda()));
        var taxa = new BigDecimal(d.taxaIva());
        taxas.exigirVigentes(Set.of(taxa), clock.instant());
        p.setTaxaIva(taxa);
    }

    private static Produto produto(ProdutoRecord p) {
        return new Produto(p.getId(), p.getActivo(), p.getSku(), p.getNome(), p.getUnidadeMedida(), p.getPrecoVenda().setScale(2).toPlainString(),
            TaxasDeIvaNaBase.texto(p.getTaxaIva()));
    }
}
