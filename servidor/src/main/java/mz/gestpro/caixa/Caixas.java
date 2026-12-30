package mz.gestpro.caixa;

import java.util.Optional;
import java.util.UUID;
import mz.gestpro.nucleo.Gaveta;

/** O caixa, para o POS. */
public interface Caixas extends Gaveta {
    /** Sem tranca: só para mostrar ou para saber que sessão pedir a seguir. */
    Optional<Aberta> abertaNoTerminal(UUID terminal);
}
