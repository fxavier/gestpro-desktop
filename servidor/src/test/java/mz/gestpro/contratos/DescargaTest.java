package mz.gestpro.contratos;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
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
        assertThat(resposta.getContentLengthLong()).isEqualTo(4);
        assertThat(temporario.isOpen()).isFalse();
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
                return new DelegatingServletOutputStream(new java.io.OutputStream() {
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
