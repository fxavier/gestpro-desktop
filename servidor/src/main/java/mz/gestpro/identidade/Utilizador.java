package mz.gestpro.identidade;

import java.util.Set;
import java.util.UUID;

/** Uma conta, tal como o contrato api-v1 a mostra. */
public record Utilizador(UUID id, String nomeUtilizador, String nome, Set<String> papeis, boolean activo, boolean bloqueado) {}
