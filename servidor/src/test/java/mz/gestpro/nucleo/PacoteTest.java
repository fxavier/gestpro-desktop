package mz.gestpro.nucleo;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PacoteTest {
    @Test
    void soAMarcaInteiraFazUmPacoteDeTeste() throws IOException {
        assertThat(ler("build.version=0.1.0\nbuild.teste=true\n").deTeste()).isTrue();
        assertThat(ler("build.version=0.1.0\n").deTeste()).isFalse();
        assertThat(ler("build.teste=false\n").deTeste()).isFalse();
    }

    private static Pacote ler(String ficheiro) throws IOException {
        return Pacote.ler(new ByteArrayInputStream(ficheiro.getBytes(StandardCharsets.UTF_8)));
    }
}
