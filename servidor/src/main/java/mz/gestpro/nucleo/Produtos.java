package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface Produtos {
    /** Recusa com {@code NAO_ENCONTRADO} se algum não existir. Um produto inactivo ainda pode ser faturado, como no gespro. */
    void exigir(Set<UUID> produtos);

    /** Os pedidos, com os inactivos. Recusa com {@code NAO_ENCONTRADO} se algum não existir. */
    Map<UUID, Produto> obter(Set<UUID> produtos);

    /** @param contaVendas por agora sempre a 711; a da categoria vem com a pista do inventário */
    record Produto(UUID id, String sku, String nome, String unidadeMedida, BigDecimal precoVenda, BigDecimal taxaIva, boolean controlaStock,
        boolean activo, String contaVendas) {}
}
