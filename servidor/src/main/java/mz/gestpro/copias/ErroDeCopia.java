package mz.gestpro.copias;

/** Porque é que uma cópia ou um teste falhou. É tudo o que se guarda: a saída dos programas pode trazer dados. */
enum ErroDeCopia {
    /** Sem o ficheiro que marca o destino: a pen saiu, ou nunca se preparou a pasta. */
    DESTINO_EM_FALTA,
    DESTINO_DE_OUTRA_INSTALACAO,
    DESTINO_CHEIO,
    /** Um disco FAT32 não aceita ficheiros de 4 GB ou mais. */
    FICHEIRO_GRANDE_DEMAIS,
    /** Não se consegue ler ou escrever, por qualquer outra razão. */
    DESTINO_INACESSIVEL,
    /** Faltam os programas do PostgreSQL. */
    POSTGRES_EM_FALTA,
    PG_DUMP_FALHOU,
    /** O que se releu não é o que se escreveu. */
    COPIA_NAO_CONFERE,
    ERRO_INTERNO,
    TESTE_SEM_BASE_DE_PROVA,
    TESTE_SEM_ESPACO,
    TESTE_NAO_ABRE,
    TESTE_NAO_REPOE,
    TESTE_NAO_BATE_CERTO,
    TESTE_DOCUMENTO_ESTRAGADO;

    static final class Falha extends Exception {
        final ErroDeCopia erro;

        Falha(ErroDeCopia erro) {
            super(erro.name());
            this.erro = erro;
        }
    }
}
