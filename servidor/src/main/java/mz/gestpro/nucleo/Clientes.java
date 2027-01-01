package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.util.UUID;

public interface Clientes {
    /** O cliente técnico das vendas sem cliente identificado, criado na migração V12. */
    UUID CONSUMIDOR_FINAL = UUID.fromString("00000000-0000-4000-8000-000000000999");

    /** Activo ou não. Recusa com {@code NAO_ENCONTRADO}. */
    Adquirente obter(UUID cliente);

    /**
     * Para uma fatura por pagar. Recusa com {@code NAO_ENCONTRADO}, com {@code CLIENTE_NAO_ATIVO} se estiver desactivado, ou com
     * {@code CLIENTE_TECNICO} se for o Consumidor Final: ninguém lhe pode cobrar.
     */
    Adquirente paraCredito(UUID cliente);

    /**
     * @param morada        endereço e cidade separados por «, », ou {@code null}
     * @param limiteCredito zero: sem limite
     */
    record Adquirente(UUID id, String nome, String nuit, String morada, int diasPagamento, BigDecimal limiteCredito) {}
}
