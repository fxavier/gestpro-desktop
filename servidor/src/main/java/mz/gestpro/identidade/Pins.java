package mz.gestpro.identidade;

import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.PIN;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * O PIN de cada pessoa e o seu bloqueio, que não tem prazo: esperar 15 minutos deixava experimentar 480 por dia. À
 * quinta falha seguida deixa de servir em todos os Postos, até ela entrar com a palavra-passe ou definir outro.
 */
@Component
class Pins {
    private static final int LIMITE = 5;
    private static final String OPERAR = "pos:operar";

    /** @param resumo nulo se a pessoa não existe ou não tem PIN */
    record Contada(String resumo, boolean bloqueou) {}

    private final DSLContext bd;
    private final Clock relogio;

    Pins(DSLContext bd, Clock relogio) {
        this.bd = bd;
        this.relogio = relogio;
    }

    /** 4 a 6 algarismos, sem os repetidos (0000) nem as sequências para cima ou para baixo (1234, 9876, 8901). */
    static void exigirForte(String pin) {
        if (pin == null || !pin.matches("[0-9]{4,6}")) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var passo = Math.floorMod(pin.charAt(1) - pin.charAt(0), 10);
        var constante = true;
        for (var i = 2; i < pin.length(); i++) constante &= Math.floorMod(pin.charAt(i) - pin.charAt(i - 1), 10) == passo;
        if (constante && (passo <= 1 || passo == 9)) throw new Recusa(CodigoErro.PIN_FRACO);
    }

    /** Conta a tentativa como falhada, antes de se comparar. É um só comando: as simultâneas contam uma de cada vez. */
    Contada contar(UUID utilizador) {
        var contada = bd.update(PIN).set(PIN.FALHAS, PIN.FALHAS.plus(1)).where(PIN.UTILIZADOR.eq(utilizador), PIN.FALHAS.lt(LIMITE))
            .returningResult(PIN.PIN_, PIN.FALHAS).fetchOne(r -> new Contada(r.value1(), r.value2() == LIMITE));
        if (contada != null) return contada;
        if (bd.fetchExists(PIN, PIN.UTILIZADOR.eq(utilizador))) throw new Recusa(CodigoErro.PIN_BLOQUEADO);
        return new Contada(null, false);
    }

    /** Depois de o PIN conferir: põe a contagem a zero. Falso se entretanto mudou ou a conta foi desactivada. */
    boolean confirmar(UUID utilizador, String resumo) {
        var activa = bd.select(UTILIZADOR.ID).from(UTILIZADOR).where(UTILIZADOR.ID.eq(utilizador), UTILIZADOR.ACTIVO.isTrue())
            .forNoKeyUpdate().fetchOne() != null;
        return activa && bd.update(PIN).set(PIN.FALHAS, 0).where(PIN.UTILIZADOR.eq(utilizador), PIN.PIN_.eq(resumo)).execute() == 1;
    }

    void gravar(UUID utilizador, String resumo) {
        var agora = relogio.instant();
        bd.insertInto(PIN).set(PIN.UTILIZADOR, utilizador).set(PIN.PIN_, resumo).set(PIN.FALHAS, 0).set(PIN.DEFINIDO_EM, agora)
            .onConflict(PIN.UTILIZADOR).doUpdate().set(PIN.PIN_, resumo).set(PIN.FALHAS, 0).set(PIN.DEFINIDO_EM, agora).execute();
    }

    void desbloquear(UUID utilizador) {
        bd.update(PIN).set(PIN.FALHAS, 0).where(PIN.UTILIZADOR.eq(utilizador), PIN.FALHAS.gt(0)).execute();
    }

    /** Falso se não havia. */
    boolean apagar(UUID utilizador) {
        return bd.deleteFrom(PIN).where(PIN.UTILIZADOR.eq(utilizador)).execute() == 1;
    }

    /** Quem pode abrir uma sessão por PIN, por nome. */
    List<Operador> operadores() {
        return bd.select(UTILIZADOR.ID, UTILIZADOR.NOME).from(UTILIZADOR).where(podeOperar()).orderBy(UTILIZADOR.NOME, UTILIZADOR.ID)
            .fetch(r -> new Operador(r.value1(), r.value2()));
    }

    boolean podeOperar(UUID utilizador) {
        return bd.fetchExists(UTILIZADOR, UTILIZADOR.ID.eq(utilizador), podeOperar());
    }

    private static Condition podeOperar() {
        return UTILIZADOR.ACTIVO.isTrue()
            .and(exists(selectOne().from(PIN).where(PIN.UTILIZADOR.eq(UTILIZADOR.ID))))
            .and(exists(selectOne().from(UTILIZADOR_PAPEL).join(PAPEL_PERMISSAO).on(PAPEL_PERMISSAO.PAPEL.eq(UTILIZADOR_PAPEL.PAPEL))
                .where(UTILIZADOR_PAPEL.UTILIZADOR.eq(UTILIZADOR.ID), PAPEL_PERMISSAO.PERMISSAO.eq(OPERAR))));
    }
}
