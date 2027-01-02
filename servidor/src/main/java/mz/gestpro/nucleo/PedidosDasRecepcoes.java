package mz.gestpro.nucleo;

import java.util.UUID;

/** De que pedido veio uma recepção que deu uma dívida. Compras implementa-a, e responde também desligado ou em Leitura: a conta é do Núcleo. */
public interface PedidosDasRecepcoes {
    record Pedido(UUID id, String numero) {}

    /** Nulo se não há essa recepção. */
    Pedido daRecepcao(UUID recepcao);
}
