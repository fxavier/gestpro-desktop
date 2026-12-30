package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ArmazensTest extends CenarioDeInventario {
    @Autowired Armazens armazens;

    @Test
    void criaAlteraDesactivaEListaPorCodigo() {
        var codigo = "L" + unico();
        var criado = criado("/armazens", Map.of("codigo", " " + codigo + " ", "nome", " Loja da Baixa ", "endereco", "Rua 1"));
        assertThat(criado.corpo().propertyNames()).containsExactlyInAnyOrder("id", "codigo", "nome", "endereco", "activo");
        assertThat(criado.texto("codigo")).isEqualTo(codigo);
        var caminho = "/armazens/" + criado.texto("id");
        var alterado = pedir("PUT", caminho, admin, Map.of("codigo", codigo, "nome", "Loja Nova"));
        assertThat(alterado.texto("nome")).isEqualTo("Loja Nova");
        assertThat(alterado.texto("endereco")).isNull();
        assertThat(pedir("PUT", caminho, admin, Map.of("codigo", "OUTRO", "nome", "x")).codigo()).isEqualTo(PEDIDO_INVALIDO);

        assertThatCode(() -> armazens.exigirActivo(id(criado.texto("id")))).doesNotThrowAnyException();
        assertThat(pedir("DELETE", caminho + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThatThrownBy(() -> armazens.exigirActivo(id(criado.texto("id")))).hasMessage("ARMAZEM_INACTIVO");
        assertThatThrownBy(() -> armazens.exigirActivo(UUID.randomUUID())).hasMessage("NAO_ENCONTRADO");
        var lista = pedir("GET", "/armazens", admin, null).corpo().get("itens");
        assertThat(lista.valueStream().map((JsonNode a) -> a.get("codigo").asString()).toList()).isSorted().contains(codigo);
        assertThat(lista.valueStream().filter(a -> !a.get("activo").asBoolean()).map((JsonNode a) -> a.get("nome").asString())).contains("Loja Nova");
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).estado()).isEqualTo(204);
    }

    @Test
    void oCodigoNaoSeRepeteNemAoMesmoTempo() throws Exception {
        var dados = Map.of("codigo", "R" + unico(), "nome", "x");
        var pedidos = aoMesmoTempo(8, i -> pedir("POST", "/armazens", admin, dados));
        assertThat(pedidos).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(pedidos).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(ARMAZEM_EM_USO);
    }

    @Test
    void validaEncontraEExigePermissao() {
        for (var codigo : new String[] {null, " ", "x".repeat(21), "a\u0000"}) recusaOCampo("POST", "/armazens", com(Map.of("nome", "x"), "codigo", codigo), "codigo");
        for (var nome : new String[] {null, " ", "x".repeat(101)}) recusaOCampo("POST", "/armazens", com(Map.of("codigo", "x"), "nome", nome), "nome");
        recusaOCampo("POST", "/armazens", Map.of("codigo", "x", "nome", "x", "endereco", "x".repeat(201)), "endereco");
        var nenhum = "/armazens/" + UUID.randomUUID();
        assertThat(pedir("PUT", nenhum, admin, Map.of("codigo", "x", "nome", "x")).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", nenhum + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("DELETE", nenhum + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);

        var financeiro = entrarComo("FINANCEIRO");
        var caminho = "/armazens/" + armazem;
        assertThat(pedir("POST", "/armazens", financeiro, Map.of("codigo", "x", "nome", "x")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", caminho, financeiro, Map.of("codigo", "x", "nome", "x")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", caminho + "/activacao", financeiro, null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", caminho + "/activacao", financeiro, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }
}
