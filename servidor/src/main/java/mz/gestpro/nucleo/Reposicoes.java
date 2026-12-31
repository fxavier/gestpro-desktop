package mz.gestpro.nucleo;

import static mz.gestprobd.Tables.RESTAURO;

import java.time.Clock;
import java.time.Instant;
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
        bd.insertInto(RESTAURO).set(RESTAURO.ID, UUID.randomUUID()).set(RESTAURO.MOTIVO, "REPOSICAO").set(RESTAURO.DETECTADO_EM, clock.instant())
            .set(RESTAURO.COPIA_DE, copiaDe).onConflictDoNothing().execute();
    }
}
