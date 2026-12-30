package mz.gestpro.caixa;

/** O padrão conta caracteres e não unidades UTF-16, e recusa o carácter nulo e os substitutos soltos, que a base não aceita. */
final class Texto {
    static final String FALTA = "É obrigatório.";
    static final String CARACTER = "[^\\x00\\p{Cs}]";

    private Texto() {}

    /** Vazio vale como ausente. */
    static String aparar(String texto) {
        return texto == null || texto.isBlank() ? null : texto.strip();
    }
}
