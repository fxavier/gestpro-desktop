package mz.gestpro.identidade;

import java.time.Instant;
import mz.gestpro.contratos.UtilizadorAutenticado;

/** O testemunho só existe aqui: na base fica o seu SHA-256. */
public record SessaoAberta(String testemunho, Instant expiraEm, UtilizadorAutenticado utilizador) {
    /** Sem o testemunho, para nunca chegar aos registos por engano. */
    @Override
    public String toString() {
        return "SessaoAberta[expiraEm=" + expiraEm + "]";
    }
}
