package mz.gestpro.contratos;

import java.util.Map;

/**
 * O que falta acabar antes de fechar um mês. Chega ao cliente: nada que ele não possa ver.
 *
 * @param codigo um dos de docs/contratos/periodos.md
 * @param dados só as chaves que lá estão para esse código; vazio se não tiver nenhuma
 */
public record Impedimento(String codigo, Map<String, Object> dados) {}
