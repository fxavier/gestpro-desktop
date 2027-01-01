package mz.gestpro.copias;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Escreve no destino: um disco ou uma pen, que se enche e que sai a meio. Os testes fazem-no falhar. */
@Component
class DiscoDoDestino {
    interface Conteudo<E extends Exception> {
        void para(OutputStream ficheiro) throws IOException, ErroDeCopia.Falha, E;
    }

    /** Os testes penduram-no aqui. */
    void antesDeLer() {}

    OutputStream abrir(Path ficheiro) throws IOException {
        return Channels.newOutputStream(FileChannel.open(ficheiro, CREATE, WRITE, TRUNCATE_EXISTING));
    }

    long livre(Path pasta) throws IOException {
        return Files.getFileStore(pasta).getUsableSpace();
    }

    /** Só tem o nome final quando está completo e no disco. */
    <E extends Exception> void gravar(Path ficheiro, Conteudo<E> conteudo) throws IOException, ErroDeCopia.Falha, E {
        // Um nome por tentativa: a que ficou presa num disco, se acordar, não mexe na seguinte.
        var parte = ficheiro.resolveSibling(ficheiro.getFileName() + "." + UUID.randomUUID() + Destino.PARTE);
        try {
            try (var saida = abrir(parte)) {
                conteudo.para(saida);
            }
            sincronizar(parte);
            Files.move(parte, ficheiro, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(parte);
        }
    }

    /** Sem mexer no conteúdo. Falha onde não se pode escrever. */
    void renovarData(Path ficheiro) throws IOException {
        Files.setLastModifiedTime(ficheiro, FileTime.fromMillis(System.currentTimeMillis()));
    }

    static void sincronizar(Path caminho) throws IOException {
        var pasta = Files.isDirectory(caminho);
        // Windows não abre pastas (nem precisa: o NTFS regista os nomes).
        if (pasta && !caminho.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
        try (var canal = FileChannel.open(caminho, pasta ? READ : WRITE)) {
            canal.force(true);
        }
    }

    /** Sem seguir ligações. */
    static void apagarPasta(Path pasta) throws IOException {
        if (Files.notExists(pasta)) return;
        Files.walkFileTree(pasta, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path p, IOException e) throws IOException {
                if (e != null) throw e;
                Files.delete(p);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
