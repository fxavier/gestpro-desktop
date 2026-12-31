package mz.gestpro.nucleo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.PublicKey;
import java.util.Map;
import mz.gestpro.contratos.EnvelopeAssinado;

/**
 * As chaves públicas que assinam pacotes de taxas, por {@code kid}. Nenhuma é das licenças, e tal como essas só vêm do recurso
 * embebido: nada fora do pacote as altera.
 */
public record ChavesDeTaxas(Map<String, PublicKey> porKid) {
    public ChavesDeTaxas {
        porKid = EnvelopeAssinado.conferidas(porKid);
    }

    public static ChavesDeTaxas embebidas() {
        try (var recurso = ChavesDeTaxas.class.getResourceAsStream("/taxas/chaves-publicas.json")) {
            return new ChavesDeTaxas(EnvelopeAssinado.lerChaves(recurso));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
