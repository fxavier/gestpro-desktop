package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Cada teste importa uma Revisão com o limite de que precisa: o último a correr não pode estragar o seguinte. */
@TestPropertySource(properties = "teste.contexto=limite-de-postos")
class LimiteDePostosTest extends CenarioDaApi {
    private static int revisao = 1;

    @Test
    void doisCodigosParaUmLugarSoDeixamEntrarUmENaoGastamOOutro() throws Exception {
        limitar(null);
        var outroAdmin = entrarComo("ADMIN");
        var codigos = List.of(codigoDeEmparelhamento(admin), codigoDeEmparelhamento(outroAdmin));
        var antes = activos();
        limitar(antes + 1);

        var respostas = aoMesmoTempo(2, i -> emparelharCom(codigos.get(i)));
        assertThat(respostas).extracting(R::estado).containsOnlyOnce(201);
        assertThat(respostas).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsExactly(LIMITE_DE_POSTOS);
        assertThat(activos()).isEqualTo(antes + 1);

        limitar(antes + 2);
        var recusado = respostas.get(0).estado() == 201 ? 1 : 0;
        assertThat(emparelharCom(codigos.get(recusado)).estado()).isEqualTo(201);
        assertThat(emparelharCom(codigos.get(1 - recusado)).codigo()).isEqualTo(CODIGO_EMPARELHAMENTO_INVALIDO);
    }

    @Test
    void desactivarLibertaOLugarEUmaLicencaMenorNaoTiraNinguem() {
        limitar(null);
        var segredo = emparelhar();
        var sessao = entrar("admin", segredo);
        limitar(activos());
        assertThat(excedida()).isFalse();
        assertThat(pedir("GET", "/postos", admin, null).corpo().get("limite").asInt()).isEqualTo(activos());
        assertThat(emparelharCom(codigoDeEmparelhamento(admin)).codigo()).isEqualTo(LIMITE_DE_POSTOS);

        limitar(1);
        assertThat(excedida()).isTrue();
        assertThat(pedir("GET", "/sessao", sessao, null).estado()).isEqualTo(200);

        limitar(activos());
        assertThat(pedir("DELETE", "/postos/" + proprio(sessao) + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(emparelharCom(codigoDeEmparelhamento(admin)).estado()).isEqualTo(201);
    }

    /** A saída de quem perdeu o único computador. Sem a troca, cada recuperação somava um Posto acima da Licença. */
    @Test
    void aRecuperacaoComOLimiteCheioSubstituiOPostoUsadoHaMaisTempo() {
        limitar(null);
        for (var p : postos()) if (p.get("activo").asBoolean() && !p.get("esteProprio").asBoolean()) desactivar(p.get("id").asString());
        var parado = emparelhar();
        var idParado = proprio(entrar("admin", parado));
        relogio.agora = INICIO.plus(Duration.ofMinutes(5));
        var recente = emparelhar();
        var antes = activos();
        assertThat(antes).isEqualTo(3);
        limitar(antes);

        var resposta = recuperar(null, codigoDeRecuperacao());
        assertThat(resposta.statusCode()).isEqualTo(200);
        var novo = PostosDeTeste.novo(resposta);
        var sessao = entrar("admin", novo);
        assertThat(postosVistosDe(sessao)).filteredOn(p -> p.get("activo").asBoolean()).hasSize(antes).extracting(p -> p.get("id").asString()).doesNotContain(idParado).contains(proprio(sessao));
        assertThat(pedirDe(parado, "GET", "/sessao/operadores", null, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        assertThat(pedirDe(recente, "GET", "/sessao/operadores", null, null).estado()).isEqualTo(200);
        admin = entrar("admin");
    }

    @Test
    void aRecuperacaoNaoEmparelhaOutraVezAJanelaQueJaEUmPostoNemComOCodigoErrado() {
        limitar(null);
        var antes = activos();
        var errado = recuperar(null, "AAAA-AAAA-AAAA-AAAA-AAAA-AAAA");
        assertThat(errado.statusCode()).isEqualTo(403);
        assertThat(errado.headers().firstValue(PostosDeTeste.CABECALHO_NOVO)).isEmpty();
        var certo = recuperar(PostosDeTeste.principal(dados), codigoDeRecuperacao());
        assertThat(certo.statusCode()).isEqualTo(200);
        assertThat(certo.headers().firstValue(PostosDeTeste.CABECALHO_NOVO)).isEmpty();
        admin = entrar("admin");
        assertThat(activos()).isEqualTo(antes);

        // Um segredo que já não serve é como não ter nenhum.
        assertThat(recuperar("segredo-de-um-servidor-antigo", codigoDeRecuperacao()).headers().firstValue(PostosDeTeste.CABECALHO_NOVO)).isPresent();
        admin = entrar("admin");
        assertThat(activos()).isEqualTo(antes + 1);
    }

    private HttpResponse<byte[]> recuperar(String segredo, String codigo) {
        var r = enviar(segredo, "POST", "/recuperacao", null, Map.of("codigoRecuperacao", codigo, "nomeUtilizador", "admin", "palavraPasse", PALAVRA_PASSE));
        if (r.statusCode() == 200) RECUPERACAO.put(dados, JsonMapper.shared().readTree(new String(r.body(), StandardCharsets.UTF_8)).get("codigoRecuperacao").asString());
        return r;
    }

    private void limitar(Integer postos) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, INICIO.plus(Duration.ofDays(200)),
            c -> c.put("limites", com(Map.of(), "utilizadores", null, "postos", postos, "armazens", null)));
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    private R emparelharCom(String codigo) {
        return pedirDe(null, "POST", "/postos", null, Map.of("codigo", codigo, "nome", "Balcão " + unico()));
    }

    private void desactivar(String id) {
        assertThat(pedir("DELETE", "/postos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
    }

    private boolean excedida() {
        return pedir("GET", "/licenca", admin, null).corpo().get("excedida").asBoolean();
    }

    private List<JsonNode> postos() {
        return postosVistosDe(admin);
    }

    private List<JsonNode> postosVistosDe(String sessao) {
        return pedir("GET", "/postos", sessao, null).corpo().get("itens").valueStream().toList();
    }

    private String proprio(String sessao) {
        return postosVistosDe(sessao).stream().filter(p -> p.get("esteProprio").asBoolean()).findFirst().orElseThrow().get("id").asString();
    }

    private int activos() {
        return (int) postos().stream().filter(p -> p.get("activo").asBoolean()).count();
    }
}
