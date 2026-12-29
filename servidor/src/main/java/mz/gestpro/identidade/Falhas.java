package mz.gestpro.identidade;

import java.time.Duration;
import java.time.Instant;

/** A regra do bloqueio, com os valores do gespro (ADR-0029): 10 falhas seguidas bloqueiam 15 minutos. */
record Falhas(int tentativas, Instant bloqueadoAte) {
    static final Falhas NENHUMA = new Falhas(0, null);
    private static final int LIMITE = 10;
    private static final Duration BLOQUEIO = Duration.ofMinutes(15);

    boolean bloqueiam(Instant agora) {
        return bloqueadoAte != null && agora.isBefore(bloqueadoAte);
    }

    /** Depois de um bloqueio cumprido recomeça a contagem. */
    Falhas comMaisUma(Instant agora) {
        var total = bloqueadoAte == null ? tentativas + 1 : 1;
        return new Falhas(total, total >= LIMITE ? agora.plus(BLOQUEIO) : null);
    }
}
