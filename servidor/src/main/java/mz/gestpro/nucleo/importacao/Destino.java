package mz.gestpro.nucleo.importacao;

import java.util.List;

/** Recebe as linhas à medida que se lêem, para não as ter todas em memória com colunas que ninguém pediu. */
interface Destino {
    /** @param numero o da linha no ficheiro, a começar em 1 */
    void linha(int numero, List<Celula> celulas);
}
