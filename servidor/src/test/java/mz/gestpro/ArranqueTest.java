package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BaseDadosTeste.class)
class ArranqueTest {
    @LocalServerPort int porto;
    @Autowired Flyway flyway;

    @Test
    void numaBaseVaziaAplicaAsMigracoesERespondeQueEstaBem() throws Exception {
        var r = pedir("/api/v1/saude");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"baseDados\":\"OK\"");
        assertThat(flyway.info().applied()).isNotEmpty();
    }

    @Test
    void voltarAMigrarNaoAlteraNada() {
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void oRestoDaApiExigeSessao() throws Exception {
        assertThat(pedir("/api/v1/qualquer-coisa").statusCode()).isEqualTo(401);
    }

    private java.net.http.HttpResponse<String> pedir(String caminho) throws Exception {
        try (var cliente = HttpClient.newHttpClient()) {
            return cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porto + caminho)).build(), BodyHandlers.ofString());
        }
    }
}
