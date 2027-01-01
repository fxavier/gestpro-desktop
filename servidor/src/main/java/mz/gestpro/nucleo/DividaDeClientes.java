package mz.gestpro.nucleo;

import java.util.UUID;

/** Quem emite documentos por pagar implementa-a. O Núcleo pergunta antes de desactivar um cliente. */
public interface DividaDeClientes {
    boolean temPorPagar(UUID cliente);
}
