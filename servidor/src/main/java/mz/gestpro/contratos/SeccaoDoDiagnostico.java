package mz.gestpro.contratos;

/**
 * Um ficheiro do pacote de diagnóstico, feito pelo módulo que sabe o que diz. Nunca leva dados pessoais nem segredos:
 * nem nomes, NUIT, contactos, moradas, valores de documentos, palavras-passe, códigos, testemunhos ou chaves.
 */
public interface SeccaoDoDiagnostico {
    String ficheiro();

    Object conteudo();
}
