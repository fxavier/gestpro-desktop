package mz.gestpro.identidade;

import java.util.Optional;

/**
 * O que se entrega uma só vez a quem criou o primeiro administrador ou recuperou o acesso.
 *
 * @param segredoDoPosto vazio se o pedido já veio de um Posto emparelhado
 */
public record AcessoDado(String codigoRecuperacao, Optional<String> segredoDoPosto) {
    /** Sem nenhum dos dois, para nunca chegarem aos registos por engano. */
    @Override
    public String toString() {
        return "AcessoDado[]";
    }
}
