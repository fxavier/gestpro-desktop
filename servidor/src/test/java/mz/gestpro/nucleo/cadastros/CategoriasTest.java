package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Produtos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CategoriasTest extends CenarioDaApi {
    @Autowired Produtos produtos;

    private String criar(String nome) {
        var r = pedir("POST", "/categorias", admin, Map.of("nome", nome));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    private R definirConta(String categoria, Object corpo) {
        return pedir("PUT", "/categorias/" + categoria + "/conta-vendas", admin, corpo);
    }

    @Test
    void criaAlteraArquivaEListaPorNome() {
        var nome = "Bebidas " + unico();
        var criada = pedir("POST", "/categorias", admin, Map.of("nome", "  " + nome + " ", "descricao", " Frescas "));
        assertThat(criada.estado()).isEqualTo(201);
        assertThat(criada.corpo().propertyNames()).containsExactlyInAnyOrder("id", "nome", "descricao", "activa");
        assertThat(criada.texto("nome")).isEqualTo(nome);
        assertThat(criada.texto("descricao")).isEqualTo("Frescas");
        var id = criada.texto("id");

        assertThat(definirConta(id, Map.of("conta", "712")).estado()).isEqualTo(200);
        var alterada = pedir("PUT", "/categorias/" + id, admin, Map.of("nome", "A " + nome));
        assertThat(alterada.texto("descricao")).isNull();
        assertThat(alterada.texto("contaVendas")).as("alterar não muda a conta").isEqualTo("712");

        assertThat(pedir("DELETE", "/categorias/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        var lista = pedir("GET", "/categorias", admin, null).corpo().get("itens");
        assertThat(lista.valueStream().filter(c -> c.get("id").asString().equals(id))).singleElement().satisfies(c -> assertThat(c.get("activa").asBoolean()).isFalse());
        assertThat(lista.valueStream().map((JsonNode c) -> c.get("nome").asString()).toList()).isSorted();
        assertThat(pedir("PUT", "/categorias/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
    }

    @Test
    void oNomeNaoSeRepeteNemComUmaArquivadaNemAoMesmoTempo() throws Exception {
        var nome = "Família " + unico();
        var id = criar(nome);
        assertThat(pedir("DELETE", "/categorias/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("POST", "/categorias", admin, Map.of("nome", nome)).codigo()).isEqualTo(CATEGORIA_EM_USO);
        var outra = criar("Outra " + unico());
        assertThat(pedir("PUT", "/categorias/" + outra, admin, Map.of("nome", nome)).codigo()).isEqualTo(CATEGORIA_EM_USO);
        assertThat(pedir("PUT", "/categorias/" + id, admin, Map.of("nome", nome, "descricao", "x")).estado()).isEqualTo(200);

        var nova = "Nova " + unico();
        var pedidos = aoMesmoTempo(8, i -> pedir("POST", "/categorias", admin, Map.of("nome", nova)));
        assertThat(pedidos).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(pedidos).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(CATEGORIA_EM_USO);
    }

    /** A conta resolvida é a da categoria que o produto tem agora; sem ela, 711. */
    @Test
    void aContaDeVendasDoProdutoEADaCategoriaOuA711() {
        var categoria = criar("Fabrico " + unico());
        var id = UUID.fromString(pedir("POST", "/produtos", admin, com(ProdutosTest.produto(), "categoria", categoria)).texto("id"));
        assertThat(conta(id)).isEqualTo("711");
        assertThat(definirConta(categoria, Map.of("conta", "712")).texto("contaVendas")).isEqualTo("712");
        assertThat(conta(id)).isEqualTo("712");
        assertThat(pedir("DELETE", "/categorias/" + categoria + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(conta(id)).as("arquivar não muda a conta").isEqualTo("712");
        assertThat(definirConta(categoria, Map.of()).texto("contaVendas")).isNull();
        assertThat(conta(id)).isEqualTo("711");
        var semCategoria = UUID.fromString(pedir("POST", "/produtos", admin, ProdutosTest.produto()).texto("id"));
        assertThat(conta(semCategoria)).isEqualTo("711");
    }

    @Test
    void soServeUmaContaDeVendasQueAceiteLancamentos() {
        var categoria = criar("Conta " + unico());
        assertThat(definirConta(categoria, Map.of("conta", "71")).codigo()).as("não aceita lançamentos").isEqualTo(CONTA_VENDAS_INVALIDA);
        assertThat(definirConta(categoria, Map.of("conta", "719999")).codigo()).as("não existe").isEqualTo(CONTA_VENDAS_INVALIDA);
        assertThat(definirConta(categoria, Map.of("conta", "411")).codigo()).as("não é de vendas").isEqualTo(CONTA_VENDAS_INVALIDA);
        recusaOCampo("PUT", "/categorias/" + categoria + "/conta-vendas", Map.of("conta", "71x"), "conta");
        assertThat(pedir("GET", "/categorias", admin, null).corpo().get("itens").valueStream()
            .filter(c -> c.get("id").asString().equals(categoria)).findFirst().orElseThrow().has("contaVendas")).isFalse();
    }

    @Test
    void validaEEncontra() {
        for (var nome : new String[] {null, " ", "x".repeat(101), "a\u0000"}) recusaOCampo("POST", "/categorias", com(Map.of(), "nome", nome), "nome");
        recusaOCampo("POST", "/categorias", Map.of("nome", "x", "descricao", "x".repeat(501)), "descricao");
        var caminho = "/categorias/" + UUID.randomUUID();
        assertThat(pedir("PUT", caminho, admin, Map.of("nome", "x")).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("DELETE", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho + "/conta-vendas", admin, Map.of("conta", "712")).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var id = criar("Permissões " + unico());
        var leitura = entrarComo("LEITURA");
        assertThat(pedir("GET", "/categorias", leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/categorias", leitura, Map.of("nome", "x")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", "/categorias/" + id, leitura, Map.of("nome", "x")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/categorias/" + id + "/activacao", leitura, null).codigo()).isEqualTo(SEM_PERMISSAO);
        // O operador trata do catálogo, mas a conta é da contabilidade.
        assertThat(pedir("PUT", "/categorias/" + id + "/conta-vendas", entrarComo("OPERADOR"), Map.of("conta", "712")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", "/categorias/" + id + "/conta-vendas", entrarComo("FINANCEIRO"), Map.of("conta", "712")).estado()).isEqualTo(200);
    }

    private String conta(UUID produto) {
        return produtos.obter(Set.of(produto)).get(produto).contaVendas();
    }
}
