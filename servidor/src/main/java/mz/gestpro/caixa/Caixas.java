package mz.gestpro.caixa;

import java.util.Optional;
import java.util.UUID;
import mz.gestpro.nucleo.Gaveta;

/** O caixa, para o POS. */
public interface Caixas extends Gaveta {
    /** Sem tranca: só para mostrar ou para saber que sessão pedir a seguir. */
    Optional<Aberta> abertaNoTerminal(UUID terminal);

    /** Recusa com {@code TERMINAL_DE_OUTRO_POSTO} se o Terminal não funciona no Posto de onde vem o pedido. */
    void exigirNoPosto(UUID terminal, UUID posto);
}
