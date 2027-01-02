package mz.gestpro.arranque;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import mz.gestpro.BaseDadosTeste;
import mz.gestpro.TesteDoServidor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.test.context.ContextConfiguration;

/** A ligação à base passa por um retransmissor que o teste corta: a falha é real e o PostgreSQL não é tocado. */
@TesteDoServidor
@ContextConfiguration(initializers = {BaseDadosTeste.class, SaudeSemBaseDeDadosTest.PeloRetransmissor.class})
class SaudeSemBaseDeDadosTest {
    static Retransmissor retransmissor;

    @Order
    static class PeloRetransmissor implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext contexto) {
            var url = contexto.getEnvironment().getRequiredProperty("spring.datasource.url");
            var destino = URI.create(url.substring("jdbc:".length()));
            try {
                retransmissor = new Retransmissor(new InetSocketAddress(destino.getHost(), destino.getPort()));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            TestPropertyValues.of("spring.datasource.url=" + url.replace(destino.getAuthority(), "127.0.0.1:" + retransmissor.porta))
                .applyTo(contexto);
        }
    }

    @LocalServerPort int porto;
    @Value("${gestpro.dados}") String dados;

    @Test
    void distingueABaseDeDadosEmBaixoERecupera() throws Exception {
        assertSaude(200, "OK");
        assertThat(arranque()).startsWith("200");
        retransmissor.cortar();
        try {
            // Logo a seguir ao corte, com ligações que o conjunto ainda julga boas, e depois já sem nenhuma.
            for (int i = 0; i < 12; i++) assertThat(arranque()).isEqualTo("503 BASE_DADOS_INDISPONIVEL");
            assertSaude(503, "INDISPONIVEL");
        } finally {
            retransmissor.repor();
        }
        // A recuperação não é instantânea: o conjunto de ligações espaça as tentativas depois de uma falha.
        var prazo = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (ClienteFixado.pedir(dados, porto, "/api/v1/saude").statusCode() != 200 && System.nanoTime() < prazo) Thread.sleep(500);
        assertSaude(200, "OK");
    }

    private String arranque() throws Exception {
        var resposta = ClienteFixado.pedir(dados, porto, "/api/v1/arranque");
        var codigo = java.util.regex.Pattern.compile("\"codigo\":\"(\\w+)\"").matcher(resposta.body());
        return resposta.statusCode() + (codigo.find() ? " " + codigo.group(1) : "");
    }

    private void assertSaude(int estado, String baseDados) throws Exception {
        var resposta = ClienteFixado.pedir(dados, porto, "/api/v1/saude");
        assertThat(resposta.statusCode()).isEqualTo(estado);
        assertThat(resposta.body()).contains("\"servidor\":\"OK\"", "\"baseDados\":\"" + baseDados + "\"");
        // Sem base não se sabe, e a janela mantém o que mostrava. Sem Licença nem séries não é de ensaio.
        if (estado == 200) assertThat(resposta.body()).contains("\"ensaio\":false");
        else assertThat(resposta.body()).doesNotContain("ensaio");
    }

    static final class Retransmissor {
        final int porta;
        private final InetSocketAddress destino;
        private final List<Socket> ligacoes = new ArrayList<>();
        private ServerSocket escuta;

        Retransmissor(InetSocketAddress destino) throws IOException {
            this.destino = destino;
            this.porta = escutar(0);
        }

        void cortar() throws IOException {
            synchronized (ligacoes) {
                escuta.close();
                for (var ligacao : ligacoes) ligacao.close();
                ligacoes.clear();
            }
        }

        void repor() throws IOException {
            escutar(porta);
        }

        private int escutar(int pedida) throws IOException {
            var nova = new ServerSocket();
            nova.setReuseAddress(true);
            nova.bind(new InetSocketAddress("127.0.0.1", pedida));
            escuta = nova;
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    while (true) {
                        var entrada = nova.accept();
                        var saida = new Socket(destino.getHostString(), destino.getPort());
                        synchronized (ligacoes) {
                            // Aceite mesmo antes do corte: sem isto sobrevivia-lhe, e a base parecia de pé.
                            if (nova.isClosed()) {
                                entrada.close();
                                saida.close();
                                return;
                            }
                            ligacoes.add(entrada);
                            ligacoes.add(saida);
                        }
                        copiar(entrada, saida);
                        copiar(saida, entrada);
                    }
                } catch (IOException cortado) {
                    // Fim normal: o teste fechou a escuta.
                }
            });
            return nova.getLocalPort();
        }

        private static void copiar(Socket de, Socket para) {
            Thread.ofPlatform().daemon().start(() -> {
                try (de; para) {
                    de.getInputStream().transferTo(para.getOutputStream());
                } catch (IOException cortado) {
                    // Idem.
                }
            });
        }
    }
}
