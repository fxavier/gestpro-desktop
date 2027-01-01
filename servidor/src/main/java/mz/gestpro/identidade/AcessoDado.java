package mz.gestpro.identidade;

import java.util.Optional;

/**
 * O que se entrega uma só vez a quem recuperou o acesso.
 *
 * @param postoSubstituido o nome do Posto que a recuperação desactivou, por o limite estar cheio
 */
public record AcessoDado(String codigoRecuperacao, Optional<String> postoSubstituido) {
    /** Sem o código, para nunca chegar aos registos por engano. */
    @Override
    public String toString() {
        return "AcessoDado[]";
    }
}
