package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Entradas, saídas, transferências e consultas pela API. */
class StockTest extends CenarioDeInventario {
    @Test
    void entraSaiETransfereComQuatroCasasEUmMovimentoPorCadaPerna() {
        var produto = criarProduto();
        var outro = criarArmazem();
        var r = criado("/stock/entradas", entrada(produto, "10.1255", "razao", "StockInicial", "motivo", " Abertura ", "custoUnitario", "99.123456"));
        assertThat(r.corpo().propertyNames()).containsExactlyInAnyOrder("produto", "sku", "nome", "unidadeMedida", "armazem", "saldo");
        assertThat(r.texto("saldo")).isEqualTo("10.1255");
        assertThat(criado("/stock/saidas", saida(produto, "0.0001")).texto("saldo")).isEqualTo("10.1254");
        var pedido = transferencia(produto, outro, "4.1254");
        assertThat(pedir("POST", "/stock/transferencias", admin, pedido).estado()).isEqualTo(204);
        assertThat(saldo(produto)).isEqualTo("6.0000");
        assertThat(saldo(produto, outro)).isEqualTo("4.1254");

        assertThat(movimentos(produto)).containsExactly("TRANSFERENCIA_ENTRADA 4.1254 Manual", "TRANSFERENCIA_SAIDA 4.1254 Manual", "SAIDA 0.0001 Perda", "ENTRADA 10.1255 StockInicial");
        var itens = pedir("GET", "/stock/movimentos?produto=" + produto, admin, null).corpo().get("itens");
        assertThat(itens.get(0).get("pedido").asString()).isEqualTo(itens.get(1).get("pedido").asString()).isEqualTo(pedido.get("id").toString());
        assertThat(itens.get(3).get("motivo").asString()).isEqualTo("Abertura");
        assertThat(itens.get(3).has("documento")).isFalse();
        assertThat(bd.fetchOne("SELECT custo_unitario::text FROM movimento_stock WHERE documento_tipo = 'StockInicial' AND produto = ?", id(produto)).get(0)).isEqualTo("99.123456");
        assertThat(pedir("GET", "/stock/movimentos?produto=" + produto + "&armazem=" + outro, admin, null).corpo().get("total").asInt()).isEqualTo(1);
    }

    @Test
    void semStockRecusaDizQuantoHaENadaMuda() {
        var produto = comStock("10.5");
        var r = pedir("POST", "/stock/saidas", admin, saida(produto, "10.5001"));
        assertThat(r.codigo()).isEqualTo(STOCK_INSUFICIENTE);
        assertThat(r.corpo().get("detalhes").toString()).contains("\"produto\":\"" + produto + "\"", "\"nome\":\"Arroz 5 kg\"", "\"disponivel\":\"10.5000\"", "\"pedido\":\"10.5001\"");
        var outro = criarArmazem();
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, outro, "11")).codigo()).isEqualTo(STOCK_INSUFICIENTE);
        assertThat(pedir("POST", "/stock/saidas", admin, saida(criarProduto(), "1")).corpo().get("detalhes").get("disponivel").asString()).isEqualTo("0.0000");
        assertThat(saldo(produto)).isEqualTo("10.5000");
        assertThat(movimentos(produto)).hasSize(1);
        assertThat(pedir("GET", "/stock/saldos?armazem=" + outro, admin, null).corpo().get("total").asInt()).as("uma recusa não deixa saldos a zero").isZero();
    }

    @Test
    void repetirOMesmoPedidoNaoOFazDuasVezesEComOutrosDadosERecusado() {
        var produto = criarProduto();
        var outro = criarArmazem();
        var entrada = entrada(produto, "10", "razao", "StockInicial", "motivo", "Abertura", "custoUnitario", "5");
        var saida = saida(produto, "2");
        var transferencia = transferencia(produto, outro, "3");
        for (int i = 0; i < 2; i++) {
            assertThat(criado("/stock/entradas", com(entrada, "quantidade", i == 0 ? "10" : "10.000")).texto("saldo")).isEqualTo(i == 0 ? "10.0000" : "5.0000");
            criado("/stock/saidas", saida);
            assertThat(pedir("POST", "/stock/transferencias", admin, transferencia).estado()).isEqualTo(204);
        }
        assertThat(movimentos(produto)).hasSize(4);

        var outroProduto = criarProduto();
        for (var m : List.<Object[]>of(new Object[] {"quantidade", "11"}, new Object[] {"produto", outroProduto}, new Object[] {"armazem", outro},
                new Object[] {"motivo", "Outro"}, new Object[] {"custoUnitario", "6"}, new Object[] {"razao", "Manual", "custoUnitario", null}))
            assertThat(pedir("POST", "/stock/entradas", admin, com(entrada, m)).codigo()).as("%s", m).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(pedir("POST", "/stock/saidas", admin, com(saida, "razao", "Manual")).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(pedir("POST", "/stock/saidas", admin, com(saida, "id", entrada.get("id"))).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(pedir("POST", "/stock/transferencias", admin, com(transferencia, "origem", outro, "destino", armazem)).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(movimentos(produto)).hasSize(4);
        assertThat(movimentos(outroProduto)).isEmpty();
    }

    @Test
    void repeticoesAoMesmoTempoDaoUmSoMovimento() throws Exception {
        var produto = criarProduto();
        var entrada = entrada(produto, "7");
        assertThat(aoMesmoTempo(8, i -> pedir("POST", "/stock/entradas", admin, entrada))).extracting(R::estado).containsOnly(201);
        assertThat(saldo(produto)).isEqualTo("7.0000");
        assertThat(movimentos(produto)).hasSize(1);
    }

    @Test
    void transferenciasCruzadasNaoSeTrancamUmaAOutra() throws Exception {
        var produto = comStock("100");
        var outro = criarArmazem();
        criado("/stock/entradas", entrada(produto, "100", "armazem", outro));
        var estados = aoMesmoTempo(24, i -> pedir("POST", "/stock/transferencias", admin,
            i % 2 == 0 ? transferencia(produto, outro, "1") : transferencia(produto, armazem, "1", "origem", outro)).estado());
        assertThat(estados).containsOnly(204);
        assertThat(saldo(produto)).isEqualTo("100.0000");
    }

    /** O que lá ficou tem de poder sair, mesmo que a Licença já não deixe reactivar o armazém. */
    @Test
    void numArmazemDesactivadoNadaEntraMasOQueLaFicouSai() {
        var produto = comStock("10");
        var outro = criarArmazem();
        var entrada = entrada(produto, "1");
        criado("/stock/entradas", entrada);
        assertThat(pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(produto, "1")).codigo()).isEqualTo(ARMAZEM_INACTIVO);
        assertThat(pedir("POST", "/stock/entradas", admin, entrada).estado()).as("já estava feita").isEqualTo(201);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, armazem, "1", "origem", outro)).codigo()).isEqualTo(ARMAZEM_INACTIVO);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, outro, "4")).estado()).isEqualTo(204);
        assertThat(criado("/stock/saidas", saida(produto, "7")).texto("saldo")).isEqualTo("0.0000");
        assertThat(pedir("PUT", "/armazens/" + armazem + "/activacao", admin, null).estado()).isEqualTo(204);
        criado("/stock/entradas", entrada(produto, "1"));
    }

    @Test
    void soSeMoveOQueExisteEControlaStock() {
        var servico = criarProduto("controlaStock", false);
        var outro = criarArmazem();
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(servico, "1")).codigo()).isEqualTo(PRODUTO_SEM_STOCK);
        assertThat(pedir("POST", "/stock/saidas", admin, saida(servico, "1")).codigo()).isEqualTo(PRODUTO_SEM_STOCK);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(servico, outro, "1")).codigo()).isEqualTo(PRODUTO_SEM_STOCK);
        var produto = comStock("1");
        var nenhum = UUID.randomUUID().toString();
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(nenhum, "1")).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(produto, "1", "armazem", nenhum)).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/stock/saidas", admin, saida(produto, "1", "armazem", nenhum)).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, nenhum, "1")).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, outro, "1", "origem", nenhum)).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void osPedidosInvalidosSaoRecusados() {
        var produto = comStock("5");
        for (var quantidade : new String[] {null, "0", "0.0000", "-1", "1.00001", "1,5", "1e3", "10000000000"}) {
            recusaOCampo("POST", "/stock/entradas", entrada(produto, "1", "quantidade", quantidade), "quantidade");
            recusaOCampo("POST", "/stock/saidas", saida(produto, "1", "quantidade", quantidade), "quantidade");
            recusaOCampo("POST", "/stock/transferencias", transferencia(produto, criarArmazemUmaVez(), "1", "quantidade", quantidade), "quantidade");
        }
        for (var razao : new String[] {null, "Venda", "Perda", "AjusteInventario"}) recusaOCampo("POST", "/stock/entradas", entrada(produto, "1", "razao", razao), "razao");
        for (var razao : new String[] {null, "Venda", "StockInicial"}) recusaOCampo("POST", "/stock/saidas", saida(produto, "1", "razao", razao), "razao");
        for (var motivo : new String[] {null, " ", "x".repeat(501), "a\u0000"}) {
            recusaOCampo("POST", "/stock/saidas", saida(produto, "1", "motivo", motivo), "motivo");
            recusaOCampo("POST", "/stock/transferencias", transferencia(produto, armazem, "1", "motivo", motivo), "motivo");
        }
        recusaOCampo("POST", "/stock/entradas", entrada(produto, "1", "id", null), "id");
        recusaOCampo("POST", "/stock/entradas", entrada(produto, "1", "razao", "StockInicial", "custoUnitario", "1.1234567"), "custoUnitario");
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(produto, "1", "custoUnitario", "1")).codigo()).as("custo numa entrada manual").isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("POST", "/stock/transferencias", admin, transferencia(produto, armazem, "1")).codigo()).as("para o mesmo armazém").isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("GET", "/stock/saldos?armazem=x", admin, null).codigo()).isEqualTo(PEDIDO_INVALIDO);
        recusaOCampo("GET", "/stock/movimentos?pagina=100001", null, "pagina");
        assertThat(movimentos(produto)).hasSize(1);
    }

    private String destino;

    private String criarArmazemUmaVez() {
        return destino == null ? destino = criarArmazem() : destino;
    }

    @Test
    void osSaldosVemPorNomeEPesquisamSeComoOsProdutos() {
        var marca = "M" + unico();
        var barras = "570" + unico();
        var b = criarProduto("nome", "B " + marca, "codigoBarras", barras);
        var a = criarProduto("nome", "A " + marca);
        var semMovimento = criarProduto("nome", "C " + marca);
        for (var p : List.of(b, a)) criado("/stock/entradas", entrada(p, "1.5"));
        var outro = criarArmazem();
        criado("/stock/entradas", entrada(a, "2", "armazem", outro));

        var r = pedir("GET", "/stock/saldos?armazem=" + armazem + "&pesquisa=" + marca, admin, null).corpo();
        assertThat(r.get("total").asInt()).isEqualTo(2);
        assertThat(r.get("itens").valueStream().map((JsonNode s) -> s.get("produto").asString())).containsExactly(a, b).doesNotContain(semMovimento);
        assertThat(r.get("itens").get(0).toString()).contains("\"saldo\":\"1.5000\"", "\"nome\":\"A " + marca + "\"", "\"armazem\":\"" + armazem + "\"");
        assertThat(pedir("GET", "/stock/saldos?pesquisa=" + marca, admin, null).corpo().get("total").asInt()).isEqualTo(3);
        assertThat(pedir("GET", "/stock/saldos?pesquisa=" + barras, admin, null).corpo().get("total").asInt()).isEqualTo(1);
        assertThat(pedir("GET", "/stock/saldos?pagina=1&pesquisa=" + marca, admin, null).corpo().toString()).isEqualTo("{\"itens\":[],\"total\":3}");
    }

    @Test
    void oAlertaSomaTodosOsArmazensEIgualNaoAlerta() {
        var produto = criarProduto("stockMinimo", "10");
        var servico = criarProduto("stockMinimo", "10", "controlaStock", false);
        assertThat(alertas()).containsEntry(produto, "0.0000 10.0000").doesNotContainKey(servico);
        criado("/stock/entradas", entrada(produto, "4"));
        criado("/stock/entradas", entrada(produto, "5.9999", "armazem", criarArmazem()));
        assertThat(alertas()).containsEntry(produto, "9.9999 10.0000");
        criado("/stock/entradas", entrada(produto, "0.0001"));
        assertThat(alertas()).doesNotContainKey(produto);
        criado("/stock/saidas", saida(produto, "1"));
        assertThat(alertas()).containsKey(produto);
        assertThat(pedir("DELETE", "/produtos/" + produto + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(alertas()).as("inactivo").doesNotContainKey(produto);
    }

    private Map<String, String> alertas() {
        var todos = new java.util.HashMap<String, String>();
        pedir("GET", "/stock/alertas", admin, null).corpo().get("itens")
            .forEach(a -> todos.put(a.get("produto").asString(), a.get("saldo").asString() + " " + a.get("minimo").asString()));
        return todos;
    }

    @Test
    void aBaseNaoDeixaAlterarNemApagarUmMovimentoNemUmSaldoNegativo() {
        var produto = comStock("1");
        for (var sql : List.of("UPDATE movimento_stock SET quantidade = 2", "DELETE FROM movimento_stock", "TRUNCATE movimento_stock CASCADE"))
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).hasMessageContaining("movimento_stock");
        assertThatThrownBy(() -> bd.execute("UPDATE saldo_stock SET saldo = -1 WHERE produto = ?", id(produto))).hasMessageContaining("saldo_stock_saldo_check");
        assertThat(saldo(produto)).isEqualTo("1.0000");
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var produto = comStock("5");
        var leitura = entrarComo("LEITURA");
        for (var caminho : List.of("/armazens", "/stock/saldos", "/stock/alertas", "/stock/movimentos", "/contagens"))
            assertThat(pedir("GET", caminho, leitura, null).estado()).as(caminho).isEqualTo(200);
        assertThat(pedir("POST", "/stock/entradas", leitura, entrada(produto, "1")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("POST", "/stock/saidas", leitura, saida(produto, "1")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("POST", "/stock/transferencias", leitura, transferencia(produto, armazem, "1")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("POST", "/stock/entradas", entrarComo("OPERADOR"), entrada(produto, "1")).estado()).isEqualTo(201);
        assertThat(movimentos(produto)).hasSize(2);
    }
}
