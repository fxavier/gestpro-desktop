package mz.gestpro.copias;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Lê de um disco que pode nunca responder. Quem pede espera pouco; a leitura fica num fio seu, uma de cada vez, e quem
 * chegar a meio partilha-a. Uma que nunca volte acaba por se abandonar, para uma pen trocada voltar a ver-se.
 */
final class LeituraLimitada<T> {
    private record Leitura<T>(FutureTask<T> tarefa, Thread fio, long desde) {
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
     * @param aoVoltar    corre quando uma leitura acaba depois do prazo: há quem tenha decidido sem ela
     */
    LeituraLimitada(Supplier<T> ler, T semResposta, Duration prazo, Duration abandono, Runnable aoVoltar) {
        this.ler = ler;
        this.semResposta = semResposta;
        this.prazo = prazo;
        this.abandono = abandono;
        this.aoVoltar = aoVoltar;
    }

    T ler() {
        var leitura = actual();
        try {
            return leitura.tarefa.get(Math.max(0, prazo.minus(leitura.idade()).toNanos()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return semResposta;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return semResposta;
        }
    }

    private synchronized Leitura<T> actual() {
        if (actual != null && !actual.tarefa.isDone()) {
            if (actual.idade().compareTo(abandono.multipliedBy(abandonadas + 1L)) < 0) return actual;
            actual.fio.interrupt();
            abandonadas++;
        }
        var desde = System.nanoTime();
        var tarefa = new FutureTask<>(ler::get);
        var fio = Thread.ofPlatform().name("leitura-do-destino").daemon().unstarted(() -> {
            tarefa.run();
            if (Duration.ofNanos(System.nanoTime() - desde).compareTo(prazo) >= 0) aoVoltar.run();
            else respondeu();
        });
        actual = new Leitura<>(tarefa, fio, desde);
        fio.start();
        return actual;
    }

    private synchronized void respondeu() {
        abandonadas = 0;
    }
}
