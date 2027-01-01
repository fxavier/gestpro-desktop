package mz.gestpro.nucleo;

import static mz.gestprobd.Tables.ORIGEM;

import java.sql.SQLException;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

/**
 * Os dados de teste e os verdadeiros nunca se misturam: cada base fica para sempre com o tipo do pacote que a criou, e um pacote
 * do outro tipo não lhe toca. Serve o arranque e a ferramenta de restauro, e por isso não precisa do Spring.
 */
public final class Origem {
    /** A base é do outro tipo de pacote. */
    public static final class Outra extends RuntimeException {
        public final boolean dadosDeTeste;

        Outra(boolean dadosDeTeste) {
            super(dadosDeTeste ? "Dados de teste com um pacote normal." : "Dados verdadeiros com um pacote de teste.");
            this.dadosDeTeste = dadosDeTeste;
        }
    }

    private Origem() {}

    /** Confere, migra e, se a base é nova, escreve de que tipo fica. */
    public static void migrar(Flyway flyway, Pacote pacote) throws SQLException {
        try (var ligacao = flyway.getConfiguration().getDataSource().getConnection()) {
            conferir(DSL.using(ligacao), pacote);
        }
        flyway.migrate();
        try (var ligacao = flyway.getConfiguration().getDataSource().getConnection()) {
            var bd = DSL.using(ligacao);
            bd.insertInto(ORIGEM).set(ORIGEM.TESTE, pacote.deTeste()).onConflictDoNothing().execute();
            conferir(bd, pacote); // uma de antes da V23 só agora o diz
        }
    }

    /** Uma base que ainda não o diga passa: é nova, ou de antes da V23. */
    public static void conferir(DSLContext bd, Pacote pacote) {
        deTeste(bd).filter(t -> t != pacote.deTeste()).ifPresent(t -> {
            throw new Outra(t);
        });
    }

    private static Optional<Boolean> deTeste(DSLContext bd) {
        return bd.fetchValue("SELECT to_regclass('origem')") == null ? Optional.empty() : bd.select(ORIGEM.TESTE).from(ORIGEM).fetchOptional(ORIGEM.TESTE);
    }
}
