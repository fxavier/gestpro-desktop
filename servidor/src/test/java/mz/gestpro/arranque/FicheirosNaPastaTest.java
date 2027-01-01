package mz.gestpro.arranque;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FicheirosNaPastaTest {
    @TempDir Path temp;
    Path raiz;
    FicheirosNaPasta ficheiros;

    @BeforeEach
    void abrir() {
        raiz = PastaDeDados.abrir(temp.resolve("dados")).caminho();
        ficheiros = new FicheirosNaPasta(raiz);
    }

    @Test
    void gravaLeSubstituiEApaga() {
        assertThat(ficheiros.ler("licenciamento/licenca.jws")).isEmpty();
        ficheiros.gravar("licenciamento/licenca.jws", "um".getBytes(UTF_8));
        ficheiros.gravar("licenciamento/licenca.jws", "dois".getBytes(UTF_8));
        assertThat(ficheiros.ler("licenciamento/licenca.jws")).hasValue("dois".getBytes(UTF_8));
        assertThat(raiz.resolve("licenciamento").toFile().list()).containsExactly("licenca.jws");
        ficheiros.apagar("licenciamento/licenca.jws");
        ficheiros.apagar("licenciamento/licenca.jws");
        assertThat(ficheiros.ler("licenciamento/licenca.jws")).isEmpty();
    }

    /** Em Windows, um antivírus pode ter o ficheiro aberto por instantes. */
    @Test
    void substituirInsisteQuandoOFicheiroEstaPreso() throws IOException {
        var destino = raiz.resolve("a");
        FicheirosNaPasta.substituir(destino, "um".getBytes(UTF_8));
        var vezes = new AtomicInteger();
        FicheirosNaPasta.substituir(destino, "dois".getBytes(UTF_8), temporario -> {
            if (vezes.incrementAndGet() < 3) throw new AccessDeniedException(destino.toString());
            Files.move(temporario, destino, ATOMIC_MOVE, REPLACE_EXISTING);
        });
        assertThat(destino).hasContent("dois");
        assertThatThrownBy(() -> FicheirosNaPasta.substituir(destino, "nada".getBytes(UTF_8), temporario -> {
            throw new AccessDeniedException(destino.toString());
        })).isInstanceOf(AccessDeniedException.class);
        assertThat(destino).hasContent("dois");
        assertThat(raiz.toFile().list()).as("sem temporários esquecidos").containsExactly("a");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/", "/etc/passwd", "../fora", "a/../../fora", "a/..", ".", "a/./b", "a//b", "a/",
        "A", "a\\b", "c:x", "a b", "ficheiro.", "nul", "a/con.txt", "~a~"})
    void recusaCaminhosForaDoContrato(String caminho) {
        assertThatThrownBy(() -> ficheiros.ler(caminho)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ficheiros.gravar(caminho, new byte[1])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ficheiros.apagar(caminho)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void naoSegueUmaLigacaoSimbolicaParaFora() throws IOException {
        var fora = Files.createDirectory(temp.resolve("fora"));
        Files.writeString(fora.resolve("segredo"), "x");
        Files.createSymbolicLink(raiz.resolve("atalho"), fora);
        Files.createSymbolicLink(raiz.resolve("ficheiro"), fora.resolve("segredo"));
        for (var caminho : new String[] {"atalho/segredo", "atalho/novo", "ficheiro"}) {
            assertThatThrownBy(() -> ficheiros.ler(caminho)).isInstanceOf(UncheckedIOException.class);
            assertThatThrownBy(() -> ficheiros.gravar(caminho, new byte[1])).isInstanceOf(UncheckedIOException.class);
            assertThatThrownBy(() -> ficheiros.apagar(caminho)).isInstanceOf(UncheckedIOException.class);
        }
        assertThat(fora.resolve("segredo")).hasContent("x");
        assertThat(fora.resolve("novo")).doesNotExist();
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void naoSegueUmaJuncaoParaFora() throws Exception {
        var fora = Files.createDirectory(temp.resolve("fora"));
        var juncao = new ProcessBuilder("cmd", "/c", "mklink", "/J", raiz.resolve("juncao").toString(), fora.toString()).start();
        assertThat(juncao.waitFor()).isZero();
        assertThatThrownBy(() -> ficheiros.gravar("juncao/novo", new byte[1])).isInstanceOf(UncheckedIOException.class);
        assertThat(fora.resolve("novo")).doesNotExist();
    }

    @Test
    void umaFalhaDeEntradaESaidaEUncheckedIOException() {
        ficheiros.gravar("a", new byte[1]);
        assertThatThrownBy(() -> ficheiros.gravar("a/b", new byte[1])).isInstanceOf(UncheckedIOException.class);
        ficheiros.gravar("pasta/x", new byte[1]);
        assertThatThrownBy(() -> ficheiros.ler("pasta")).isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> ficheiros.gravar("pasta", new byte[1])).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void soAContaDoServidorLeOQueSeGrava() throws IOException {
        ficheiros.gravar("sub/a", new byte[1]);
        assertSoDoDono(raiz, "rwx------");
        assertSoDoDono(raiz.resolve("sub"), "rwx------");
        assertSoDoDono(raiz.resolve("sub/a"), "rw-------");
    }

    @Test
    void corrigeUmaPastaDeDadosDemasiadoAberta() throws IOException {
        var aberta = Files.createDirectory(temp.resolve("aberta"));
        if (posix(aberta)) Files.setPosixFilePermissions(aberta, PosixFilePermissions.fromString("rwxr-xr-x"));
        PastaDeDados.abrir(aberta);
        assertSoDoDono(aberta, "rwx------");
    }

    /** Uma pasta de outra conta não se pode corrigir: usa-se a raiz do sistema, que nunca é do utilizador. */
    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void recusaUmaPastaQueNaoConsegueProtegerEDizPorque() {
        // Como root conseguiria mudar as permissões de /usr.
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("user.name").equals("root"));
        assertThatThrownBy(() -> PastaDeDados.abrir(Path.of("/usr")))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("/usr").hasMessageContaining("conta do serviço");
    }

    static boolean posix(Path caminho) {
        return caminho.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    static void assertSoDoDono(Path caminho, String permissoes) throws IOException {
        if (posix(caminho)) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(caminho))).isEqualTo(permissoes);
        } else {
            var dono = Files.getOwner(caminho);
            assertThat(Files.getFileAttributeView(caminho, AclFileAttributeView.class).getAcl())
                .isNotEmpty().allSatisfy(e -> assertThat(e.principal()).isEqualTo(dono));
        }
    }

    @Test
    void umTemporarioEscreveSeLeSeEDesaparece() throws IOException {
        var pasta = raiz.resolve("temporarios");
        try (var um = ficheiros.temporario(); var outro = ficheiros.temporario()) {
            um.write(ByteBuffer.wrap("dados".getBytes(UTF_8)));
            assertThat(outro.size()).isZero();
            um.position(0);
            assertThat(Channels.newInputStream(um).readAllBytes()).isEqualTo("dados".getBytes(UTF_8));
            if (Permissoes.posix(pasta)) assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(pasta))).isEqualTo("rwx------");
        }
        assertThat(pasta).isEmptyDirectory();
    }

    /** Um corte de energia pode deixá-los, e têm dados do cliente. */
    @Test
    void oArranqueApagaOsTemporariosQueFicaram() throws IOException {
        new Instalacao().ficheiros(new PastaDeDados(raiz)); // sem pasta ainda
        ficheiros.temporario().close();
        Files.writeString(raiz.resolve("temporarios/~123~"), "dados");
        ficheiros.gravar("faturas/um.pdf", new byte[1]);
        new Instalacao().ficheiros(new PastaDeDados(raiz));
        assertThat(raiz.resolve("temporarios")).isEmptyDirectory();
        assertThat(ficheiros.ler("faturas/um.pdf")).isPresent();
    }
}
