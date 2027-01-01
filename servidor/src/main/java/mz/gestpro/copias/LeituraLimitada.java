package mz.gestpro.copias;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Lê de um disco que pode nunca responder. Quem pede espera pouco; a leitura fica num fio seu, uma de cada vez, e quem
 * chegar a meio partilha-a. Uma que nunca volte acaba por se abandonar, para uma pen trocada voltar a ver-se.
 */
final class LeituraLimitada<T> {
    private record Leitura<T>(FutureTask<T> tarefa, Thread fio, long desde, AtomicBoolean decidiuSeSemEla) {
        Duration idade() {
            return Duration.ofNanos(System.nanoTime() - desde);
        }
    }

    private final Supplier<T> ler;
    private final T semResposta;
    private final Duration prazo;
    private final Duration abandono;
    private final Runnable aoVoltar;
    private Leitura<T> actual;
    private int abandonadas;

    /**
     * @param semResposta o que se devolve passado o {@code prazo}
     * @param abandono    ao fim de quanto se tenta outra; o dobro à segunda, o triplo à terceira: cada uma prende um fio
     * @param aoVoltar    corre quando acaba uma leitura sem a qual alguém já decidiu
     */
    LeituraLimitada(Supplier<T> ler, T semResposta, Duration prazo, Duration abandono, Runnable aoVoltar) {
        this.ler = ler;
        this.semResposta = semResposta;
        this.prazo = prazo;
        this.abandono = abandono;
        this.aoVoltar = aoVoltar;
    }

    /** Se não houver resposta a tempo, decide-se sem ela, e {@code aoVoltar} corre quando ela chegar. */
    T ler() {
        return ler(prazo, true);
    }

    /** Para quem pode esperar. Não pede aviso: há-de voltar a perguntar, e um disco lento punha-o a ler sem parar. */
    T esperar(Duration prazo) {
        return ler(prazo, false);
    }

    private T ler(Duration prazo, boolean avisar) {
        var leitura = actual();
        try {
            return leitura.tarefa.get(Math.max(0, prazo.minus(leitura.idade()).toNanos()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            return avisar ? semEla(leitura) : semResposta;
        } catch (ExecutionException e) {
            return semResposta;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return semResposta;
        }
    }

    /** Pode ter acabado agora mesmo: ou se aproveita, ou fica marcado antes de o fio dela ver se há quem avisar. */
    private synchronized T semEla(Leitura<T> leitura) {
        if (leitura.tarefa.state() == Future.State.SUCCESS) return leitura.tarefa.resultNow();
        leitura.decidiuSeSemEla.set(true);
        return semResposta;
    }

    private synchronized Leitura<T> actual() {
        if (actual != null && !actual.tarefa.isDone()) {
            if (actual.idade().compareTo(abandono.multipliedBy(abandonadas + 1L)) < 0) return actual;
            actual.fio.interrupt();
            abandonadas++;
        }
        var tarefa = new FutureTask<>(ler::get);
        var semEla = new AtomicBoolean();
        var fio = Thread.ofPlatform().name("leitura-do-destino").daemon().unstarted(() -> {
            tarefa.run();
            if (respondeu(tarefa, semEla)) aoVoltar.run();
        });
        actual = new Leitura<>(tarefa, fio, System.nanoTime(), semEla);
        fio.start();
        return actual;
    }

    private synchronized boolean respondeu(FutureTask<T> tarefa, AtomicBoolean semEla) {
        if (actual.tarefa == tarefa) abandonadas = 0;
        return semEla.get();
    }
}
