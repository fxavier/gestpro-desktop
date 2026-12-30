package mz.gestpro.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;

/** O que o Inventário promete a quem vende, chamado como o POS o vai chamar. */
class StockDaVendaTest extends CenarioDeInventario {
    @Autowired StockNaBase naBase;

    @Test
    void cinquentaVendasAoMesmoTempoNemPassamDeZeroNemPerdemUmaBaixa() throws Exception {
        var produto = comStock("40");
        var feitas = aoMesmoTempo(50, i -> {
            try {
                vender(produto, "1");
                return "feita";
            } catch (Recusa e) {
                return e.codigo().name() + e.detalhes().get("disponivel");
            }
        });
        assertThat(feitas).filteredOn("feita"::equals).hasSize(40);
        assertThat(feitas).filteredOn(f -> !f.equals("feita")).hasSize(10).containsOnly("STOCK_INSUFICIENTE0.0000");
        assertThat(saldo(produto)).isEqualTo("0.0000");
    }

    @Test
    void produtosPorOrdemContrariaNaoDaoImpasse() throws Exception {
        var a = comStock("100");
        var b = comStock("100");
        var c = comStock("100");
        aoMesmoTempo(50, i -> i % 2 == 0 ? vender(a, "1", b, "1", c, "1") : vender(c, "1", b, "1", a, "1"));
        for (var p : List.of(a, b, c)) assertThat(saldo(p)).isEqualTo("50.0000");
    }

    /** Tanto a linha que já existe como a que ainda não existe: sem ela não haveria nada para trancar. */
    @Test
    void trancarPrendeOsSaldosQueExistemEOsQueAindaNaoExistem() {
        var antigo = comStock("5");
        var novo = criarProduto();
        for (var produto : List.of(antigo, novo)) {
            emTransaccao(() -> {
                stock.trancar(id(armazem), Set.of(id(produto)));
                assertThatThrownBy(() -> noutraLigacao(() -> stock.trancar(id(armazem), Set.of(id(produto))))).as(produto).hasMessageContaining("lock timeout");
            });
            assertThatCode(() -> noutraLigacao(() -> stock.trancar(id(armazem), Set.of(id(produto))))).doesNotThrowAnyException();
        }
    }

    /** Quem espera pelo primeiro ainda não prendeu o seguinte, mesmo que o peça antes: é isso que impede o impasse. */
    @Test
    void trancarVaiSempreDoMenorParaOMaior() throws Exception {
        var ordenados = java.util.stream.Stream.of(comStock("5"), comStock("5")).sorted().map(CenarioDeInventario::id).toList();
        var menor = ordenados.getFirst();
        var maior = ordenados.getLast();
        aMeioDe(() -> stock.trancar(id(armazem), Set.of(menor)), () -> {
            emTransaccao(() -> naBase.trancarSaldos(Set.of(id(armazem)), new java.util.LinkedHashSet<>(List.of(maior, menor))));
            return null;
        }, () -> assertThatCode(() -> noutraLigacao(() -> stock.trancar(id(armazem), Set.of(maior)))).doesNotThrowAnyException());
    }

    private void noutraLigacao(Runnable accao) {
        try {
            aoMesmoTempo(1, i -> {
                emTransaccao(() -> {
                    bd.execute("SET LOCAL lock_timeout = '300ms'");
                    accao.run();
                });
                return null;
            });
        } catch (java.util.concurrent.ExecutionException e) {
            throw (RuntimeException) e.getCause();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void umaLinhaRecusadaDesfazTodas() {
        var a = comStock("10");
        var b = comStock("1");
        assertThatThrownBy(() -> vender(a, "3", b, "2")).isInstanceOfSatisfying(Recusa.class, r -> {
            assertThat(r.codigo()).isEqualTo(CodigoErro.STOCK_INSUFICIENTE);
            assertThat(r.detalhes()).containsEntry("produto", b).containsEntry("nome", "Arroz 5 kg").containsEntry("disponivel", "1.0000").containsEntry("pedido", "2.0000");
        });
        assertThat(saldo(a)).isEqualTo("10.0000");
        assertThat(movimentos(a)).hasSize(1);
    }

    @Test
    void umMovimentoPorLinhaPelaOrdemRecebidaEOsServicosNaoContam() {
        var a = comStock("10");
        var b = comStock("10");
        var servico = criarProduto("controlaStock", false);
        var venda = vender(a, "2", servico, "1", b, "0.3355", a, "1");
        assertThat(bd.fetch("SELECT produto::text || ' ' || quantidade FROM movimento_stock WHERE documento_id = ? AND documento_tipo = 'Venda' AND pedido = documento_id ORDER BY criado_em, id", venda).getValues(0))
            .isEqualTo(List.of(a + " 2.0000", b + " 0.3355", a + " 1.0000"));
        assertThat(saldo(b)).isEqualTo("9.6645");
        assertThat(movimentos(servico)).isEmpty();
        assertThat(stock.disponivel(id(armazem), Set.of(id(a), id(servico), id(criarProduto()))).values().stream().map(BigDecimal::intValueExact)).containsExactlyInAnyOrder(7, 0);
        emTransaccao(() -> stock.trancar(id(armazem), Set.of(id(servico))));
        assertThat(vender(servico, "1")).isNotNull();
    }

    @Test
    void umaQuintaCasaNuncaSeArredonda() {
        var produto = comStock("10");
        assertThatThrownBy(() -> vender(produto, "1.00001")).isInstanceOf(ArithmeticException.class);
        assertThat(saldo(produto)).isEqualTo("10.0000");
    }

    @Test
    void naoSeVendeDeUmArmazemDesactivado() {
        var produto = comStock("10");
        assertThat(pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThatThrownBy(() -> vender(produto, "1")).hasMessage("ARMAZEM_INACTIVO");
        assertThat(saldo(produto)).isEqualTo("10.0000");
    }

    /** Volta ao armazém de onde saiu, mesmo desactivado, e o que voltou fica ligado à venda. */
    @Test
    void reporVoltaAoArmazemDaVendaENuncaMaisDoQueSaiu() {
        var produto = comStock("10");
        var venda = vender(produto, "2", produto, "3");
        assertThat(pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null).estado()).isEqualTo(204);
        repor(venda, produto, "4");
        assertThat(saldo(produto)).isEqualTo("9.0000");
        assertThatThrownBy(() -> repor(venda, produto, "1.0001")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repor(venda, produto, "0.5", produto, "0.6")).as("somando as linhas do mesmo pedido").isInstanceOf(IllegalArgumentException.class);
        repor(venda, produto, "1");
        assertThat(saldo(produto)).isEqualTo("10.0000");
        assertThat(movimentos(produto)).startsWith("ENTRADA 1.0000 DevolucaoVenda", "ENTRADA 4.0000 DevolucaoVenda");
    }

    @Test
    void duasReposicoesAoMesmoTempoNaoPassamDoVendido() throws Exception {
        var produto = comStock("10");
        var venda = vender(produto, "5");
        var feitas = aoMesmoTempo(8, i -> {
            try {
                repor(venda, produto, "5");
                return true;
            } catch (IllegalArgumentException e) {
                return false;
            }
        });
        assertThat(feitas).containsOnlyOnce(true);
        assertThat(saldo(produto)).isEqualTo("10.0000");
    }

    /** Só volta o que a venda baixou e ainda controla stock: num serviço, o saldo ficava escondido. */
    @Test
    void mudarOProdutoDepoisDaVendaNaoEstragaAReposicao() {
        var produto = comStock("10");
        var servico = criarProduto("controlaStock", false);
        var venda = vender(produto, "10", servico, "1");
        for (var p : List.of(produto, servico))
            assertThat(pedir("PUT", "/produtos/" + p, admin, com(java.util.Map.of("sku", "N" + unico(), "nome", "Outro", "unidadeMedida", "un", "precoVenda", "1", "categoriaIva", "NORMAL"),
                "controlaStock", p.equals(servico))).estado()).isEqualTo(200);
        repor(venda, produto, "10", servico, "1");
        assertThat(movimentos(produto)).startsWith("SAIDA 10.0000 Venda");
        assertThat(movimentos(servico)).isEmpty();
    }

    @Test
    void soSeGravaNaTransaccaoDeQuemChama() {
        var produto = comStock("1");
        var linhas = linhas(produto, "1");
        for (var accao : List.<Runnable>of(() -> stock.trancar(id(armazem), Set.of(id(produto))), () -> stock.trancarDaVenda(UUID.randomUUID(), Set.of()),
                () -> stock.baixarDaVenda(UUID.randomUUID(), id(armazem), linhas, AUTOR), () -> stock.reporDaVenda(UUID.randomUUID(), UUID.randomUUID(), linhas, "x", AUTOR)))
            assertThatThrownBy(accao::run).isInstanceOf(IllegalTransactionStateException.class);
    }

    private void repor(UUID venda, Object... produtoEQuantidade) {
        emTransaccao(() -> stock.reporDaVenda(venda, UUID.randomUUID(), linhas(produtoEQuantidade), "Anulação", AUTOR));
    }
}
