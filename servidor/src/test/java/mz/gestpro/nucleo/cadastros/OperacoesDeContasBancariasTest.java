package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.ContasBancarias;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OperacoesDeContasBancariasTest extends CenarioDaApi {
    @Autowired ContasBancarias contas;

    private static Map<String, Object> dados(Object... mudancas) {
        return com(Map.of("nome", "BCI " + unico(), "tipo", "BANCO", "conta", "121"), mudancas);
    }

    private R criar(Map<String, Object> dados) {
        var r = pedir("POST", "/contas-bancarias", admin, dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    private List<String> operacoes(String id) {
        return pedir("GET", "/auditoria?entidade=conta_bancaria&entidadeId=" + id, admin, null).corpo().get("itens").valueStream().map(f -> f.get("operacao").asString()).toList();
    }

    @Test
    void criaAlteraDesactivaEReactiva() {
        var criada = criar(dados("nome", " M-Pesa da loja ", "tipo", "CARTEIRA_MOVEL"));
        assertThat(criada.corpo().propertyNames()).containsExactlyInAnyOrder("id", "activa", "nome", "tipo", "conta");
        assertThat(criada.texto("nome")).isEqualTo("M-Pesa da loja");
        assertThat(criada.corpo().get("activa").asBoolean()).isTrue();
        var caminho = "/contas-bancarias/" + criada.texto("id");

        relogio.agora = relogio.agora.plusSeconds(1);
        var alterada = pedir("PUT", caminho, admin, dados("nome", "Conta à ordem", "conta", "122"));
        assertThat(alterada.estado()).isEqualTo(200);
        assertThat(List.of(alterada.texto("nome"), alterada.texto("tipo"), alterada.texto("conta"))).containsExactly("Conta à ordem", "BANCO", "122");
        assertThat(contas.exigir(UUID.fromString(criada.texto("id")), ContasBancarias.Tipo.BANCO)).as("quem recebe já usa a nova").isEqualTo("122");

        relogio.agora = relogio.agora.plusSeconds(1);
        for (int i = 0; i < 2; i++) assertThat(pedir("DELETE", caminho + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(naLista(criada.texto("id"))).isEqualTo("Conta à ordem BANCO 122 false");
        relogio.agora = relogio.agora.plusSeconds(1);
        assertThat(pedir("PUT", caminho + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(naLista(criada.texto("id"))).isEqualTo("Conta à ordem BANCO 122 true");
        assertThat(operacoes(criada.texto("id"))).containsExactly("ACTIVAR", "DESACTIVAR", "ALTERAR", "CRIAR");
    }

    private String naLista(String id) {
        return pedir("GET", "/contas-bancarias", admin, null).corpo().get("itens").valueStream().filter(c -> c.get("id").asString().equals(id))
            .map(c -> String.join(" ", c.get("nome").asString(), c.get("tipo").asString(), c.get("conta").asString(), c.get("activa").asString())).findFirst().orElseThrow();
    }

    @Test
    void recusaAContaErradaONomeRepetidoEOQueNaoExiste() {
        var primeira = criar(dados());
        var segunda = "/contas-bancarias/" + criar(dados()).texto("id");
        for (var conta : List.of("12", "129999")) {
            assertThat(pedir("POST", "/contas-bancarias", admin, dados("conta", conta)).codigo()).as(conta).isEqualTo(CONTA_BANCARIA_INVALIDA);
            assertThat(pedir("PUT", segunda, admin, dados("conta", conta)).codigo()).as(conta).isEqualTo(CONTA_BANCARIA_INVALIDA);
        }
        assertThat(pedir("POST", "/contas-bancarias", admin, dados("nome", primeira.texto("nome"))).codigo()).isEqualTo(CONTA_BANCARIA_EM_USO);
        assertThat(pedir("PUT", segunda, admin, dados("nome", primeira.texto("nome"))).codigo()).isEqualTo(CONTA_BANCARIA_EM_USO);
        for (var caso : List.of(dados("nome", " "), dados("nome", "x".repeat(101)))) recusaOCampo("POST", "/contas-bancarias", caso, "nome");
        recusaOCampo("POST", "/contas-bancarias", dados("tipo", "COFRE"), "tipo");
        recusaOCampo("POST", "/contas-bancarias", dados("conta", "111"), "conta");
        var nenhuma = "/contas-bancarias/" + UUID.randomUUID();
        assertThat(List.of(pedir("PUT", nenhuma, admin, dados()), pedir("PUT", nenhuma + "/activacao", admin, null), pedir("DELETE", nenhuma + "/activacao", admin, null)))
            .extracting(R::codigo).containsOnly(NAO_ENCONTRADO);
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var caminho = "/contas-bancarias/" + criar(dados()).texto("id");
        var leitura = entrarComo("LEITURA");
        assertThat(pedir("GET", "/contas-bancarias", leitura, null).estado()).isEqualTo(200);
        assertThat(List.of(pedir("POST", "/contas-bancarias", leitura, dados()), pedir("PUT", caminho, leitura, dados()), pedir("PUT", caminho + "/activacao", leitura, null),
            pedir("DELETE", caminho + "/activacao", leitura, null))).extracting(R::codigo).containsOnly(SEM_PERMISSAO);
    }
}
