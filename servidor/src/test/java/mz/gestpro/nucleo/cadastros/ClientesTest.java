package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Clientes;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ClientesTest extends CenarioDaApi {
    @Autowired Clientes clientes;
    @Autowired DSLContext bd;

    static Map<String, Object> cliente() {
        return Map.of("nome", "Mercearia Central", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
    }

    private R criar(Map<String, Object> dados) {
        var r = pedir("POST", "/clientes", admin, dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    @Test
    void criaComCodigoAparaOTextoEOVazioFicaAusente() {
        var nuit = unico();
        var criado = criar(com(cliente(), "nome", "  Padaria Sol  ", "nuit", " " + nuit + " ", "email", "   ", "telefone", " 84 000 ", "cidade", ""));
        assertThat(criado.texto("codigo")).matches("CLI-[0-9]{4,}");
        assertThat(criado.corpo().propertyNames()).containsExactlyInAnyOrder("id", "codigo", "activo", "nome", "tipo", "nuit", "telefone", "diasPagamento");
        assertThat(criado.texto("nome")).isEqualTo("Padaria Sol");
        assertThat(criado.texto("nuit")).isEqualTo(nuit);
        assertThat(criado.texto("telefone")).isEqualTo("84 000");
        assertThat(criado.corpo().get("activo").asBoolean()).isTrue();
        assertThat(pedir("GET", "/clientes/" + criado.texto("id"), admin, null).corpo()).isEqualTo(criado.corpo());
    }

    @Test
    void osTiposDoJsonSaoOsDoContrato() {
        for (var errado : List.of(com(cliente(), "nome", 123), com(cliente(), "nome", true), com(cliente(), "nuit", 400000011), com(cliente(), "diasPagamento", "30"), com(cliente(), "diasPagamento", 30.5)))
            assertThat(pedir("POST", "/clientes", admin, errado).codigo()).as("%s", errado).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void alterarSubstituiTodosOsDados() {
        var criado = criar(com(cliente(), "email", "a@b.co.mz", "endereco", "Av. 1"));
        var alterado = pedir("PUT", "/clientes/" + criado.texto("id"), admin, com(cliente(), "nome", "Outro Nome", "diasPagamento", 0));
        assertThat(alterado.estado()).isEqualTo(200);
        assertThat(alterado.texto("codigo")).isEqualTo(criado.texto("codigo"));
        assertThat(alterado.texto("nome")).isEqualTo("Outro Nome");
        assertThat(alterado.corpo().has("email")).isFalse();
        assertThat(alterado.corpo().has("endereco")).isFalse();
    }

    @Test
    void oQueNaoExisteNaoSeEncontra() {
        var caminho = "/clientes/" + UUID.randomUUID();
        assertThat(pedir("GET", caminho, admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho, admin, cliente()).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("DELETE", caminho + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThatThrownBy(() -> clientes.paraCredito(UUID.randomUUID())).hasMessage("NAO_ENCONTRADO");
    }

    @Test
    void soOClienteActivoRecebeACredito() {
        var criado = criar(com(cliente(), "endereco", "Av. 25 de Setembro, 10", "cidade", "Maputo"));
        var id = UUID.fromString(criado.texto("id"));
        var adquirente = clientes.paraCredito(id);
        assertThat(adquirente).isEqualTo(new Clientes.Adquirente(id, "Mercearia Central", criado.texto("nuit"), "Av. 25 de Setembro, 10, Maputo", criado.corpo().get("diasPagamento").asInt(), new java.math.BigDecimal("0.00")));
        assertThat(clientes.paraCredito(UUID.fromString(criar(com(cliente(), "cidade", "Beira")).texto("id"))).morada()).isEqualTo("Beira");
        assertThat(clientes.paraCredito(UUID.fromString(criar(cliente()).texto("id"))).morada()).isNull();

        assertThat(pedir("DELETE", "/clientes/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThatThrownBy(() -> clientes.paraCredito(id)).hasMessage("CLIENTE_NAO_ATIVO");
        assertThat(pedir("GET", "/clientes/" + id, admin, null).corpo().get("activo").asBoolean()).isFalse();
        assertThat(pedir("PUT", "/clientes/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(clientes.paraCredito(id).id()).isEqualTo(id);
    }

    @Test
    void cadaCampoInvalidoTemASuaMensagem() {
        var longo = "x".repeat(201);
        var casos = List.of(
            new Object[] {"nome", null}, new Object[] {"nome", "  "}, new Object[] {"nome", " x "}, new Object[] {"nome", longo},
            new Object[] {"nome", "a\u0000b"},
            new Object[] {"tipo", null}, new Object[] {"tipo", "OUTRO"},
            new Object[] {"nuit", null}, new Object[] {"nuit", "12345678"}, new Object[] {"nuit", "1234567890"},
            new Object[] {"nuit", "12345678a"}, new Object[] {"nuit", "111111111"},
            new Object[] {"email", "sem-arroba"}, new Object[] {"email", "a@b"}, new Object[] {"email", "a b@c.mz"},
            new Object[] {"email", "a\u0000@c.mz"}, new Object[] {"email", "a@" + "b".repeat(196) + ".mz"},
            new Object[] {"telefone", "1".repeat(21)}, new Object[] {"telefone", "8\u0000"},
            new Object[] {"endereco", longo}, new Object[] {"endereco", "\u0000"},
            new Object[] {"cidade", "x".repeat(101)}, new Object[] {"cidade", "\u0000"},
            new Object[] {"diasPagamento", null}, new Object[] {"diasPagamento", -1}, new Object[] {"diasPagamento", 366},
            new Object[] {"diasPagamento", 1.5});
        for (var caso : casos) recusaOCampo("POST", "/clientes", com(cliente(), (String) caso[0], caso[1]), (String) caso[0]);
        recusaOCampo("POST", "/clientes", "{\"nome\":\"a\\ud800b\",\"tipo\":\"FISICA\",\"nuit\":\"123456789\",\"diasPagamento\":1}", "nome");
        // Os limites passam; o que conta são caracteres e não unidades UTF-16.
        criar(com(cliente(), "nome", "😀".repeat(200), "diasPagamento", 365, "cidade", "x".repeat(100), "telefone", "1".repeat(20)));
        var criado = criar(cliente());
        recusaOCampo("PUT", "/clientes/" + criado.texto("id"), com(cliente(), "nome", "a\u0000b"), "nome");
    }

    @Test
    void oLimiteDeCreditoSoMudaSeVierNoPedido() {
        var criado = criar(com(cliente(), "limiteCredito", "5000.5"));
        var id = UUID.fromString(criado.texto("id"));
        assertThat(criado.texto("limiteCredito")).isEqualTo("5000.50");
        assertThat(clientes.obter(id).limiteCredito()).isEqualByComparingTo("5000.50");
        for (var limite : List.of("-1", "1.234", "1234567890123", "1,5", "", "abc")) recusaOCampo("PUT", "/clientes/" + id, com(cliente(), "limiteCredito", limite), "limiteCredito");
        assertThat(pedir("PUT", "/clientes/" + id, admin, com(cliente(), "limiteCredito", 5000)).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("PUT", "/clientes/" + id, admin, com(cliente(), "limiteCredito", "999999999999.99")).texto("limiteCredito")).isEqualTo("999999999999.99");
        // Quem só corrige o telefone, num ecrã que não o mostra, não pode apagá-lo sem dar por isso.
        assertThat(pedir("PUT", "/clientes/" + id, admin, cliente()).texto("limiteCredito")).isEqualTo("999999999999.99");
        assertThat(pedir("PUT", "/clientes/" + id, admin, com(cliente(), "limiteCredito", "0")).corpo().has("limiteCredito")).isFalse();
        assertThat(clientes.obter(id).limiteCredito()).isZero();
        assertThat(criar(com(cliente(), "limiteCredito", "0")).corpo().has("limiteCredito")).isFalse();
    }

    @Test
    void oConsumidorFinalNaoSeAlteraNemDesactiva() {
        var caminho = "/clientes/" + Clientes.CONSUMIDOR_FINAL;
        var antes = pedir("GET", caminho, admin, null);
        assertThat(antes.estado()).isEqualTo(200);
        assertThat(List.of(pedir("PUT", caminho, admin, cliente()), pedir("DELETE", caminho + "/activacao", admin, null), pedir("PUT", caminho + "/activacao", admin, null)))
            .extracting(R::codigo).containsOnly(CLIENTE_TECNICO);
        assertThat(pedir("GET", caminho, admin, null).corpo()).isEqualTo(antes.corpo());
        assertThat(antes.corpo().get("activo").asBoolean()).isTrue();
    }

    @Test
    void oNuitNaoSeRepete() {
        var primeiro = criar(cliente());
        var segundo = criar(cliente());
        assertThat(pedir("POST", "/clientes", admin, com(cliente(), "nuit", primeiro.texto("nuit"))).codigo()).isEqualTo(NUIT_EM_USO);
        assertThat(pedir("PUT", "/clientes/" + segundo.texto("id"), admin, com(cliente(), "nuit", primeiro.texto("nuit"))).codigo()).isEqualTo(NUIT_EM_USO);
        assertThat(pedir("PUT", "/clientes/" + primeiro.texto("id"), admin, com(cliente(), "nuit", primeiro.texto("nuit"))).estado()).isEqualTo(200);
    }

    @Test
    void oNuitNaoSeRepeteMesmoComPedidosAoMesmoTempo() throws Exception {
        var dados = cliente();
        var criados = aoMesmoTempo(8, i -> pedir("POST", "/clientes", admin, dados));
        assertThat(criados).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(criados).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(NUIT_EM_USO);

        var ids = IntStream.range(0, 8).mapToObj(i -> criar(cliente()).texto("id")).toList();
        var alvo = com(cliente());
        var alterados = aoMesmoTempo(8, i -> pedir("PUT", "/clientes/" + ids.get(i), admin, alvo));
        assertThat(alterados).filteredOn(r -> r.estado() == 200).hasSize(1);
        assertThat(alterados).filteredOn(r -> r.estado() != 200).extracting(R::codigo).containsOnly(NUIT_EM_USO);
    }

    @Test
    void pesquisaPorParteDoNomeOuDoCodigoOuPeloNuit() {
        var a = criar(com(cliente(), "nome", "Zeta 100% Lda"));
        criar(com(cliente(), "nome", "Zeta 1000 Lda"));
        criar(com(cliente(), "nome", "Zeta_A Lda"));
        criar(com(cliente(), "nome", "ZetaXA Lda"));
        assertThat(nomes("zeta")).containsExactlyInAnyOrder("Zeta 100% Lda", "Zeta 1000 Lda", "Zeta_A Lda", "ZetaXA Lda");
        assertThat(nomes("TA 100%")).containsExactly("Zeta 100% Lda");
        assertThat(nomes("a_a")).containsExactly("Zeta_A Lda");
        assertThat(nomes(a.texto("codigo").toLowerCase())).containsExactly("Zeta 100% Lda");
        assertThat(nomes("  " + a.texto("nuit") + " ")).containsExactly("Zeta 100% Lda");
        assertThat(nomes("não há")).isEmpty();
    }

    @Test
    void cinquentaPorPaginaPorNomeComOTotalDeTodas() {
        var ids = IntStream.range(0, 53).mapToObj(i -> criar(com(cliente(), "nome", "Pagina " + (i < 2 ? "a" : "b"))).texto("id")).toList();
        var primeira = pedir("GET", "/clientes?pesquisa=Pagina", admin, null).corpo();
        var segunda = pedir("GET", "/clientes?pesquisa=Pagina&pagina=1", admin, null).corpo();
        assertThat(primeira.get("total").asInt()).isEqualTo(53);
        assertThat(segunda.get("total").asInt()).isEqualTo(53);
        assertThat(primeira.get("itens")).hasSize(50);
        assertThat(segunda.get("itens")).hasSize(3);
        // Nome e depois id: os dois «a» primeiro, e em cada nome os ids por ordem.
        var esperados = new java.util.ArrayList<>(ids.subList(0, 2).stream().sorted().toList());
        esperados.addAll(ids.subList(2, 53).stream().sorted().toList());
        assertThat(java.util.stream.Stream.concat(primeira.get("itens").valueStream(), segunda.get("itens").valueStream()).map(c -> c.get("id").asString()))
            .containsExactlyElementsOf(esperados);
        assertThat(pedir("GET", "/clientes?pagina=100000&pesquisa=", admin, null).corpo().get("itens")).isEmpty();
    }

    @Test
    void osParametrosDaListaTambemSeValidam() {
        for (var pagina : List.of("-1", "100001", "x")) recusaOCampo("GET", "/clientes?pagina=" + pagina, null, "pagina");
        recusaOCampo("GET", "/clientes?pesquisa=" + "x".repeat(101), null, "pesquisa");
        recusaOCampo("GET", "/clientes?pesquisa=%00", null, "pesquisa");
    }

    @Test
    void oCodigoAcimaDe9999Cresce() {
        // A sequência, e não uma tabela: criar dez mil clientes só para lá chegar não acrescentava nada.
        bd.fetch("SELECT setval('cliente_codigo', 9998)");
        assertThat(criar(cliente()).texto("codigo")).isEqualTo("CLI-9999");
        assertThat(criar(cliente()).texto("codigo")).isEqualTo("CLI-10000");
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var leitura = entrarComo("LEITURA");
        var id = criar(cliente()).texto("id");
        assertThat(pedir("GET", "/clientes", leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/clientes", leitura, cliente()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", "/clientes/" + id, leitura, cliente()).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/clientes/" + id + "/activacao", leitura, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    private List<String> nomes(String pesquisa) {
        var corpo = pedir("GET", "/clientes?pesquisa=" + url(pesquisa), admin, null).corpo();
        var nomes = corpo.get("itens").valueStream().map((JsonNode c) -> c.get("nome").asString()).toList();
        assertThat(corpo.get("total").asInt()).isEqualTo(nomes.size());
        return nomes;
    }
}
