package mz.gestpro.nucleo;

import java.time.Instant;

/** Que horas são, para dar um mês por acabado. Implementa-a o licenciamento, que guarda o último instante visto. */
public interface HoraDoServidor {
    /** O maior entre o relógio e o último instante visto: atrasar o relógio não faz um mês voltar a começar. */
    Instant agora();

    /** O relógio está atrás do último instante visto, para lá da tolerância. */
    boolean recuado();
}
