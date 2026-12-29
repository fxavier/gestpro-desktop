package mz.gestpro.licenciamento;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import mz.gestpro.contratos.CodigoErro;

/** A maior Revisão já aplicada nesta Instalação. */
record RevisaoAplicada(int revisao, byte[] sha256) {
    /** Regras 8 e 9 do contrato. */
    Optional<CodigoErro> recusa(Licenca nova) {
        if (nova.revisao() < revisao) return Optional.of(CodigoErro.REVISAO_INFERIOR);
        if (nova.revisao() == revisao && !MessageDigest.isEqual(sha256, resumo(nova.jws()))) return Optional.of(CodigoErro.REVISAO_EM_CONFLITO);
        return Optional.empty();
    }

    static byte[] resumo(String jws) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(jws.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível no runtime", e);
        }
    }
}
