package mz.gestpro.nucleo.importacao;

/** @param texto nunca vazio: uma célula vazia é {@code null}. Num {@code ERRO} é a mensagem para quem importa */
record Celula(String texto, Especie especie) {
    /** {@code NUMERO} é uma célula numérica do Excel, já com ponto decimal. Num .csv é tudo {@code TEXTO}. */
    enum Especie { TEXTO, NUMERO, ERRO }

    static Celula texto(String texto) {
        var aparado = texto.strip();
        return aparado.isEmpty() ? null : new Celula(aparado, Especie.TEXTO);
    }
}
