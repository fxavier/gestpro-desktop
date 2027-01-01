package mz.gestpro.nucleo;

import static mz.gestprobd.Tables.RESTAURO;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;

/**
 * Para a ferramenta de restauro. Corre com o servidor parado, na base já reposta e migrada, e <b>antes</b> de ele voltar a
 * arrancar: sem esta linha, uma cópia de antes de haver registo passava por primeira execução. Não precisa do Spring.
 */
@Service
public class Reposicoes {
    private final DSLContext bd;
    private final Clock clock;

    public Reposicoes(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    /** A partir daqui nada se numera até {@code decidirSeries}. Se a cópia já trazia uma decisão por tomar, essa basta. */
    public void registar(Instant copiaDe) {
        registar(copiaDe, null);
    }

    /** @param desmentido o de {@link #desmentido} na base que se troca: repor outra cópia não o apaga */
    public void registar(Instant copiaDe, Instant desmentido) {
        bd.insertInto(RESTAURO).set(RESTAURO.ID, UUID.randomUUID()).set(RESTAURO.MOTIVO, "REPOSICAO").set(RESTAURO.DETECTADO_EM, clock.instant())
            .set(RESTAURO.COPIA_DE, copiaDe).onConflictDoNothing().execute();
        if (desmentido != null) bd.update(RESTAURO).set(RESTAURO.DESMENTIDO_EM, desmentido).where(RESTAURO.DECIDIDO_EM.isNull(), RESTAURO.DESMENTIDO_EM.isNull()).execute();
    }

    /** Quando é que o destino das cópias desmentiu o registo local, se ainda não se decidiu. */
    public static Optional<Instant> desmentido(DSLContext bd) {
        return bd.select(RESTAURO.DESMENTIDO_EM).from(RESTAURO).where(RESTAURO.DECIDIDO_EM.isNull()).fetchOptional(RESTAURO.DESMENTIDO_EM);
    }
}
