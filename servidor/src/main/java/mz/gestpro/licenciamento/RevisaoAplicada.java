package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.LICENCA_REVISAO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import mz.gestpro.contratos.CodigoErro;
import org.jooq.DSLContext;

/** A maior Revisão já aplicada numa Instalação. */
record RevisaoAplicada(int revisao, byte[] sha256) {
    static Optional<RevisaoAplicada> maior(DSLContext bd, String instalacao) {
        return bd.select(LICENCA_REVISAO.REVISAO, LICENCA_REVISAO.SHA256).from(LICENCA_REVISAO)
            .where(LICENCA_REVISAO.INSTALACAO.eq(instalacao))
            .orderBy(LICENCA_REVISAO.REVISAO.desc()).limit(1)
            .fetchOptional(r -> new RevisaoAplicada(r.value1(), r.value2()));
    }

    /** Importar uma Licença e iniciar um Período provisório: um de cada vez. */
    static void trancar(DSLContext bd) {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('licenciamento:licenca'))");
    }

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
