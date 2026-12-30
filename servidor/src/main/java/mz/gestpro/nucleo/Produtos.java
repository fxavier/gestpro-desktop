package mz.gestpro.nucleo;

import java.util.Set;
import java.util.UUID;

public interface Produtos {
    /** Recusa com {@code NAO_ENCONTRADO} se algum não existir. Um produto inactivo ainda pode ser faturado, como no gespro. */
    void exigir(Set<UUID> produtos);
}
