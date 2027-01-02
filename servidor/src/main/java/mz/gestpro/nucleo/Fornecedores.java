package mz.gestpro.nucleo;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** O que quem compra precisa de saber de um fornecedor. */
public interface Fornecedores {
    record Fornecedor(UUID id, String codigo, String nome, String nuit, int diasPagamento, boolean activo) {}

    /** Recusa com {@code NAO_ENCONTRADO}. Traz também os inactivos: receber e pagar a um inactivo é permitido, encomendar não. */
    Map<UUID, Fornecedor> obter(Set<UUID> ids);
}
