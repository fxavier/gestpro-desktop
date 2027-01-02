package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Fornecedores;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class FornecedoresTest extends CenarioDaApi {
    @Autowired Fornecedores fornecedores;

    static Map<String, Object> fornecedor() {
        return Map.of("codigo", "F" + unico(), "nome", "Moageira do Sul", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
    }

    private R criar(Map<String, Object> dados) {
        var r = pedir("POST", "/fornecedores", admin, dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    @Test
    void criaAparaOTextoEOVazioFicaAusente() {
        var dados = fornecedor();
        var criado = criar(com(dados, "codigo", " " + dados.get("codigo") + " ", "nome", "  Moagem Sol  ", "email", "   ", "telefone", " 84 000 ", "cidade", ""));
        assertThat(criado.corpo().propertyNames()).containsExactlyInAnyOrder("id", "activo", "codigo", "nome", "tipo", "nuit", "telefone", "diasPagamento");
        assertThat(criado.texto("codigo")).isEqualTo(dados.get("codigo"));
        assertThat(criado.texto("nome")).isEqualTo("Moagem Sol");
        assertThat(criado.texto("telefone")).isEqualTo("84 000");
        assertThat(criado.corpo().get("activo").asBoolean()).isTrue();
        assertThat(pedir("GET", "/fornecedores/" + criado.texto("id"), admin, null).corpo()).isEqualTo(criado.corpo());
    }

    @Test
    void alterarSubstituiTodosOsDados() {
        var criado = criar(com(fornecedor(), "email", "a@b.co.mz", "endereco", "Av. 1", "cidade", "Beira"));
        var novos = com(fornecedor(), "nome", "Outro Nome", "tipo", "FISICA", "diasPagamento", 0);
        var alterado = pedir("PUT", "/fornecedores/" + criado.texto("id"), admin, novos);
        assertThat(alterado.estado()).isEqualTo(200);
        assertThat(alterado.corpo().propertyNames()).containsExactlyInAnyOrder("id", "activo", "codigo", "nome", "tipo", "nuit", "diasPagamento");
        novos.forEach((campo, valor) -> assertThat(alterado.texto(campo)).as(campo).isEqualTo(valor.toString()));
        assertThat(pedir("GET", "/fornecedores/" + criado.texto("id"), admin, null).corpo()).isEqualTo(alterado.corpo());
    }

    @Test
    void desactivaEReactiva() {
        var caminho = "/fornecedores/" + criar(fornecedor()).texto("id");
        for (var activo : List.of(false, false, true, true)) {
            assertThat(pedir(activo ? "PUT" : "DELETE", caminho + "/activacao", admin, null).estado()).isEqualTo(204);
            assertThat(pedir("GET", caminho, admin, null).corpo().get("activo").asBoolean()).isEqualTo(activo);
        }
    }

    /** Receber e pagar a um inactivo é permitido: quem compra é que decide o que lhe recusa. */
    @Test
    void quemCompraSabeDeVariosDeUmaVezTambemDosInactivos() {
        var dados = List.of(fornecedor(), com(fornecedor(), "diasPagamento", 0));
        var ids = dados.stream().map(d -> UUID.fromString(criar(d).texto("id"))).toList();
        assertThat(pedir("DELETE", "/fornecedores/" + ids.get(1) + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(fornecedores.obter(Set.copyOf(ids))).isEqualTo(Map.of(
            ids.get(0), new Fornecedores.Fornecedor(ids.get(0), (String) dados.get(0).get("codigo"), "Moageira do Sul", (String) dados.get(0).get("nuit"), 30, true),
            ids.get(1), new Fornecedores.Fornecedor(ids.get(1), (String) dados.get(1).get("codigo"), "Moageira do Sul", (String) dados.get(1).get("nuit"), 0, false)));
        assertThat(fornecedores.obter(Set.of())).isEmpty();
        assertThatThrownBy(() -> fornecedores.obter(Set.of(ids.get(0), UUID.randomUUID()))).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(NAO_ENCONTRADO));
    }

    @Test
    void oQueNaoExisteNaoSeEncontra() {
        var caminho = "/fornecedores/" + UUID.randomUUID();
        assertThat(pedir("GET", caminho, admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho, admin, fornecedor()).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("DELETE", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void cadaCampoInvalidoTemASuaMensagem() {
        var longo = "x".repeat(201);
        var casos = List.of(
            new Object[] {"codigo", null}, new Object[] {"codigo", " "}, new Object[] {"codigo", "x".repeat(21)}, new Object[] {"codigo", "a\u0000"},
            new Object[] {"nome", null}, new Object[] {"nome", " x "}, new Object[] {"nome", longo},
            new Object[] {"tipo", null}, new Object[] {"tipo", "REVENDEDOR"},
            new Object[] {"nuit", null}, new Object[] {"nuit", "12345678"}, new Object[] {"nuit", "999999999"},
            new Object[] {"email", "sem-arroba"}, new Object[] {"telefone", "1".repeat(21)}, new Object[] {"endereco", longo},
            new Object[] {"cidade", "x".repeat(101)},
            new Object[] {"diasPagamento", null}, new Object[] {"diasPagamento", -1}, new Object[] {"diasPagamento", 366}, new Object[] {"diasPagamento", 1.5});
        for (var caso : casos) recusaOCampo("POST", "/fornecedores", com(fornecedor(), (String) caso[0], caso[1]), (String) caso[0]);
        var criado = criar(com(fornecedor(), "nome", "😀".repeat(200), "diasPagamento", 365));
        recusaOCampo("PUT", "/fornecedores/" + criado.texto("id"), com(fornecedor(), "nome", "a\u0000b"), "nome");
    }

    @Test
    void nemOCodigoNemONuitSeRepetem() throws Exception {
        var primeiro = criar(fornecedor());
        var segundo = criar(fornecedor());
        for (var campo : List.of("codigo", "nuit")) {
            var repetido = com(fornecedor(), campo, primeiro.texto(campo));
            assertThat(pedir("POST", "/fornecedores", admin, repetido).codigo()).as(campo).isEqualTo(FORNECEDOR_EM_USO);
            assertThat(pedir("PUT", "/fornecedores/" + segundo.texto("id"), admin, repetido).codigo()).as(campo).isEqualTo(FORNECEDOR_EM_USO);
            assertThat(pedir("PUT", "/fornecedores/" + primeiro.texto("id"), admin, repetido).estado()).as(campo).isEqualTo(200);
            primeiro = pedir("GET", "/fornecedores/" + primeiro.texto("id"), admin, null);
        }
        var dados = fornecedor();
        var criados = aoMesmoTempo(8, i -> pedir("POST", "/fornecedores", admin, dados));
        assertThat(criados).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(criados).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(FORNECEDOR_EM_USO);
    }

    @Test
    void pesquisaPorParteDoNomeOuDoCodigoOuPeloNuitCinquentaPorPagina() {
        var marca = "Zeta" + unico();
        var nuit = criar(com(fornecedor(), "nome", marca + " a")).texto("nuit");
        IntStream.range(0, 51).forEach(i -> criar(com(fornecedor(), "nome", marca + " b")));
        var primeira = pedir("GET", "/fornecedores?pesquisa=" + marca.toLowerCase(), admin, null).corpo();
        assertThat(primeira.get("total").asInt()).isEqualTo(52);
        assertThat(primeira.get("itens")).hasSize(50);
        assertThat(primeira.get("itens").get(0).get("nuit").asString()).isEqualTo(nuit);
        assertThat(pedir("GET", "/fornecedores?pagina=1&pesquisa=" + marca, admin, null).corpo().get("itens")).hasSize(2);
        assertThat(pedir("GET", "/fornecedores?pesquisa=" + nuit, admin, null).corpo().get("total").asInt()).isEqualTo(1);
        var codigo = primeira.get("itens").get(0).get("codigo").asString();
        assertThat(pedir("GET", "/fornecedores?pesquisa=" + codigo.toLowerCase(), admin, null).corpo().get("total").asInt()).isEqualTo(1);
        recusaOCampo("GET", "/fornecedores?pagina=x", null, "pagina");
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var leitura = entrarComo("LEITURA");
        var caminho = "/fornecedores/" + criar(fornecedor()).texto("id");
        assertThat(pedir("GET", "/fornecedores", leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("GET", caminho, leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/fornecedores", leitura, fornecedor()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", caminho, leitura, fornecedor()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", caminho + "/activacao", leitura, null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", caminho + "/activacao", leitura, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }
}
