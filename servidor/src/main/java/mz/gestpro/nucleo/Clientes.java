package mz.gestpro.nucleo;

import java.util.UUID;

public interface Clientes {
    /** Recusa com {@code NAO_ENCONTRADO}, ou com {@code CLIENTE_NAO_ATIVO} se estiver desactivado: uma fatura por pagar é crédito. */
    Adquirente paraCredito(UUID cliente);

    /** @param morada endereço e cidade separados por «, », ou {@code null} */
    record Adquirente(UUID id, String nome, String nuit, String morada) {}
}
