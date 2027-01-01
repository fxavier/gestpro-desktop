package mz.gestpro.contratos;

import java.util.List;
import org.jooq.DSLContext;

/** Os PDF que as cópias de segurança levam à parte. A Faturação implementa-a. */
public interface DocumentosGuardados {
    /** @param caminho em {@link Ficheiros} */
    record Documento(String caminho, byte[] sha256) {}

    /** @param bd a base a que se pergunta: também uma reposta, que não é a deste servidor */
    List<Documento> em(DSLContext bd);
}
