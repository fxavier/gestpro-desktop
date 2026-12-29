package mz.gestpro.contratos;

/**
 * Cada módulo vendido responde se já tem dados do cliente, a partir das suas próprias tabelas.
 * Decide entre Leitura e Indisponível quando se perde o direito. Um módulo sem implementação
 * ainda não grava nada, logo nunca foi usado. Usar um módulo conta como usar as suas dependências.
 */
public interface UsoDoModulo {
    Modulo modulo();

    boolean jaUsado();
}
