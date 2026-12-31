package mz.gestpro.caixa;

import java.util.Optional;
import java.util.UUID;
import mz.gestpro.nucleo.Gaveta;

/** O caixa, para o POS. */
public interface Caixas extends Gaveta {
    /** @param posto onde o Terminal funciona agora; {@code null} se em nenhum */
    record Situacao(UUID terminal, UUID posto, boolean aberta) {}

    /** De que Terminal é e se ainda está aberto. Sem tranca, e também com o Caixa em Leitura. Recusa com {@code NAO_ENCONTRADO}. */
    Situacao situacao(UUID sessao);

    /** Sem tranca: só para mostrar ou para saber que sessão pedir a seguir. */
    Optional<Aberta> abertaNoTerminal(UUID terminal);

    /** Recusa com {@code TERMINAL_DE_OUTRO_POSTO} se o Terminal não funciona no Posto de onde vem o pedido. */
    void exigirNoPosto(UUID terminal, UUID posto);
}
