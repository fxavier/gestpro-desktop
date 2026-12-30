package mz.gestpro.identidade;

import static mz.gestprobd.Tables.REGISTO_ACESSO;

import java.time.Clock;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** O trilho de acessos. Só leva quem e o quê: nunca o nome escrito, a palavra-passe ou um código. */
@Component
class RegistoAcesso {
    enum Accao {
        ADMINISTRADOR_CRIADO, ARRANQUE_RECUSADO,
        ENTRADA, ENTRADA_FALHADA, CONTA_BLOQUEADA, SAIDA,
        PALAVRA_PASSE_MUDADA, MUDANCA_FALHADA, ACESSO_RECUPERADO, RECUPERACAO_FALHADA, CODIGO_RECUPERACAO_GERADO,
        UTILIZADOR_CRIADO, UTILIZADOR_ACTIVADO, UTILIZADOR_DESACTIVADO,
        PIN_DEFINIDO, PIN_APAGADO, ENTRADA_POR_PIN, PIN_FALHADO, PIN_BLOQUEADO
    }

    private final DSLContext bd;
    private final Clock relogio;

    RegistoAcesso(DSLContext bd, Clock relogio) {
        this.bd = bd;
        this.relogio = relogio;
    }

    /** @param visado nulo se a conta não existe; @param autor nulo antes de haver sessão */
    void acrescentar(Accao accao, UUID visado, UUID autor) {
        acrescentar(accao, visado, autor, null);
    }

    /** @param posto de onde se falhou um PIN: é o que diz quem anda a bloquear um colega */
    void acrescentar(Accao accao, UUID visado, UUID autor, UUID posto) {
        bd.insertInto(REGISTO_ACESSO)
            .set(REGISTO_ACESSO.INSTANTE, relogio.instant())
            .set(REGISTO_ACESSO.ACCAO, accao.name())
            .set(REGISTO_ACESSO.UTILIZADOR, visado)
            .set(REGISTO_ACESSO.AUTOR, autor)
            .set(REGISTO_ACESSO.POSTO, posto)
            .execute();
    }
}
