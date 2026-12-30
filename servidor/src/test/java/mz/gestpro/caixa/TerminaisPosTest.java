package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class TerminaisPosTest extends CenarioDeCaixa {
    @Test
    void criaAlteraEListaPorCodigo() {
        var b = "B" + unico();
        var a = "A" + unico();
        var criado = feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", "  " + b + " ", "nome", "Balcão 1")));
        assertThat(criado.texto("codigo")).isEqualTo(b);
        assertThat(criado.corpo().get("activo").asBoolean()).isTrue();
        assertThat(criado.corpo().has("caixaAberto")).isFalse();
        feito(201, pedir("POST", "/terminais-pos", admin, dados(a, "Balcão 2")));

        var alterado = feito(200, pedir("PUT", "/terminais-pos/" + criado.texto("id"), admin, dados(b, "Balcão da frente")));
        assertThat(alterado.texto("nome")).isEqualTo("Balcão da frente");
        assertThat(lista().stream().map(t -> t.get("codigo").asString()).toList()).containsSubsequence(a, b).isSorted();
        assertThat(lista()).contains(alterado.corpo());
        assertThat(pedir("PUT", "/terminais-pos/" + UUID.randomUUID(), admin, dados("X" + unico(), "x")).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void oCodigoNaoSeRepeteNemComPedidosSimultaneos() throws Exception {
        var codigo = "R" + unico();
        assertThat(aoMesmoTempo(6, i -> pedir("POST", "/terminais-pos", admin, dados(codigo, "Balcão")).estado())).containsOnly(201, 409).containsOnlyOnce(201);
        assertThat(pedir("POST", "/terminais-pos", admin, dados(codigo, "Outro")).codigo()).isEqualTo(TERMINAL_EM_USO);
        assertThat(pedir("PUT", "/terminais-pos/" + terminal(), admin, dados(codigo, "Outro")).codigo()).isEqualTo(TERMINAL_EM_USO);
    }

    @Test
    void osCamposTemOsLimitesDoContrato() {
        for (var codigo : new String[] {"", "  ", "x".repeat(21), "a\0b"}) recusaOCampo("POST", "/terminais-pos", dados(codigo, "Balcão"), "codigo");
        for (var nome : new String[] {"", "  ", "x".repeat(101)}) recusaOCampo("POST", "/terminais-pos", dados("Y", nome), "nome");
        assertThat(pedir("POST", "/terminais-pos", admin, Map.of("codigo", "Y", "nome", "y", "activo", true)).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void oQueMudaFicaNaAuditoriaSemRepetirOQueFicouIgual() {
        var codigo = "D" + unico();
        var id = feito(201, pedir("POST", "/terminais-pos", admin, dados(codigo, "Antes"))).texto("id");
        for (int i = 0; i < 2; i++) feito(200, pedir("PUT", "/terminais-pos/" + id, admin, dados(codigo, "Depois")));
        for (int i = 0; i < 2; i++) feito(204, pedir("DELETE", "/terminais-pos/" + id + "/activacao", admin, null));
        for (int i = 0; i < 2; i++) feito(204, pedir("PUT", "/terminais-pos/" + id + "/activacao", admin, null));
        assertThat(bd.fetch("SELECT operacao, coalesce(antes::text, '-'), coalesce(depois ->> 'nome', depois ->> 'activo') FROM registo_auditoria "
            + "WHERE entidade = 'terminal_pos' AND entidade_id = ?", id).map(r -> r.get(0) + " " + r.get(1) + " " + r.get(2)))
            .containsExactlyInAnyOrder("CRIAR - Antes", "ALTERAR {\"nome\": \"Antes\"} Depois", "DESACTIVAR {\"activo\": true} false", "ACTIVAR {\"activo\": false} true");
    }

    @Test
    void soQuemConfiguraMexeNosTerminais() {
        var id = terminal();
        for (var papel : List.of("OPERADOR", "FINANCEIRO")) {
            var quem = entrarComo(papel);
            assertThat(pedir("POST", "/terminais-pos", quem, dados("Z" + unico(), "z")).codigo()).isEqualTo(SEM_PERMISSAO);
            assertThat(pedir("DELETE", "/terminais-pos/" + id + "/activacao", quem, null).codigo()).isEqualTo(SEM_PERMISSAO);
            feito(200, pedir("GET", "/terminais-pos", quem, null));
        }
        feito(201, pedir("POST", "/terminais-pos", entrarComo("GESTOR"), dados("Z" + unico(), "z")));
    }

    private List<JsonNode> lista() {
        return feito(200, pedir("GET", "/terminais-pos", admin, null)).corpo().get("itens").valueStream().toList();
    }

    private static Map<String, Object> dados(String codigo, String nome) {
        return Map.of("codigo", codigo, "nome", nome);
    }
}
