package mz.gestpro.copias;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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
    private static final Duration PRAZO = Duration.ofSeconds(3);
    /** No fio das cópias ninguém espera: um disco externo que adormeceu leva vários segundos a acordar. */
    private static final Duration PRAZO_LONGO = Duration.ofMinutes(2);
    private static final Duration ABANDONO = Duration.ofMinutes(15);

    /**
     * @param erro            nulo se está ligado e é o desta Instalação
     * @param registo         a cópia do Registo externo de séries. Vazio se não houver
     * @param registoIlegivel está lá e não se leu: por cima dele não se escreve
     */
    record Visto(ErroDeCopia erro, boolean noVolumeDosDados, Optional<byte[]> registo, boolean registoIlegivel, boolean respondeu) {}

    private static final Visto SEM_RESPOSTA = new Visto(ErroDeCopia.DESTINO_INACESSIVEL, false, Optional.empty(), true, false);

    private final Destino destino;
    private final Path dados;
    private final DiscoDoDestino disco;
    private final LeituraLimitada<Visto> leitura = new LeituraLimitada<>(this::olhar, SEM_RESPOSTA, PRAZO, ABANDONO, this::mudou);
    private final Semaphore mudancas = new Semaphore(1); // ao arrancar, uma vez, para apanhar o que faltar

    DestinoDasCopias(@Value("${gestpro.copias.destino:}") String pasta, @Value("${gestpro.dados}") String dados, IdentidadeDaInstalacao instalacao, DiscoDoDestino disco) {
        this.destino = pasta.isBlank() ? null : new Destino(Path.of(pasta).toAbsolutePath().normalize(), instalacao.id());
        this.dados = Path.of(dados);
        this.disco = disco;
    }

    Optional<Destino> actual() {
        return Optional.ofNullable(destino);
    }

    /**
     * Tudo o que se quer saber do destino sem lhe escrever. É por aqui que se olha para ele fora do fio das cópias: um disco
     * pendurado prendia o arranque, ou os pedidos todos. Só com destino configurado.
     */
    Visto ver() {
        return leitura.ler();
    }

    /** O mesmo, com tempo. Só nos fios das cópias. */
    Visto verComTempo() {
        return leitura.esperar(PRAZO_LONGO);
    }

    private Visto olhar() {
        disco.antesDeLer();
        // No mesmo volume dos dados, a avaria do disco leva as duas coisas.
        boolean mesmoVolume;
        try {
            mesmoVolume = Files.getFileStore(destino.raiz()).equals(Files.getFileStore(dados));
        } catch (IOException e) {
            mesmoVolume = false; // o destino não está lá, e isso diz-se de outra forma
        }
        try {
            destino.exigir();
            return new Visto(null, mesmoVolume, lerRegisto(), false, true);
        } catch (Falha e) {
            return new Visto(e.erro, mesmoVolume, Optional.empty(), true, true);
        } catch (IOException e) {
            return new Visto(null, mesmoVolume, Optional.empty(), true, true);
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
    public Leitura ler() {
        if (destino == null) return new Leitura(Estado.VISTO, Optional.empty());
        var visto = ver();
        return new Leitura(!visto.respondeu() ? Estado.SEM_RESPOSTA : visto.erro() != null ? Estado.AUSENTE : visto.registoIlegivel() ? Estado.ILEGIVEL : Estado.VISTO, visto.registo());
    }

    private Optional<byte[]> lerRegisto() throws IOException {
        var ficheiro = destino.pasta(Destino.REGISTO);
        if (Files.notExists(ficheiro)) return Optional.empty();
        if (Files.size(ficheiro) > MAIOR_REGISTO) return Optional.of(new byte[0]); // está lá, e não é um registo
        return Optional.of(Files.readAllBytes(ficheiro));
    }
}
