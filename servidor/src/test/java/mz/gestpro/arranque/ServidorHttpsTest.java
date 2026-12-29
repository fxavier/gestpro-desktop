package mz.gestpro.arranque;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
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
    @Value("${server.tomcat.max-connections}") int maximoDeLigacoes;
    @Autowired Ficheiros ficheiros;
    @Autowired IdentidadeDaInstalacao identidade;

    @Test
    void respondeComOCertificadoDaInstalacaoEmTls12E13() throws Exception {
        for (var protocolo : new String[] {"TLSv1.2", "TLSv1.3"})
            assertThat(ClienteFixado.pedir(dados, porto, "/api/v1/saude", protocolo).statusCode()).isEqualTo(200);
    }

    @Test
    void semTlsNaoHaSaude() throws Exception {
        try (var cliente = HttpClient.newHttpClient()) {
            var resposta = cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porto + "/api/v1/saude")).build(), BodyHandlers.ofString());
            assertThat(resposta.statusCode()).isEqualTo(400);
            assertThat(resposta.body()).contains("requires TLS").doesNotContain("baseDados");
        }
    }

    /** Uma máquina da rede, sem sessão, que começa pedidos e nunca os acaba não pode parar os Postos. */
    @Test
    void ligacoesParadasAMeioDoPedidoNaoParamOServidor() throws Exception {
        // Sem este limite, milhares delas esgotavam a memória e o servidor morria de vez.
        assertThat(maximoDeLigacoes).isEqualTo(1000);
        var paradas = new ArrayList<Socket>();
        try (var cliente = ClienteFixado.cliente(dados)) {
            var fabrica = cliente.sslContext().getSocketFactory();
            for (int i = 0; i < 250; i++) {
                var ligacao = fabrica.createSocket("127.0.0.1", porto);
                paradas.add(ligacao);
                ligacao.setSoTimeout(5000);
                ligacao.getOutputStream().write(("POST /api/v1/sessao HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                    + "Content-Length: 1000\r\n\r\n{").getBytes(StandardCharsets.US_ASCII));
            }
            assertThat(cliente.send(HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1/saude")).timeout(Duration.ofSeconds(10)).build(),
                BodyHandlers.ofString()).statusCode()).isEqualTo(200);
        } finally {
            for (var ligacao : paradas) ligacao.close();
        }
    }

    @Test
    void usaOsFicheirosEAIdentidadeDaPastaDeDados() {
        ficheiros.gravar("prova", new byte[] {1});
        assertThat(Path.of(dados, "prova")).hasBinaryContent(new byte[] {1});
        assertThat(identidade.chavePublica()).isEqualTo(new ChaveDaInstalacao(Path.of(dados)).chavePublica());
    }
}
