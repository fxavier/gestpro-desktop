package mz.gestpro.nucleo;

import static mz.gestprobd.Tables.ORIGEM;

import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Predicate;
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
    public static void migrar(Flyway flyway, Pacote pacote, Predicate<DSLContext> haContas) throws SQLException {
        try (var ligacao = flyway.getConfiguration().getDataSource().getConnection()) {
            conferir(DSL.using(ligacao), pacote, haContas);
        }
        flyway.migrate();
        try (var ligacao = flyway.getConfiguration().getDataSource().getConnection()) {
            var bd = DSL.using(ligacao);
            bd.insertInto(ORIGEM).set(ORIGEM.TESTE, pacote.deTeste()).onConflictDoNothing().execute();
            conferir(bd, pacote, haContas); // outro pode tê-lo escrito primeiro
        }
    }

    /**
     * Não precisa de a base estar migrada. Uma que ainda não tenha dados de ninguém passa.
     *
     * @param haContas responde quem é dono delas, também numa base vazia
     * @return se a base é mesmo do tipo do pacote. Falso se ainda não se sabe de que tipo é
     */
    public static boolean conferir(DSLContext bd, Pacote pacote, Predicate<DSLContext> haContas) {
        var tipo = deTeste(bd, haContas);
        tipo.filter(t -> t != pacote.deTeste()).ifPresent(t -> {
            throw new Outra(t);
        });
        return tipo.isPresent();
    }

    private static Optional<Boolean> deTeste(DSLContext bd, Predicate<DSLContext> haContas) {
        if (bd.fetchValue("SELECT to_regclass('origem')") != null) return bd.select(ORIGEM.TESTE).from(ORIGEM).fetchOptional(ORIGEM.TESTE);
        // De antes da V23, que também dá por normais as que já têm contas.
        return haContas.test(bd) ? Optional.of(false) : Optional.empty();
    }
}
