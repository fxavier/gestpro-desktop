package mz.gestpro.arranque;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;

@TesteDoServidor
class ServidorHttpsTest {
    @LocalServerPort int porto;
    @Value("${gestpro.dados}") String dados;
    @Autowired Ficheiros ficheiros;
    @Autowired IdentidadeDaInstalacao identidade;

    @Test
    void respondeComOCertificadoDaInstalacaoEmTls12E13() throws Exception {
        for (var protocolo : new String[] {"TLSv1.2", "TLSv1.3"})
            assertThat(ClienteFixado.pedir(dados, porto, "/api/v1/saude", protocolo).statusCode()).isEqualTo(200);
    }

    @Test
    void semTlsNaoHaSaude() {
        try (var cliente = HttpClient.newHttpClient()) {
            var resposta = cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porto + "/api/v1/saude")).build(), BodyHandlers.ofString());
            assertThat(resposta.statusCode()).isEqualTo(400);
        } catch (IOException | InterruptedException recusado) {
            // Fechar a ligação sem responder também serve.
        }
    }

    @Test
    void usaOsFicheirosEAIdentidadeDaPastaDeDados() {
        ficheiros.gravar("prova", new byte[] {1});
        assertThat(Path.of(dados, "prova")).hasBinaryContent(new byte[] {1});
        assertThat(identidade.chavePublica()).isEqualTo(new ChaveDaInstalacao(Path.of(dados)).chavePublica());
    }
}
