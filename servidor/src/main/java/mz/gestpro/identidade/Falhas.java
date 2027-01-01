package mz.gestpro.identidade;

import static mz.gestprobd.Tables.FALHA_ENTRADA;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.when;

import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * O bloqueio por tentativas falhadas, por nome escrito e nunca por conta: um nome que não existe grava as mesmas
 * linhas e bloqueia como os outros, e assim a resposta não diz quais existem.
 *
 * <p>Do ADR-0029 do gespro vêm as 10 falhas, a janela de 15 minutos e a contagem comum a entrar e a mudar a
 * palavra-passe. São diferentes daqui: a janela conta-se desde a última falha; ao limite bloqueia-se 15 minutos,
 * mesmo com a palavra-passe certa; e não há regra por IP. Por isso, quem estiver num Posto emparelhado e souber um nome
 * consegue mantê-lo bloqueado. O Código de recuperação desbloqueia um administrador; os outros esperam.
 */
@Component
class Falhas {
    private static final int LIMITE = 10;
    private static final Duration JANELA = Duration.ofMinutes(15);

    private final DSLContext bd;
    private final Clock relogio;

    Falhas(DSLContext bd, Clock relogio) {
        this.bd = bd;
        this.relogio = relogio;
    }

    /**
     * Conta mais uma e diz se é a que bloqueia; recusa se o nome já estava bloqueado. É um só comando, para
     * que pedidos simultâneos, mesmo os primeiros de um nome, contem um de cada vez.
     */
    boolean contar(String nome) {
        var agora = relogio.instant();
        var esquecidas = FALHA_ENTRADA.ULTIMA_EM.le(agora.minus(JANELA));
        var total = when(esquecidas, inline(1)).otherwise(FALHA_ENTRADA.FALHAS.plus(1));
        var falhas = bd.insertInto(FALHA_ENTRADA)
            .set(FALHA_ENTRADA.NOME_SHA256, Sha256.de(nome))
            .set(FALHA_ENTRADA.FALHAS, 1)
            .set(FALHA_ENTRADA.ULTIMA_EM, agora)
            .onConflict(FALHA_ENTRADA.NOME_SHA256).doUpdate()
            .set(FALHA_ENTRADA.FALHAS, total)
            .set(FALHA_ENTRADA.ULTIMA_EM, agora)
            .set(FALHA_ENTRADA.BLOQUEADO_ATE, when(total.ge(LIMITE), agora.plus(JANELA)).otherwise((Instant) null))
            .where(FALHA_ENTRADA.BLOQUEADO_ATE.isNull().or(FALHA_ENTRADA.BLOQUEADO_ATE.le(agora)))
            .returningResult(FALHA_ENTRADA.FALHAS)
            .fetchOne(FALHA_ENTRADA.FALHAS);
        if (falhas == null) throw new Recusa(CodigoErro.CONTA_BLOQUEADA);
        // Limpa as de todos os nomes. Salta as linhas trancadas: já tem a sua e, se esperasse, dois pedidos podiam prender-se.
        bd.deleteFrom(FALHA_ENTRADA).where(FALHA_ENTRADA.NOME_SHA256.in(
            bd.select(FALHA_ENTRADA.NOME_SHA256).from(FALHA_ENTRADA).where(esquecidas).forUpdate().skipLocked())).execute();
        return falhas >= LIMITE;
    }

    void apagar(String nome) {
        bd.deleteFrom(FALHA_ENTRADA).where(FALHA_ENTRADA.NOME_SHA256.eq(Sha256.de(nome))).execute();
    }

    /** Dos nomes dados, os que estão bloqueados. */
    Set<String> bloqueados(Set<String> nomes) {
        var resumos = bd.select(FALHA_ENTRADA.NOME_SHA256).from(FALHA_ENTRADA).where(FALHA_ENTRADA.BLOQUEADO_ATE.gt(relogio.instant()))
            .fetchSet(r -> ByteBuffer.wrap(r.value1()));
        return nomes.stream().filter(n -> resumos.contains(ByteBuffer.wrap(Sha256.de(n)))).collect(Collectors.toSet());
    }
}
