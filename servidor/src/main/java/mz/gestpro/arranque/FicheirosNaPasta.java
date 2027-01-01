package mz.gestpro.arranque;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.DELETE_ON_CLOSE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;
import java.util.regex.Pattern;
import mz.gestpro.contratos.Ficheiros;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link Ficheiros} do desktop: dentro da pasta de dados. Um de cada vez: o Windows recusa substituir um ficheiro que
 * outro pedido esteja a ler, e a licença lê-se em todos os pedidos.
 */
class FicheirosNaPasta implements Ficheiros {
    private static final Logger REGISTO = LoggerFactory.getLogger(FicheirosNaPasta.class);
    private static final Pattern SEGMENTO = Pattern.compile("[a-z0-9._-]+");
    // Em Windows estes nomes são dispositivos, com ou sem extensão. Recusam-se em todos os sistemas.
    private static final Pattern DISPOSITIVO = Pattern.compile("(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?");

    private static final String TEMPORARIOS = "temporarios";

    private final Path raiz;

    FicheirosNaPasta(Path raiz) {
        this.raiz = raiz;
    }

    @Override
    public synchronized Optional<byte[]> ler(String caminho) {
        try {
            return Optional.of(Files.readAllBytes(resolver(caminho)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void gravar(String caminho, byte[] conteudo) {
        var destino = resolver(caminho);
        try {
            criarPasta(destino.getParent());
            substituir(destino, conteudo);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void apagar(String caminho) {
        var destino = resolver(caminho);
        try {
            if (Files.deleteIfExists(destino)) sincronizar(destino.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public FileChannel temporario() throws IOException {
        var pasta = raiz.resolve(TEMPORARIOS);
        criarPasta(pasta);
        var ficheiro = Permissoes.criarTemporario(pasta);
        try {
            return FileChannel.open(ficheiro, READ, WRITE, DELETE_ON_CLOSE);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(ficheiro);
            throw e;
        }
    }

    /** Os que um corte de energia deixou. Só no arranque, quando ainda ninguém os usa. */
    void limparTemporarios() {
        var pasta = raiz.resolve(TEMPORARIOS);
        if (!Files.isDirectory(pasta, NOFOLLOW_LINKS)) return;
        try (var esquecidos = Files.newDirectoryStream(pasta)) {
            for (var f : esquecidos) Files.deleteIfExists(f);
        } catch (IOException | DirectoryIteratorException e) {
            REGISTO.warn("Não foi possível apagar os temporários que ficaram de antes", e);
        }
    }

    @Override
    public long espacoLivre() {
        try {
            return Files.getFileStore(raiz).getUsableSpace();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Quem lê vê o conteúdo anterior ou o novo, nunca parte; e o novo sobrevive a um corte de energia. */
    static void substituir(Path destino, byte[] conteudo) throws IOException {
        substituir(destino, conteudo, temporario -> Files.move(temporario, destino, ATOMIC_MOVE, REPLACE_EXISTING));
    }

    /** Insiste: em Windows, um antivírus pode ter o destino aberto por instantes. */
    static void substituir(Path destino, byte[] conteudo, Publicacao mover) throws IOException {
        publicar(destino, conteudo, temporario -> {
            for (int vez = 1; ; vez++) {
                try {
                    mover.de(temporario);
                    return;
                } catch (FileSystemException e) {
                    if (vez == 3) throw e;
                    esperar(vez * 50L, e);
                }
            }
        });
    }

    private static void esperar(long milissegundos, IOException falha) throws IOException {
        try {
            Thread.sleep(milissegundos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw falha;
        }
    }

    /** Como {@link #substituir}, mas nunca por cima: se o destino já existir, fica o que lá está. */
    static void criarSemSubstituir(Path destino, byte[] conteudo) throws IOException {
        publicar(destino, conteudo, temporario -> {
            try {
                Files.createLink(destino, temporario); // ao contrário de um «move», falha se o destino existir
            } catch (FileAlreadyExistsException e) {
                // Outro arranque criou-o primeiro.
            }
        });
    }

    interface Publicacao {
        void de(Path temporario) throws IOException;
    }

    private static void publicar(Path destino, byte[] conteudo, Publicacao publicacao) throws IOException {
        var temporario = Permissoes.criarTemporario(destino.getParent());
        try {
            try (var canal = FileChannel.open(temporario, WRITE)) {
                var resto = ByteBuffer.wrap(conteudo);
                while (resto.hasRemaining()) canal.write(resto);
                canal.force(true);
            }
            publicacao.de(temporario);
        } finally {
            Files.deleteIfExists(temporario);
        }
        sincronizar(destino.getParent());
    }

    /** Valida o caminho e recusa atravessar ligações simbólicas ou junções. */
    private Path resolver(String caminho) {
        var destino = raiz;
        for (var segmento : caminho.split("/", -1)) {
            if (!SEGMENTO.matcher(segmento).matches() || segmento.endsWith(".") || DISPOSITIVO.matcher(segmento).matches())
                throw new IllegalArgumentException("Caminho inválido: " + caminho);
            destino = destino.resolve(segmento);
        }
        var parte = raiz;
        for (var segmento : raiz.relativize(destino)) {
            parte = parte.resolve(segmento);
            try {
                var atributos = Files.readAttributes(parte, BasicFileAttributes.class, NOFOLLOW_LINKS);
                // isOther apanha as junções de Windows, que não contam como ligações simbólicas.
                if (atributos.isSymbolicLink() || atributos.isOther())
                    throw new FileSystemException(parte.toString(), null, "é uma ligação para outro sítio");
            } catch (NoSuchFileException e) {
                break;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return destino;
    }

    private void criarPasta(Path pasta) throws IOException {
        if (Files.isDirectory(pasta, NOFOLLOW_LINKS)) return;
        criarPasta(pasta.getParent());
        try {
            Permissoes.criarDirectorio(pasta);
        } catch (FileAlreadyExistsException e) {
            if (!Files.isDirectory(pasta, NOFOLLOW_LINKS)) throw e; // senão, outro pedido criou-a primeiro
        }
        sincronizar(pasta.getParent());
    }

    /** O nome novo só está em disco depois de sincronizar a pasta. Windows não o permite (nem precisa: NTFS regista-o). */
    private static void sincronizar(Path pasta) throws IOException {
        if (!Permissoes.posix(pasta)) return;
        try (var canal = FileChannel.open(pasta, READ)) {
            canal.force(true);
        }
    }
}
