package mz.gestpro.contratos;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.DelegatingServletOutputStream;
import org.springframework.mock.web.MockHttpServletResponse;

class DescargaTest {
    @TempDir Path pasta;
    FileChannel temporario;

    @BeforeEach
    void abrir() throws IOException {
        temporario = FileChannel.open(pasta.resolve("t"), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private final Ficheiros ficheiros = new Ficheiros() {
        @Override
        public Optional<byte[]> ler(String caminho) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void gravar(String caminho, byte[] conteudo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void apagar(String caminho) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileChannel temporario() {
            return temporario;
        }
    };

    @Test
    void soEnviaDepoisDeCompostoEFechaOTemporario() throws IOException {
        var resposta = new MockHttpServletResponse();
        Descarga.enviarDepoisDeComposto(resposta, ficheiros, "text/csv", "a.csv", s -> {
            s.write("olá".getBytes(UTF_8));
            assertThat(resposta.getContentAsByteArray()).isEmpty();
        });
        assertThat(resposta.getContentAsByteArray()).isEqualTo("olá".getBytes(UTF_8));
        assertThat(resposta.containsHeader("Content-Length")).as("quem recebe dava o ficheiro por completo antes de o pedido acabar").isFalse();
        assertThat(temporario.isOpen()).isFalse();
    }

    /** Sem o tamanho, só o fim do corpo diz a quem recebe se está inteiro: por isso é um Tomcat verdadeiro. */
    @Test
    void porHttpOCorpoChegaInteiro() throws Exception {
        var inteiro = "linha\n".repeat(200_000).getBytes(UTF_8);
        var r = descarregar(inteiro, Integer.MAX_VALUE);
        assertThat(r.headers().firstValue("Content-Length")).isEmpty();
        assertThat(r.body()).isEqualTo(inteiro);
    }

    @Test
    void porHttpUmCorteAMeioVeSeComoCorte() {
        var inteiro = "linha\n".repeat(200_000).getBytes(UTF_8);
        assertThatThrownBy(() -> descarregar(inteiro, 300_000)).isInstanceOf(IOException.class);
        assertThat(estadoRecebido).as("o 200 já tinha saído").hasValue(200);
        assertThat(temporario.isOpen()).isFalse();
    }

    private final AtomicInteger estadoRecebido = new AtomicInteger();

    /** Depois de enviados {@code ate} octetos, o temporário deixa de se poder ler. */
    private HttpResponse<byte[]> descarregar(byte[] corpo, int ate) throws Exception {
        var tomcat = new Tomcat();
        tomcat.setBaseDir(pasta.toString());
        tomcat.setPort(0);
        var contexto = tomcat.addContext("", null);
        Tomcat.addServlet(contexto, "descarga", new HttpServlet() {
            private static final long serialVersionUID = 1;

            @Override
            protected void doGet(HttpServletRequest pedido, HttpServletResponse resposta) throws IOException {
                Descarga.enviarDepoisDeComposto(new HttpServletResponseWrapper(resposta) {
                    @Override
                    public ServletOutputStream getOutputStream() throws IOException {
                        var saida = super.getOutputStream();
                        return new DelegatingServletOutputStream(new OutputStream() {
                            private int enviados;

                            @Override
                            public void write(int b) throws IOException {
                                write(new byte[] {(byte) b}, 0, 1);
                            }

                            @Override
                            public void write(byte[] b, int de, int quantos) throws IOException {
                                saida.write(b, de, quantos);
                                enviados += quantos;
                                if (enviados >= ate) temporario.close();
                            }
                        });
                    }
                }, ficheiros, "text/csv", "a.csv", s -> s.write(corpo));
            }
        }).addMapping("/");
        tomcat.start();
        try (var cliente = HttpClient.newHttpClient()) {
            var pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + tomcat.getConnector().getLocalPort() + "/")).version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(30)).build();
            return cliente.send(pedido, r -> {
                estadoRecebido.set(r.statusCode());
                return BodyHandlers.ofByteArray().apply(r);
            });
        } finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }

    @Test
    void fechaOTemporarioSeAComposicaoFalhar() {
        var resposta = new MockHttpServletResponse();
        assertThatThrownBy(() -> Descarga.enviarDepoisDeComposto(resposta, ficheiros, "text/csv", "a.csv", s -> {
            throw new IllegalStateException("avaria");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(temporario.isOpen()).isFalse();
        assertThat(resposta.getHeaderNames()).as("para a resposta de erro").isEmpty();
    }

    @Test
    void fechaOTemporarioSeQuemRecebeDesistir() {
        var resposta = new MockHttpServletResponse() {
            @Override
            public ServletOutputStream getOutputStream() {
                return new DelegatingServletOutputStream(new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        setCommitted(true);
                        throw new IOException("Broken pipe");
                    }
                });
            }
        };
        assertThatThrownBy(() -> Descarga.enviarDepoisDeComposto(resposta, ficheiros, "text/csv", "a.csv", s -> s.write(1))).isInstanceOf(IOException.class);
        assertThat(temporario.isOpen()).isFalse();
    }
}
