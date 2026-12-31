package mz.gestpro.copias;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.nucleo.CopiaDoRegisto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** O destino configurado por quem administra o servidor, nunca pela janela. */
@Component
class DestinoDasCopias implements CopiaDoRegisto {
    /** Um registo de séries tem poucas linhas; o que lá esteja maior do que isto não é um. */
    private static final int MAIOR_REGISTO = 1 << 20;

    private final Destino destino;
    private final Path dados;
    private final Semaphore mudancas = new Semaphore(1); // ao arrancar, uma vez, para apanhar o que faltar

    DestinoDasCopias(@Value("${gestpro.copias.destino:}") String pasta, @Value("${gestpro.dados}") String dados, IdentidadeDaInstalacao instalacao) {
        this.destino = pasta.isBlank() ? null : new Destino(Path.of(pasta).toAbsolutePath().normalize(), instalacao.id());
        this.dados = Path.of(dados);
    }

    Optional<Destino> actual() {
        return Optional.ofNullable(destino);
    }

    /** No mesmo volume dos dados, a avaria do disco leva as duas coisas. */
    boolean noVolumeDosDados() {
        try {
            return destino != null && Files.getFileStore(destino.raiz()).equals(Files.getFileStore(dados));
        } catch (IOException e) {
            return false; // o destino não está lá, e isso diz-se de outra forma
        }
    }

    @Override
    public void mudou() {
        mudancas.release();
    }

    void esperarMudanca() throws InterruptedException {
        mudancas.acquire();
        mudancas.drainPermits();
    }

    @Override
    public Optional<byte[]> ler() {
        if (destino == null) return Optional.empty();
        try {
            destino.exigir();
            return lerRegisto();
        } catch (Falha | IOException e) {
            return Optional.empty();
        }
    }

    /** Aqui um erro não é o mesmo que não haver: por cima do que não se conseguiu ler não se escreve. */
    Optional<byte[]> lerRegisto() throws IOException {
        var ficheiro = destino.pasta(Destino.REGISTO);
        if (Files.notExists(ficheiro) || Files.size(ficheiro) > MAIOR_REGISTO) return Optional.empty();
        return Optional.of(Files.readAllBytes(ficheiro));
    }
}
