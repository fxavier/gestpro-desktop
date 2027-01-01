package mz.gestpro.contratos;

import org.jooq.DSLContext;

/** O que uma base sabe das Licenças que lá se aplicaram. O licenciamento implementa-a, para a ferramenta de restauro. */
public interface LicencasConhecidas {
    /** {@code ANTERIOR}: a maior Revisão da última Instalação, além desta, que aplicou uma Licença nesta base. */
    enum Conhecida { DESTA_INSTALACAO, ANTERIOR, OUTRA }

    /** Lê de que Instalação o ficheiro diz ser e compara o resumo: não verifica a assinatura, que é do servidor. */
    Conhecida qual(DSLContext bd, String instalacao, byte[] ficheiro);
}
