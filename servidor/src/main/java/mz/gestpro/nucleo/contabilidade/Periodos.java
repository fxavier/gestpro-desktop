package mz.gestpro.nucleo.contabilidade;

import static mz.gestprobd.Tables.APURAMENTO_IVA;
import static mz.gestprobd.Tables.APURAMENTO_IVA_ESTORNO;
import static mz.gestprobd.Tables.FECHO_PERIODO;
import static mz.gestprobd.Tables.REABERTURA_PERIODO;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

import java.time.Clock;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.Set;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Se um mês ainda aceita lançamentos, e as duas trancas que o seguram assim até ao fim da transacção: {@code periodos:passados} e
 * depois {@code periodo:AAAA-MM}. Quem lança toma-as partilhadas, a primeira só para um mês que já passou; quem apura ou fecha,
 * exclusivas. As regras estão em docs/contratos/periodos.md.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class Periodos {
    enum Estado {
        ABERTO, IVA_APURADO, FECHADO;

        boolean aceita(boolean fiscal) {
            return this == ABERTO || this == IVA_APURADO && !fiscal;
        }
    }

    /** O que esta transacção já tomou. «Hoje» lê-se uma só vez: à meia-noite do fim do mês, outro relógio já o dava por passado. */
    private static class Tomadas implements TransactionSynchronization {
        final YearMonth corrente;
        final Set<YearMonth> meses = new HashSet<>();
        boolean passados, exclusivas;

        Tomadas(YearMonth corrente) {
            this.corrente = corrente;
        }
    }

    private final DSLContext bd;
    private final Clock clock;

    Periodos(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    /** Para lançar. Com vários meses, do mais antigo para o mais recente. */
    void partilhar(YearMonth mes) {
        var t = tomadas();
        if (t.meses.contains(mes)) return;
        if (t.exclusivas) throw new IllegalStateException("Quem apura ou fecha só mexe no seu mês");
        if (mes.isBefore(t.corrente) && !t.passados) {
            if (!t.meses.isEmpty()) throw new IllegalStateException("O mês mais antigo toma-se primeiro");
            trancar("pg_advisory_xact_lock_shared", "periodos:passados");
            t.passados = true;
        }
        trancar("pg_advisory_xact_lock_shared", "periodo:" + mes);
        t.meses.add(mes);
    }

    /** Para apurar, estornar, declarar, fechar e reabrir. Nunca depois de {@link #partilhar}: dois a subir de uma para a outra esperavam um pelo outro. */
    void tomar(YearMonth mes) {
        var t = tomadas();
        if (!t.meses.isEmpty()) throw new IllegalStateException("Já há um mês tomado nesta transacção");
        trancar("pg_advisory_xact_lock", "periodos:passados");
        trancar("pg_advisory_xact_lock", "periodo:" + mes);
        t.passados = t.exclusivas = true;
        t.meses.add(mes);
    }

    /** Sempre depois da tranca, e numa instrução à parte: só assim vê o que gravou quem a tinha. */
    Estado estado(YearMonth mes) {
        if (!tomadas().meses.contains(mes)) throw new IllegalStateException("Falta tomar o mês " + mes + " antes de lançar: Lancamentos.exigirPeriodoAberto");
        var f = FECHO_PERIODO;
        var a = APURAMENTO_IVA;
        var porEstornar = notExists(selectOne().from(APURAMENTO_IVA_ESTORNO).where(APURAMENTO_IVA_ESTORNO.APURAMENTO.eq(a.ID)));
        var r = bd.select(
            field(exists(selectOne().from(f).where(f.PERIODO.ge(mes.toString()), notExists(selectOne().from(REABERTURA_PERIODO).where(REABERTURA_PERIODO.FECHO.eq(f.ID)))))),
            field(exists(selectOne().from(a).where(a.PERIODO.gt(mes.toString()), porEstornar))),
            field(exists(selectOne().from(a).where(a.PERIODO.eq(mes.toString()), porEstornar)))).fetchSingle();
        if (r.value1()) return Estado.FECHADO;
        if (r.value3()) return Estado.IVA_APURADO;
        // Um mês saltado: o crédito dos anteriores já passou por cima dele, e apurá-lo agora gastava-o duas vezes.
        return r.value2() ? Estado.FECHADO : Estado.ABERTO;
    }

    private Tomadas tomadas() {
        for (var s : TransactionSynchronizationManager.getSynchronizations()) if (s instanceof Tomadas t) return t;
        var nova = new Tomadas(YearMonth.from(Maputo.dia(clock.instant())));
        TransactionSynchronizationManager.registerSynchronization(nova);
        return nova;
    }

    private void trancar(String funcao, String chave) {
        bd.fetch("SELECT " + funcao + "(hashtextextended({0}, 0))", DSL.val(chave));
    }
}
