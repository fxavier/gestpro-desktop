package mz.gestpro.inventario;

import java.util.UUID;

public interface Armazens {
    /** Recusa com {@code NAO_ENCONTRADO} ou {@code ARMAZEM_INACTIVO}. */
    void exigirActivo(UUID armazem);
}
