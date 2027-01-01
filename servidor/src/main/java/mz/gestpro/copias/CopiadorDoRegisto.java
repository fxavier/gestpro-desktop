package mz.gestpro.copias;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.nucleo.RegistoParaCopiar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Leva o Registo externo de séries para o destino, num fio à parte, sempre que ele muda. Se o destino não estiver lá, fica
 * para a mudança seguinte, para quando ele responder ou para quando a {@link Vigia} o acordar: uma venda nunca espera por uma pen.
 */
@Component
class CopiadorDoRegisto implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(CopiadorDoRegisto.class);
    private static final Duration ABANDONO = Duration.ofMinutes(15);

    private final DestinoDasCopias destino;
    private final RegistoParaCopiar registo;
    private final DiscoDoDestino disco;
    private final Duration abandono;
    private Thread fio;
    /** Quando começou a escrita em curso; zero se não há nenhuma. */
    private volatile long aEscrever;
    private final List<Thread> presos = new ArrayList<>();
    private String ultimoAviso;
    /** Se este processo já lá escreveu alguma coisa. */
    private volatile boolean jaEscreveu;

    @Autowired
    CopiadorDoRegisto(DestinoDasCopias destino, RegistoParaCopiar registo, DiscoDoDestino disco) {
        this(destino, registo, disco, ABANDONO);
    }

    CopiadorDoRegisto(DestinoDasCopias destino, RegistoParaCopiar registo, DiscoDoDestino disco, Duration abandono) {
        this.destino = destino;
        this.registo = registo;
        this.disco = disco;
        this.abandono = abandono;
    }

    @Override
    public synchronized void start() {
        if (destino.actual().isEmpty()) return;
        fio = Thread.ofPlatform().name("copia-do-registo").daemon().start(this::correr);
    }

    /** Só este fio, enquanto for o actual: um que se abandonou não volta ao trabalho. */
    private void correr() {
        try {
            while (eOActual()) {
                destino.esperarMudanca();
                copiar(destino.actual().orElseThrow());
            }
        } catch (InterruptedException e) {
            // O servidor está a parar. O arranque seguinte copia o que faltar.
        }
    }

    private synchronized boolean eOActual() {
        return fio == Thread.currentThread();
    }

    /** Uma escrita que nunca volta não pode deixar de fora os registos seguintes, nem a comparação com o destino. */
    synchronized void acordar() {
        if (fio != null && aEscrever != 0 && System.nanoTime() - aEscrever >= abandono.multipliedBy(vivos() + 1L).toNanos() && presos.size() < Vigia.MAIS_PRESOS) {
            LOG.warn("A cópia do Registo externo de séries para o destino não acaba. Começa-se outra.");
            fio.interrupt();
            presos.add(fio);
            aEscrever = 0;
            start();
        }
        destino.mudou();
    }

    private int vivos() {
        presos.removeIf(f -> !f.isAlive());
        return presos.size();
    }

    private void copiar(Destino onde) {
        try {
            var visto = destino.verComTempo();
            if (visto.erro() != null) throw new Falha(visto.erro());
            if (visto.registoIlegivel()) throw new IOException("ilegível");
            var novo = registo.paraODestino(visto.registo());
            var ficheiro = onde.pasta(Destino.REGISTO);
            if (novo.isPresent()) {
                aEscrever = System.nanoTime() | 1;
                disco.<RuntimeException>gravar(ficheiro, saida -> saida.write(novo.get()));
            } else if (!jaEscreveu && visto.registo().isPresent()) {
                // Já está igual, ou não se lhe pode tocar: só a data muda. É por ela que quem instala sabe que o serviço escreve aqui.
                aEscrever = System.nanoTime() | 1;
                renovarData(ficheiro);
            } else return;
            jaEscreveu = true;
            ultimoAviso = null;
        } catch (Falha | IOException | RuntimeException e) {
            var porque = e instanceof Falha f ? f.erro.name() : e.getClass().getName();
            if (!porque.equals(ultimoAviso)) LOG.warn("O Registo externo de séries não se copiou para o destino: {}", porque);
            ultimoAviso = porque; // uma pen fora de casa dizia o mesmo de 15 em 15 minutos
        } finally {
            if (eOActual()) aEscrever = 0;
        }
    }

    private void renovarData(Path ficheiro) throws Falha {
        try {
            disco.renovarData(ficheiro);
        } catch (IOException e) {
            throw new Falha(ErroDeCopia.DESTINO_INACESSIVEL);
        }
    }

    @Override
    public synchronized void stop() {
        var actual = fio;
        fio = null;
        if (actual != null) actual.interrupt();
    }

    @Override
    public synchronized boolean isRunning() {
        return fio != null;
    }
}
