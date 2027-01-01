package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.PRODUTO_COM_STOCK;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.inventario.StockNaBase.Movimento;
import mz.gestpro.inventario.StockNaBase.Razao;
import mz.gestpro.inventario.StockNaBase.Tipo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Um produto só passa a serviço sem saldo e fora das contagens abertas: de outro modo o saldo ficava escondido. */
class DeixarDeControlarStockTest extends CenarioDeInventario {
    @Autowired StockNaBase movimentos;
    @Autowired Contagens contagens;

    private R controlar(String produto, boolean controla) {
        return pedir("PUT", "/produtos/" + produto, admin, Map.of("sku", "N" + unico(), "nome", "Outro", "unidadeMedida", "un", "precoVenda", "1", "categoriaIva", "NORMAL", "controlaStock", controla));
    }

    /** Já teve stock e está a zero. */
    private String esgotado() {
        var produto = comStock("1");
        criado("/stock/saidas", saida(produto, "1"));
        return produto;
    }

    private UUID abrirContagem() {
        return contagens.abrir(id(armazem), null, false, null, AUTOR).resumo().id();
    }

    @Test
    void soSemSaldoEmNenhumArmazem() {
        var produto = comStock("1");
        assertThat(controlar(produto, true).estado()).as("mudar o resto pode-se").isEqualTo(200);
        var nome = pedir("GET", "/produtos/" + produto, admin, null).texto("sku");
        assertThat(controlar(produto, false).codigo()).isEqualTo(PRODUTO_COM_STOCK);
        assertThat(pedir("GET", "/produtos/" + produto, admin, null).texto("sku")).as("nada mudou").isEqualTo(nome);

        var outro = criarArmazem();
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, outro, "1")).estado()).isEqualTo(204);
        assertThat(pedir("DELETE", "/armazens/" + outro + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(controlar(produto, false).codigo()).as("noutro armazém, mesmo desactivado").isEqualTo(PRODUTO_COM_STOCK);
        armazem = outro;
        criado("/stock/saidas", saida(produto, "1"));
        assertThat(controlar(produto, false).estado()).isEqualTo(200);
        assertThat(controlar(produto, false).estado()).as("já não controlava").isEqualTo(200);
        assertThat(controlar(produto, true).estado()).isEqualTo(200);
    }

    @Test
    void soForaDasContagensAbertas() {
        var daAbertura = esgotado();
        var acrescentado = criarProduto();
        var contagem = abrirContagem();
        contagens.contar(contagem, UUID.randomUUID(), id(acrescentado), BigDecimal.ZERO, AUTOR);
        for (var p : List.of(daAbertura, acrescentado)) assertThat(controlar(p, false).codigo()).isEqualTo(PRODUTO_COM_STOCK);
        contagens.cancelar(contagem, "Engano", AUTOR);
        for (var p : List.of(daAbertura, acrescentado)) assertThat(controlar(p, false).estado()).isEqualTo(200);
    }

    @Test
    void esperaPorUmaEntradaAMeio() throws Exception {
        var produto = criarProduto();
        assertThat(aMeioDe(() -> movimentos.registar(UUID.randomUUID(), AUTOR, new Movimento(Tipo.ENTRADA, id(produto), id(armazem), BigDecimal.ONE, Razao.Manual, null)),
            () -> controlar(produto, false)).codigo()).isEqualTo(PRODUTO_COM_STOCK);
    }

    @Test
    void esperaPorUmaContagemQueSeAbre() throws Exception {
        var produto = esgotado();
        assertThat(aMeioDe(this::abrirContagem, () -> controlar(produto, false)).codigo()).isEqualTo(PRODUTO_COM_STOCK);
    }

    @Test
    void esperaPorQuemOAcrescentaAUmaContagem() throws Exception {
        var produto = criarProduto();
        var contagem = abrirContagem();
        assertThat(aMeioDe(() -> contagens.contar(contagem, UUID.randomUUID(), id(produto), BigDecimal.ONE, AUTOR), () -> controlar(produto, false)).codigo()).isEqualTo(PRODUTO_COM_STOCK);
    }

    @Test
    void esperaPorUmaReposicao() throws Exception {
        var produto = comStock("1");
        var venda = vender(produto, "1");
        assertThat(aMeioDe(() -> stock.reporDaVenda(venda, UUID.randomUUID(), linhas(produto, "1"), "Anulação", AUTOR), () -> controlar(produto, false)).codigo())
            .isEqualTo(PRODUTO_COM_STOCK);
    }

    /** A venda leva o último: quem esperou já o encontra a zero. */
    @Test
    void esperaPorUmaVenda() throws Exception {
        var produto = comStock("1");
        assertThat(aMeioDe(() -> stock.baixarDaVenda(UUID.randomUUID(), id(armazem), linhas(produto, "1"), AUTOR), () -> controlar(produto, false)).estado()).isEqualTo(200);
        assertThat(movimentos(produto)).startsWith("SAIDA 1.0000 Venda");
    }

    /** Nos dois sentidos, ganhe quem ganhar. O {@code @AfterEach} confirma que nenhum serviço ficou com saldo. */
    @Test
    void entradasEMudancasAoMesmoTempo() throws Exception {
        var produtos = IntStream.range(0, 30).mapToObj(i -> criarProduto()).toList();
        var r = aoMesmoTempo(60, i -> i % 2 == 0 ? controlar(produtos.get(i / 2), false).estado() : pedir("POST", "/stock/entradas", admin, entrada(produtos.get(i / 2), "1")).estado());
        for (int i = 0; i < 60; i += 2) assertThat(List.of(r.get(i), r.get(i + 1))).isIn(List.of(200, 409), List.of(200, 422), List.of(409, 201));
    }
}
