package mz.gestpro.copias;

/** Faz de {@code pg_dump}: escreve o princípio de um ficheiro e sai com 1. */
final class PgDumpQueFalha {
    private PgDumpQueFalha() {}

    public static void main(String[] argumentos) {
        System.out.print("PGDMP" + "x".repeat(100_000));
        System.out.flush();
        System.exit(1);
    }
}
