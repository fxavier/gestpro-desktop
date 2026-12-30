package mz.gestpro.nucleo.contabilidade;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.arranque.ClienteFixado;
import mz.gestpro.contratos.Ficheiros;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Consulta a API por HTTPS como administrador, que se cria se a base ainda não o tiver. */
final class ApiDeTeste implements AutoCloseable {
    private static final String PALAVRA_PASSE = "palavra-passe boa";

    private final HttpClient cliente;
    private final String raiz, dados;
    private final String testemunho;

    ApiDeTeste(String dados, int porto, Ficheiros ficheiros) throws Exception {
        cliente = ClienteFixado.cliente(dados);
        this.dados = dados;
        raiz = "https://localhost:" + porto + "/api/v1";
        if (corpo(enviar("GET", "/arranque", null, null)).get("faltaAdministrador").asBoolean()) {
            PostosDeTeste.principal(dados, PostosDeTeste.novoSegredo());
            enviar("POST", "/arranque/administrador", null, Map.of("codigoArranque", new String(ficheiros.ler("arranque/codigo-administrador.txt").orElseThrow(), StandardCharsets.UTF_8),
                "nomeUtilizador", "admin", "nome", "Ana", "palavraPasse", PALAVRA_PASSE));
        }
        testemunho = corpo(enviar("POST", "/sessao", null, Map.of("nomeUtilizador", "admin", "palavraPasse", PALAVRA_PASSE))).get("testemunho").asString();
    }

    JsonNode consultar(String caminho) throws Exception {
        return corpo(enviar("GET", caminho, testemunho, null));
    }

    private static JsonNode corpo(HttpResponse<String> resposta) {
        return JsonMapper.shared().readTree(resposta.body());
    }

    private HttpResponse<String> enviar(String metodo, String caminho, String testemunho, Object corpo) throws Exception {
        var pedido = HttpRequest.newBuilder(URI.create(raiz + caminho)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
            .method(metodo, corpo == null ? BodyPublishers.noBody() : BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(corpo)));
        if (testemunho != null) pedido.header("Authorization", "Bearer " + testemunho);
        var segredo = PostosDeTeste.principal(dados);
        if (segredo != null) pedido.header(PostosDeTeste.CABECALHO, segredo);
        return cliente.send(pedido.build(), BodyHandlers.ofString());
    }

    @Override
    public void close() {
        cliente.close();
    }
}
