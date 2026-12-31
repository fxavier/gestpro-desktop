package mz.gestpro.nucleo;

import java.util.Optional;
import java.util.UUID;

/** Quem emite documentos encadeados implementa-a. O Núcleo confere com ela que o registo conta a mesma história que a base. */
public interface HashesDosDocumentos {
    Optional<Hashes> doNumero(UUID serie, int sequencia);

    record Hashes(String hash, String hashCompleto) {}
}
