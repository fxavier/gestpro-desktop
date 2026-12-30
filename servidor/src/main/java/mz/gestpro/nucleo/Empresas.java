package mz.gestpro.nucleo;

/** A empresa que emite os documentos: nome e NUIT do titular, resto preenchido pelo administrador. */
public interface Empresas {
    /** Recusa com {@code EMPRESA_POR_PREENCHER} se faltar o titular ou os dados do administrador. */
    Emitente emitente();

    /** @param morada endereço, cidade e província, separados por «, »
     *  @param contacto telefone e e-mail separados por « · », ou {@code null} */
    record Emitente(String nome, String nuit, String morada, String contacto, String regimeIva) {}
}
