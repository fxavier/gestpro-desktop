package mz.gestpro.identidade;

import static mz.gestprobd.Tables.POSTO;
import static mz.gestprobd.Tables.SESSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.when;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadorAutenticado.Origem;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Sessões das contas locais, com os prazos do gespro: 12 horas no total e 8 sem uso. Cada Posto tem no máximo uma. */
@Component
class Sessoes implements Autenticacao {
    private static final Duration DURACAO = Duration.ofHours(12);
    private static final Duration SEM_USO = Duration.ofHours(8);
    /** Um caixa abandonado não pode ficar aberto. O ecrã do Posto bloqueia-se antes disto. */
    private static final Duration SEM_USO_POR_PIN = Duration.ofMinutes(15);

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
    public Optional<UtilizadorAutenticado> porTestemunho(String testemunho, UUID posto) {
        if (testemunho == null) return Optional.empty();
        var sha = Sha256.de(testemunho);
        var agora = relogio.instant();
        var porPin = SESSAO.ORIGEM.eq(Origem.PIN.name());
        var sessao = bd.select(SESSAO.UTILIZADOR, SESSAO.ULTIMO_USO_EM, SESSAO.ORIGEM)
            .from(SESSAO).join(UTILIZADOR).on(UTILIZADOR.ID.eq(SESSAO.UTILIZADOR))
            .where(SESSAO.TESTEMUNHO_SHA256.eq(sha), SESSAO.POSTO.eq(posto), UTILIZADOR.ACTIVO.isTrue(), SESSAO.EXPIRA_EM.gt(agora),
                SESSAO.ULTIMO_USO_EM.gt(when(porPin, agora.minus(SEM_USO_POR_PIN)).otherwise(agora.minus(SEM_USO))))
            .fetchOne();
        if (sessao == null) return Optional.empty();
        // Ao minuto chega, e poupa uma escrita em cada pedido.
        if (sessao.value2().isBefore(agora.minus(1, ChronoUnit.MINUTES)))
            bd.update(SESSAO).set(SESSAO.ULTIMO_USO_EM, agora).where(SESSAO.TESTEMUNHO_SHA256.eq(sha)).execute();
        return Optional.of(contas.autenticado(sessao.value1(), posto, Origem.valueOf(sessao.value3())));
    }

    /** Termina a que houvesse neste Posto. */
    SessaoAberta abrir(UUID utilizador, UUID posto, Origem origem) {
        // A tranca faz esperar outra entrada no mesmo Posto, e uma desactivação: nenhuma deixa uma sessão a mais.
        if (bd.select(POSTO.ID).from(POSTO).where(POSTO.ID.eq(posto), POSTO.DESACTIVADO_EM.isNull()).forNoKeyUpdate().fetchOne() == null)
            throw new Recusa(CodigoErro.POSTO_NAO_EMPARELHADO);
        var testemunho = Codigo.segredo();
        var agora = relogio.instant().truncatedTo(ChronoUnit.MILLIS);
        var expiraEm = agora.plus(DURACAO);
        bd.deleteFrom(SESSAO).where(SESSAO.POSTO.eq(posto)).execute();
        // As expiradas de outros Postos sem esperar por ninguém: quem as tiver trancadas já as está a apagar.
        bd.deleteFrom(SESSAO).where(SESSAO.TESTEMUNHO_SHA256.in(
            select(SESSAO.TESTEMUNHO_SHA256).from(SESSAO).where(SESSAO.EXPIRA_EM.le(agora)).forUpdate().skipLocked())).execute();
        bd.insertInto(SESSAO)
            .set(SESSAO.TESTEMUNHO_SHA256, Sha256.de(testemunho))
            .set(SESSAO.UTILIZADOR, utilizador)
            .set(SESSAO.POSTO, posto)
            .set(SESSAO.ORIGEM, origem.name())
            .set(SESSAO.CRIADA_EM, agora)
            .set(SESSAO.ULTIMO_USO_EM, agora)
            .set(SESSAO.EXPIRA_EM, expiraEm)
            .execute();
        return new SessaoAberta(testemunho, expiraEm, contas.autenticado(utilizador, posto, origem));
    }

    /** @return de quem era; vazio se já não existia */
    Optional<UUID> terminar(String testemunho) {
        return bd.deleteFrom(SESSAO).where(SESSAO.TESTEMUNHO_SHA256.eq(Sha256.de(testemunho)))
            .returningResult(SESSAO.UTILIZADOR).fetchOptional(SESSAO.UTILIZADOR);
    }

    void terminarOutras(UUID utilizador, String testemunho) {
        bd.deleteFrom(SESSAO).where(SESSAO.UTILIZADOR.eq(utilizador), SESSAO.TESTEMUNHO_SHA256.ne(Sha256.de(testemunho))).execute();
    }

    void terminarPorPin(UUID utilizador) {
        bd.deleteFrom(SESSAO).where(SESSAO.UTILIZADOR.eq(utilizador), SESSAO.ORIGEM.eq(Origem.PIN.name())).execute();
    }

    void terminarTodas(UUID utilizador) {
        bd.deleteFrom(SESSAO).where(SESSAO.UTILIZADOR.eq(utilizador)).execute();
    }
}
