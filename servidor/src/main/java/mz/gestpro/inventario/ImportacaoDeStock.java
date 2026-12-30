package mz.gestpro.inventario;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.inventario.OperacoesDeStock.EntradaDeStock;
import mz.gestpro.inventario.StockNaBase.Movimento;
import mz.gestpro.inventario.StockNaBase.Razao;
import mz.gestpro.inventario.StockNaBase.Tipo;
import mz.gestpro.nucleo.Importacoes;
import mz.gestpro.nucleo.Importacoes.Coluna;
import mz.gestpro.nucleo.Importacoes.Linha;
import mz.gestpro.nucleo.Importacoes.Pedido;
import mz.gestpro.nucleo.Importacoes.Resultado;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Produtos.Produto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cada linha vira a entrada de quem a regista à mão, com a razão {@code StockInicial}. Não há lançamento contabilístico. */
@Service
@Transactional
class ImportacaoDeStock {
    private static final String CUSTO = "custo unitario";
    private static final List<Coluna> COLUNAS = List.of(new Coluna("codigo", true), new Coluna("armazem", true), new Coluna("quantidade", true), new Coluna(CUSTO, false));
    private static final Map<String, String> COLUNA_DO_CAMPO = Map.of("produto", "codigo", "custoUnitario", CUSTO);

    private final Importacoes importacoes;
    private final Produtos produtos;
    private final ArmazensNaBase armazens;
    private final StockNaBase stock;

    ImportacaoDeStock(Importacoes importacoes, Produtos produtos, ArmazensNaBase armazens, StockNaBase stock) {
        this.importacoes = importacoes;
        this.produtos = produtos;
        this.armazens = armazens;
        this.stock = stock;
    }

    Resultado importar(Pedido pedido, UUID autor) {
        return importacoes.importar(Importacoes.Tipo.STOCK_INICIAL, pedido, autor, COLUNAS, linhas -> {
            var porCodigo = produtos.porSku(linhas.stream().map(l -> l.texto("codigo")).filter(Objects::nonNull).collect(Collectors.toSet()));
            var dosArmazens = new HashMap<String, ArmazensNaBase.Armazem>();
            armazens.listar().itens().forEach(a -> dosArmazens.put(a.codigo(), a));
            var entradas = linhas.stream().map(l -> entrada(l, porCodigo, dosArmazens)).toList();
            Importacoes.semRepetir(linhas, "codigo", "armazem");
            var jaTem = stock.comStockInicial(entradas.stream().map(EntradaDeStock::produto).filter(Objects::nonNull).collect(Collectors.toSet()));
            for (int i = 0; i < linhas.size(); i++)
                if (jaTem.contains(new StockNaBase.Lugar(entradas.get(i).produto(), entradas.get(i).armazem())))
                    linhas.get(i).recusar("codigo", "Este produto já tem stock inicial neste armazém. Para o corrigir, faça uma contagem.");
            return importacao -> stock.importar(importacao, autor, entradas.stream().map(ImportacaoDeStock::movimento).toList());
        });
    }

    private static EntradaDeStock entrada(Linha l, Map<String, Produto> porCodigo, Map<String, ArmazensNaBase.Armazem> dosArmazens) {
        var codigo = l.texto("codigo");
        var produto = codigo == null ? null : porCodigo.get(codigo);
        if (codigo != null && produto == null) l.recusar("codigo", "Não existe um produto com este código.");
        if (produto != null && !produto.controlaStock()) l.recusar("codigo", CodigoErro.PRODUTO_SEM_STOCK.mensagem());
        var nome = l.texto("armazem");
        var armazem = nome == null ? null : dosArmazens.get(nome);
        if (nome != null && armazem == null) l.recusar("armazem", "Não existe um armazém com este código.");
        if (armazem != null && !armazem.activo()) l.recusar("armazem", CodigoErro.ARMAZEM_INACTIVO.mensagem());
        var e = new EntradaDeStock(UUID.randomUUID(), produto == null ? null : produto.id(), armazem == null ? null : armazem.id(), l.decimal("quantidade"),
            Razao.StockInicial.name(), null, l.decimal(CUSTO));
        l.validar(e, COLUNA_DO_CAMPO);
        return e;
    }

    private static Movimento movimento(EntradaDeStock e) {
        return new Movimento(Tipo.ENTRADA, e.produto(), e.armazem(), new BigDecimal(e.quantidade()), Razao.StockInicial, null,
            e.custoUnitario() == null ? null : new BigDecimal(e.custoUnitario()));
    }
}
