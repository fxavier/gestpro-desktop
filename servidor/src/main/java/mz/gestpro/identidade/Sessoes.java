package mz.gestpro.identidade;

import static mz.gestprobd.Tables.SESSAO;
import static mz.gestprobd.Tables.UTILIZADOR;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Sessões das contas locais, com os prazos do gespro: 12 horas no total e 8 sem uso. */
@Component
class Sessoes implements Autenticacao {
    private static final Duration DURACAO = Duration.ofHours(12);
    private static final Duration SEM_USO = Duration.ofHours(8);
    private static final SecureRandom ACASO = new SecureRandom();

    private final DSLContext bd;
    private final Clock relogio;
    private final Contas contas;

    Sessoes(DSLContext bd, Clock relogio, Contas contas) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
    }

    @Override
    @Transactional
    public Optional<UtilizadorAutenticado> porTestemunho(String testemunho) {
        if (testemunho == null) return Optional.empty();
        var sha = sha256(testemunho);
        var agora = relogio.instant();
        var sessao = bd.select(SESSAO.UTILIZADOR, SESSAO.ULTIMO_USO_EM)
            .from(SESSAO).join(UTILIZADOR).on(UTILIZADOR.ID.eq(SESSAO.UTILIZADOR))
            .where(SESSAO.TESTEMUNHO_SHA256.eq(sha), UTILIZADOR.ACTIVO.isTrue(),
                SESSAO.EXPIRA_EM.gt(agora), SESSAO.ULTIMO_USO_EM.gt(agora.minus(SEM_USO)))
            .fetchOne();
        if (sessao == null) return Optional.empty();
        // Ao minuto chega, e poupa uma escrita em cada pedido.
        if (sessao.value2().isBefore(agora.minus(1, ChronoUnit.MINUTES)))
            bd.update(SESSAO).set(SESSAO.ULTIMO_USO_EM, agora).where(SESSAO.TESTEMUNHO_SHA256.eq(sha)).execute();
        return Optional.of(contas.autenticado(sessao.value1()));
    }

    SessaoAberta abrir(UUID utilizador) {
        var bytes = new byte[32];
        ACASO.nextBytes(bytes);
        var testemunho = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var agora = relogio.instant().truncatedTo(ChronoUnit.MILLIS);
        var expiraEm = agora.plus(DURACAO);
        bd.deleteFrom(SESSAO).where(SESSAO.EXPIRA_EM.le(agora)).execute();
        bd.insertInto(SESSAO)
            .set(SESSAO.TESTEMUNHO_SHA256, sha256(testemunho))
            .set(SESSAO.UTILIZADOR, utilizador)
            .set(SESSAO.CRIADA_EM, agora)
            .set(SESSAO.ULTIMO_USO_EM, agora)
            .set(SESSAO.EXPIRA_EM, expiraEm)
            .execute();
        return new SessaoAberta(testemunho, expiraEm, contas.autenticado(utilizador));
    }

    /** @return de quem era; vazio se já não existia */
    Optional<UUID> terminar(String testemunho) {
        return bd.deleteFrom(SESSAO).where(SESSAO.TESTEMUNHO_SHA256.eq(sha256(testemunho)))
            .returningResult(SESSAO.UTILIZADOR).fetchOptional(SESSAO.UTILIZADOR);
    }

    void terminarOutras(UUID utilizador, String testemunho) {
        bd.deleteFrom(SESSAO).where(SESSAO.UTILIZADOR.eq(utilizador), SESSAO.TESTEMUNHO_SHA256.ne(sha256(testemunho))).execute();
    }

    void terminarTodas(UUID utilizador) {
        bd.deleteFrom(SESSAO).where(SESSAO.UTILIZADOR.eq(utilizador)).execute();
    }

    private static byte[] sha256(String testemunho) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(testemunho.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
