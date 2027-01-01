package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Produtos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ProdutosTest extends CenarioDaApi {
    @Autowired Produtos produtos;

    static Map<String, Object> produto() {
        return Map.of("sku", "P" + unico(), "nome", "Arroz 5 kg", "unidadeMedida", "un", "precoVenda", "450", "categoriaIva", "NORMAL");
    }

    private R criar(Map<String, Object> dados) {
        var r = pedir("POST", "/produtos", admin, dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    @Test
    void criaComDinheiroETaxaEmTextoEOTextoAparado() {
        var criado = criar(com(produto(), "sku", " ARZ-1 ", "nome", " Arroz ", "precoVenda", "450.5", "categoriaIva", " NORMAL "));
        assertThat(criado.corpo().propertyNames()).containsExactlyInAnyOrder("id", "activo", "sku", "nome", "unidadeMedida", "precoVenda", "categoriaIva", "taxaIva",
            "stockMinimo", "controlaStock");
        assertThat(criado.texto("stockMinimo")).isEqualTo("0.0000");
        assertThat(criado.corpo().get("controlaStock").asBoolean()).isTrue();
        assertThat(criado.texto("sku")).isEqualTo("ARZ-1");
        assertThat(criado.texto("nome")).isEqualTo("Arroz");
        assertThat(criado.corpo().get("precoVenda").isString()).isTrue();
        assertThat(criado.texto("precoVenda")).isEqualTo("450.50");
        assertThat(criado.corpo().get("taxaIva").isString()).isTrue();
        assertThat(criado.texto("taxaIva")).isEqualTo("0.16");
        assertThat(criado.texto("categoriaIva")).isEqualTo("NORMAL");
        assertThat(criar(com(produto(), "categoriaIva", "REDUZIDA")).texto("taxaIva")).isEqualTo("0.05");
        assertThat(pedir("GET", "/produtos/" + criado.texto("id"), admin, null).corpo()).isEqualTo(criado.corpo());
        var isento = criar(com(produto(), "precoVenda", "999999999999.99", "categoriaIva", "ISENTA"));
        assertThat(isento.texto("precoVenda")).isEqualTo("999999999999.99");
        assertThat(isento.texto("taxaIva")).isEqualTo("0");
    }

    @Test
    void alterarSubstituiEActivarEDesactivarNaoImpedemFaturar() {
        var id = criar(produto()).texto("id");
        var alterado = pedir("PUT", "/produtos/" + id, admin, com(produto(), "sku", "NOVO-" + unico(), "precoVenda", "1.01", "categoriaIva", "ISENTA"));
        assertThat(alterado.estado()).isEqualTo(200);
        assertThat(alterado.texto("precoVenda")).isEqualTo("1.01");
        assertThat(alterado.texto("taxaIva")).isEqualTo("0");

        assertThat(pedir("DELETE", "/produtos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/produtos/" + id, admin, null).corpo().get("activo").asBoolean()).isFalse();
        produtos.exigir(Set.of(UUID.fromString(id)));
        assertThat(pedir("PUT", "/produtos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/produtos/" + id, admin, null).corpo().get("activo").asBoolean()).isTrue();
    }

    @Test
    void oQueNaoExisteNaoSeEncontra() {
        var caminho = "/produtos/" + UUID.randomUUID();
        assertThat(pedir("GET", caminho, admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho, admin, produto()).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("DELETE", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        var existente = UUID.fromString(criar(produto()).texto("id"));
        produtos.exigir(Set.of());
        produtos.exigir(Set.of(existente));
        assertThatThrownBy(() -> produtos.exigir(Set.of(existente, UUID.randomUUID()))).hasMessage("NAO_ENCONTRADO");
    }

    @Test
    void cadaCampoInvalidoTemASuaMensagem() {
        var casos = List.of(
            new Object[] {"sku", null}, new Object[] {"sku", " "}, new Object[] {"sku", "x".repeat(51)}, new Object[] {"sku", "a\u0000"},
            new Object[] {"nome", null}, new Object[] {"nome", "x".repeat(201)}, new Object[] {"nome", "a\u0000"},
            new Object[] {"unidadeMedida", null}, new Object[] {"unidadeMedida", "x".repeat(21)}, new Object[] {"unidadeMedida", "\u0000"},
            new Object[] {"precoVenda", null}, new Object[] {"precoVenda", "-1"}, new Object[] {"precoVenda", "1.005"}, new Object[] {"precoVenda", "1,5"},
            new Object[] {"precoVenda", "1e3"}, new Object[] {"precoVenda", "1000000000000"},
            new Object[] {"categoriaIva", null}, new Object[] {"categoriaIva", "0.16"}, new Object[] {"categoriaIva", "normal"},
            new Object[] {"codigoBarras", "x".repeat(51)}, new Object[] {"codigoBarras", "a\u0000"},
            new Object[] {"stockMinimo", "-1"}, new Object[] {"stockMinimo", "1.00001"}, new Object[] {"stockMinimo", "10000000000"});
        for (var caso : casos) recusaOCampo("POST", "/produtos", com(produto(), (String) caso[0], caso[1]), (String) caso[0]);
        var criado = criar(com(produto(), "sku", "x".repeat(50), "nome", "x".repeat(200), "unidadeMedida", "x".repeat(20)));
        recusaOCampo("PUT", "/produtos/" + criado.texto("id"), com(produto(), "precoVenda", "dez"), "precoVenda");
        recusaOCampo("GET", "/produtos?pagina=-1", null, "pagina");
    }

    @Test
    void osDadosDeStockGravamSeAlteramSeEVoltamAoQueSaoPorOmissao() {
        var categoria = pedir("POST", "/categorias", admin, Map.of("nome", "C" + unico())).texto("id");
        var barras = "560" + unico();
        var dados = com(produto(), "categoria", categoria, "codigoBarras", " " + barras + " ", "stockMinimo", "2.1255", "controlaStock", false);
        var id = criar(dados).texto("id");
        var lido = pedir("GET", "/produtos/" + id, admin, null);
        assertThat(lido.texto("categoria")).isEqualTo(categoria);
        assertThat(lido.texto("codigoBarras")).isEqualTo(barras);
        assertThat(lido.texto("stockMinimo")).isEqualTo("2.1255");
        assertThat(lido.corpo().get("controlaStock").asBoolean()).isFalse();
        assertThat(pedir("GET", "/produtos?pesquisa=" + barras, admin, null).corpo().get("itens").valueStream()).containsExactly(lido.corpo());
        assertThat(skus(barras.substring(0, 11))).as("o código de barras só serve inteiro").isEmpty();

        var alterado = pedir("PUT", "/produtos/" + id, admin, produto()).corpo();
        assertThat(alterado.has("categoria") || alterado.has("codigoBarras")).isFalse();
        assertThat(alterado.get("stockMinimo").asString()).isEqualTo("0.0000");
        assertThat(alterado.get("controlaStock").asBoolean()).isTrue();
        assertThat(pedir("POST", "/produtos", admin, com(produto(), "categoria", UUID.randomUUID())).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void oCodigoDeBarrasNaoSeRepeteESemEleHaMuitos() {
        var barras = "561" + unico();
        criar(com(produto(), "codigoBarras", barras));
        assertThat(pedir("POST", "/produtos", admin, com(produto(), "codigoBarras", barras)).codigo()).isEqualTo(CODIGO_BARRAS_EM_USO);
        var outro = criar(com(produto(), "codigoBarras", " ")).texto("id");
        criar(produto());
        assertThat(pedir("PUT", "/produtos/" + outro, admin, com(produto(), "codigoBarras", barras)).codigo()).isEqualTo(CODIGO_BARRAS_EM_USO);
    }

    @Test
    void osOutrosModulosRecebemOsDadosDeQuePrecisam() {
        var dados = com(produto(), "precoVenda", "12.5", "stockMinimo", "3", "codigoBarras", "563" + unico());
        var id = UUID.fromString(criar(dados).texto("id"));
        assertThat(produtos.obter(Set.of(id))).containsOnlyKeys(id);
        var p = produtos.obter(Set.of(id)).get(id);
        assertThat(p).isEqualTo(new Produtos.Produto(id, (String) dados.get("sku"), (String) dados.get("codigoBarras"), "Arroz 5 kg", "un", new BigDecimal("12.50"), new BigDecimal("0.160000"), true, true, "711"));
        assertThat(produtos.obter(Set.of())).isEmpty();
        assertThatThrownBy(() -> produtos.obter(Set.of(id, UUID.randomUUID()))).hasMessage("NAO_ENCONTRADO");
    }

    /** Para o POS: o código certo vem à frente, e o que está desactivado não se vende. */
    @Test
    void aPesquisaDoPosPoeOCodigoCertoAFrenteERespeitaOLimite() {
        var chave = "Z" + unico();
        var barras = "562" + unico();
        criar(com(produto(), "sku", chave + "-B", "nome", "A " + chave));
        criar(com(produto(), "sku", chave, "nome", "Z último pelo nome", "codigoBarras", barras));
        var inactivo = criar(com(produto(), "sku", chave + "-C", "nome", "B " + chave)).texto("id");
        assertThat(pedir("DELETE", "/produtos/" + inactivo + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(produtos.pesquisar(chave, 10)).extracting(Produtos.Produto::sku).containsExactly(chave, chave + "-B");
        assertThat(produtos.pesquisar(chave, 1)).extracting(Produtos.Produto::sku).containsExactly(chave);
        assertThat(produtos.pesquisar(barras, 10)).extracting(Produtos.Produto::sku).containsExactly(chave);
        assertThat(produtos.pesquisar(barras.substring(1), 10)).isEmpty();
    }

    @Test
    void aTaxaEADoDiaEUmaTaxaExplicitaJaNaoSeAceita() {
        assertThat(pedir("POST", "/produtos", admin, com(produto(), "taxaIva", "0.16")).codigo()).isEqualTo(PEDIDO_INVALIDO);
        var id = criar(produto()).texto("id");
        // As taxas valem desde 2023-01-01, dia de Maputo, que começa às 22:00 UTC da véspera.
        relogio.agora = Instant.parse("2022-12-31T21:59:59.999Z");
        admin = entrar("admin");
        assertThat(pedir("GET", "/produtos/" + id, admin, null).corpo().has("taxaIva")).isFalse();
        assertThat(criar(produto()).corpo().has("taxaIva")).as("cria-se na mesma").isFalse();
        relogio.agora = Instant.parse("2022-12-31T22:00:00Z");
        admin = entrar("admin");
        assertThat(pedir("GET", "/produtos/" + id, admin, null).texto("taxaIva")).isEqualTo("0.16");
    }

    @Test
    void oSkuNaoSeRepete() {
        var primeiro = criar(produto());
        var segundo = criar(produto());
        assertThat(pedir("POST", "/produtos", admin, com(produto(), "sku", primeiro.texto("sku"))).codigo()).isEqualTo(SKU_EM_USO);
        assertThat(pedir("PUT", "/produtos/" + segundo.texto("id"), admin, com(produto(), "sku", primeiro.texto("sku"))).codigo()).isEqualTo(SKU_EM_USO);
        assertThat(pedir("PUT", "/produtos/" + primeiro.texto("id"), admin, com(produto(), "sku", primeiro.texto("sku"))).estado()).isEqualTo(200);
    }

    @Test
    void oSkuNaoSeRepeteMesmoComPedidosAoMesmoTempo() throws Exception {
        var dados = produto();
        var criados = aoMesmoTempo(8, i -> pedir("POST", "/produtos", admin, dados));
        assertThat(criados).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(criados).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(SKU_EM_USO);

        var ids = IntStream.range(0, 8).mapToObj(i -> criar(produto()).texto("id")).toList();
        var alvo = produto();
        var alterados = aoMesmoTempo(8, i -> pedir("PUT", "/produtos/" + ids.get(i), admin, alvo));
        assertThat(alterados).filteredOn(r -> r.estado() == 200).hasSize(1);
        assertThat(alterados).filteredOn(r -> r.estado() != 200).extracting(R::codigo).containsOnly(SKU_EM_USO);
    }

    @Test
    void pesquisaPorParteDoNomeOuDoSkuPorNomeE50PorPagina() {
        criar(com(produto(), "sku", "QQ_1", "nome", "Qualquer 5%"));
        criar(com(produto(), "sku", "QQX1", "nome", "Qualquer 50"));
        assertThat(skus("qq_")).containsExactly("QQ_1");
        assertThat(skus("LQUER 5%")).containsExactly("QQ_1");
        IntStream.range(0, 51).forEach(i -> criar(com(produto(), "nome", i == 50 ? "Lote A" : "Lote B")));
        var primeira = pedir("GET", "/produtos?pesquisa=lote", admin, null).corpo();
        var segunda = pedir("GET", "/produtos?pesquisa=lote&pagina=1", admin, null).corpo();
        assertThat(primeira.get("total").asInt()).isEqualTo(51);
        assertThat(segunda.get("total").asInt()).isEqualTo(51);
        assertThat(primeira.get("itens")).hasSize(50);
        assertThat(primeira.get("itens").get(0).get("nome").asString()).isEqualTo("Lote A");
        assertThat(segunda.get("itens")).hasSize(1);
        var ids = java.util.stream.Stream.concat(primeira.get("itens").valueStream().skip(1), segunda.get("itens").valueStream())
            .map(p -> p.get("id").asString()).toList();
        assertThat(ids).isSorted();
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var leitura = entrarComo("LEITURA");
        var id = criar(produto()).texto("id");
        assertThat(pedir("GET", "/produtos", leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/produtos", leitura, produto()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", "/produtos/" + id, leitura, produto()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/produtos/" + id + "/activacao", leitura, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    private List<String> skus(String pesquisa) {
        return pedir("GET", "/produtos?pesquisa=" + url(pesquisa), admin, null).corpo().get("itens").valueStream()
            .map((JsonNode p) -> p.get("sku").asString()).toList();
    }
}
