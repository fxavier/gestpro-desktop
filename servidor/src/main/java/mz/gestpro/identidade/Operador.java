package mz.gestpro.identidade;

import java.util.UUID;

/** Quem se pode escolher no ecrã de entrada por PIN. */
public record Operador(UUID id, String nome) {}
