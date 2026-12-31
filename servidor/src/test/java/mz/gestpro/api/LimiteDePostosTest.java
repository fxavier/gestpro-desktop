package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.PostosDeTeste;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Cada teste importa uma Revisão com o limite de que precisa: o último a correr não pode estragar o seguinte. */
@TestPropertySource(properties = "teste.contexto=limite-de-postos")
class LimiteDePostosTest extends CenarioDaApi {
    private static int revisao = 1;

    @Autowired DSLContext bd;
    @Autowired PlatformTransactionManager gestor;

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

        var nomeDoParado = postos().stream().filter(p -> p.get("id").asString().equals(idParado)).findFirst().orElseThrow().get("nome").asString();
        var novo = PostosDeTeste.novoSegredo();
        var resposta = recuperar(novo, codigoDeRecuperacao());
        assertThat(resposta.estado()).isEqualTo(200);
        assertThat(resposta.texto("postoSubstituido")).isEqualTo(nomeDoParado);
        var sessao = entrar("admin", novo);
        assertThat(postosVistosDe(sessao)).filteredOn(p -> p.get("activo").asBoolean()).hasSize(antes).extracting(p -> p.get("id").asString()).doesNotContain(idParado).contains(proprio(sessao));
        assertThat(pedirDe(parado, "GET", "/sessao/operadores", null, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        assertThat(bd.fetch("SELECT u.nome_utilizador FROM registo_auditoria r JOIN utilizador u ON u.id = r.autor WHERE r.entidade = 'posto' AND r.operacao = 'DESACTIVAR' AND r.entidade_id = ?", idParado)
            .getValues(0, String.class)).as("a Auditoria diz que Posto saiu e quem recuperou").containsExactly("admin");
        assertThat(pedirDe(recente, "GET", "/sessao/operadores", null, null).estado()).isEqualTo(200);
        admin = entrar("admin");
    }

    @Test
    void aRecuperacaoNaoEmparelhaOutraVezAJanelaQueJaEUmPostoNemComOCodigoErrado() {
        limitar(null);
        var antes = activos();
        var segredo = PostosDeTeste.novoSegredo();
        assertThat(recuperar(segredo, "AAAA-AAAA-AAAA-AAAA-AAAA-AAAA").codigo()).isEqualTo(CODIGO_RECUPERACAO_INVALIDO);
        assertThat(pedirDe(segredo, "GET", "/sessao/operadores", null, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        assertThat(recuperar(PostosDeTeste.principal(dados), codigoDeRecuperacao()).estado()).isEqualTo(200);
        admin = entrar("admin");
        assertThat(activos()).isEqualTo(antes);
    }

    /** A resposta perdeu-se depois do COMMIT: o código já mudou, mas entra-se com a palavra-passe nova. */
    @Test
    void umaRecuperacaoRepetidaNaoTrancaNinguemForaNemCriaOutroPosto() {
        limitar(null);
        var antes = activos();
        var segredo = PostosDeTeste.novoSegredo();
        var usado = codigoDeRecuperacao();
        var r = recuperar(segredo, usado);
        assertThat(r.estado()).isEqualTo(200);
        assertThat(r.corpo().has("postoSubstituido")).as("havia lugar").isFalse();
        assertThat(recuperar(segredo, usado).codigo()).isEqualTo(CODIGO_RECUPERACAO_INVALIDO);
        entrar("admin", segredo);
        assertThat(recuperar(segredo, codigoDeRecuperacao()).estado()).isEqualTo(200);
        admin = entrar("admin");
        assertThat(activos()).isEqualTo(antes + 1);
    }

    /** A recuperação e uma entrada no Posto que ela substitui, paradas as duas à porta dele. */
    @Test
    void recuperarEEntrarNoPostoSubstituidoNaoDaoImpasse() throws Exception {
        limitar(null);
        for (var p : postos()) if (p.get("activo").asBoolean() && !p.get("esteProprio").asBoolean()) desactivar(p.get("id").asString());
        var pessoa = "u" + unico();
        assertThat(pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", pessoa, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR"))).estado()).isEqualTo(201);
        relogio.agora = INICIO.plus(Duration.ofMinutes(20));
        var parado = emparelhar();
        relogio.agora = relogio.agora.plusSeconds(30);
        var posto = UUID.fromString(proprio(entrar("admin", parado)));
        // O principal já se grava como usado depois; o parado ainda não, por ter sido há menos de um minuto.
        relogio.agora = relogio.agora.plusSeconds(35);
        limitar(activos());

        var trancado = new CountDownLatch(1);
        var largar = new CountDownLatch(1);
        try (var fios = Executors.newFixedThreadPool(3)) {
            var tranca = fios.submit(() -> new TransactionTemplate(gestor).executeWithoutResult(t -> {
                bd.fetch("SELECT 1 FROM posto WHERE id = ? FOR UPDATE", posto);
                trancado.countDown();
                esperar(largar);
            }));
            esperar(trancado);
            var entrada = fios.submit(() -> pedirDe(parado, "POST", "/sessao", null, Map.of("nomeUtilizador", pessoa, "palavraPasse", PALAVRA_PASSE)));
            esperarPorTrancas(1);
            var recuperacao = fios.submit(() -> recuperar(PostosDeTeste.novoSegredo(), codigoDeRecuperacao()));
            esperarPorTrancas(2);
            largar.countDown();
            tranca.get();
            assertThat(List.of(entrada.get().estado(), recuperacao.get().estado())).containsExactly(201, 200);
        } finally {
            largar.countDown();
        }
        assertThat(pedirDe(parado, "GET", "/sessao/operadores", null, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        admin = entrar("admin");
    }

    private void esperarPorTrancas(int quantas) throws InterruptedException {
        for (var i = 0; i < 1000; i++) {
            if (bd.fetchSingle("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").get(0, int.class) >= quantas) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Ninguém ficou à espera de uma tranca");
    }

    private static void esperar(CountDownLatch sinal) {
        try {
            assertThat(sinal.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void limitar(Integer postos) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, INICIO.plus(Duration.ofDays(200)),
            c -> c.put("limites", com(Map.of(), "utilizadores", null, "postos", postos, "armazens", null)));
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    private R emparelharCom(String codigo) {
        return pedirDe(PostosDeTeste.novoSegredo(), "POST", "/postos", null, Map.of("codigo", codigo, "nome", "Balcão " + unico()));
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
