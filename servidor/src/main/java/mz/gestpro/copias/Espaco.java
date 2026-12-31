package mz.gestpro.copias;

import org.jooq.DSLContext;

/** O que é preciso ter livre no disco dos dados, onde o instalador também põe as bases, para repor uma ao lado da outra. */
final class Espaco {
    /** Os 200 MB sem os quais já não se emite, e mais cem para o que o PostgreSQL gasta à volta. */
    private static final long FOLGA = 300L << 20;

    private Espaco() {}

    static long daBase(DSLContext bd) {
        return ((Number) bd.fetchValue("SELECT pg_database_size(current_database())")).longValue();
    }

    /** As linhas e os índices escrevem-se duas vezes: na base e no diário do PostgreSQL (WAL), que só se liberta depois. */
    static long paraRepor(long tamanho) {
        return 2 * tamanho + FOLGA;
    }
}
