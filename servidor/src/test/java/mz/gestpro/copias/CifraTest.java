package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CifraTest {
    private static final KeyPair UM = Cifra.novoPar(), DOIS = Cifra.novoPar(), OUTRO = Cifra.novoPar();
    private static final byte[] CLARO = new byte[300_000];

    static {
        new Random(1).nextBytes(CLARO);
    }

    @Test
    void cadaDestinatarioAbreEMaisNinguem() throws Exception {
        var cifrado = cifrar();
        assertThat(abrir(cifrado, UM.getPrivate())).isEqualTo(CLARO);
        assertThat(abrir(cifrado, DOIS.getPrivate())).isEqualTo(CLARO);
        assertThatThrownBy(() -> abrir(cifrado, OUTRO.getPrivate())).isInstanceOf(Cifra.NaoAbre.class);
    }

    /** No conteúdo e na verificação final não abre. No cabeçalho há octetos que ninguém lê: ou não abre, ou sai o mesmo. */
    @Test
    void umOctetoTrocadoOuUmFicheiroCortadoNaoAbre() throws Exception {
        var cifrado = cifrar();
        for (int i : new int[] {1_500, 100_000, cifrado.length - 40, cifrado.length - 12}) {
            var alterado = cifrado.clone();
            alterado[i] ^= 1;
            assertThatThrownBy(() -> abrir(alterado, UM.getPrivate())).as("octeto %d", i).isInstanceOf(Cifra.NaoAbre.class);
        }
        for (int i = 0; i < 1_200; i += 11) {
            var alterado = cifrado.clone();
            alterado[i] ^= 1;
            try {
                assertThat(abrir(alterado, UM.getPrivate())).as("octeto %d", i).isEqualTo(CLARO);
            } catch (Cifra.NaoAbre e) {
                // Também serve.
            }
        }
        for (int fim : new int[] {0, 10, 150_000, cifrado.length - 30, cifrado.length - 5})
            assertThatThrownBy(() -> abrir(Arrays.copyOf(cifrado, fim), UM.getPrivate())).as("cortado em %d", fim).isInstanceOf(Cifra.NaoAbre.class);
    }

    @Test
    void aChaveSoSeAbreComOCodigo() throws Exception {
        var protegida = Cifra.proteger(UM.getPrivate(), "ABCDEFGH23456789");
        assertThat(Cifra.desproteger(protegida, "ABCDEFGH23456789")).isEqualTo(UM.getPrivate());
        assertThatThrownBy(() -> Cifra.desproteger(protegida, "ABCDEFGH23456788")).isInstanceOf(Cifra.NaoAbre.class);
        assertThatThrownBy(() -> Cifra.desproteger(protegida, "")).isInstanceOf(Cifra.NaoAbre.class);
    }

    /** Uma base de vários GB não pode caber na memória. Aqui passam 1,5 GB por um servidor de 512 MB. */
    @Test
    void cifraEAbreSemGuardarTudoEmMemoria() throws Exception {
        long tamanho = 3L * Runtime.getRuntime().maxMemory();
        try (var ligado = new java.io.PipedInputStream(1 << 20); var saida = new java.io.PipedOutputStream(ligado)) {
            var fio = Thread.ofVirtual().start(() -> {
                try (saida; var cms = Cifra.cifrar(saida, List.of(UM.getPublic()))) {
                    var bloco = new byte[1 << 20];
                    for (long i = 0; i < tamanho; i += bloco.length) cms.write(bloco);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            var total = new long[1];
            Cifra.decifrar(ligado, UM.getPrivate(), new OutputStream() {
                @Override
                public void write(int b) {
                    total[0]++;
                }

                @Override
                public void write(byte[] b, int de, int quantos) {
                    total[0] += quantos;
                }
            });
            fio.join();
            assertThat(total[0]).isGreaterThanOrEqualTo(tamanho);
        }
    }

    private static byte[] cifrar() throws Exception {
        var cifrado = new ByteArrayOutputStream();
        try (var cms = Cifra.cifrar(cifrado, List.of(UM.getPublic(), DOIS.getPublic()))) {
            cms.write(CLARO);
        }
        return cifrado.toByteArray();
    }

    private static byte[] abrir(byte[] cifrado, PrivateKey chave) throws Exception {
        var claro = new ByteArrayOutputStream();
        InputStream entrada = new ByteArrayInputStream(cifrado);
        Cifra.decifrar(entrada, chave, claro);
        return claro.toByteArray();
    }
}
