package mz.gestpro.nucleo.contabilidade;

import static mz.gestprobd.Tables.APURAMENTO_IVA;
import static mz.gestprobd.Tables.APURAMENTO_IVA_DECLARACAO;
import static mz.gestprobd.Tables.APURAMENTO_IVA_ESTORNO;
import static mz.gestprobd.Tables.FECHO_PERIODO;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.REABERTURA_PERIODO;
import static org.jooq.impl.DSL.selectOne;

import java.time.YearMonth;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import mz.gestprobd.tables.records.ApuramentoIvaDeclaracaoRecord;
import mz.gestprobd.tables.records.ApuramentoIvaRecord;
import mz.gestprobd.tables.records.FechoPeriodoRecord;
import mz.gestprobd.tables.records.ReaberturaPeriodoRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** O que está escrito sobre todos os meses. {@link Periodos} responde por um só, a quem lança; isto serve a quem os mostra, apura e fecha. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class Meses {
    /**
     * @param apurados    os apuramentos por estornar
     * @param declaracoes por apuramento
     * @param fechados    os fechos por reabrir
     * @param reabertos   a última reabertura de cada mês
     */
    record Historia(NavigableSet<YearMonth> comMovimento, NavigableMap<YearMonth, ApuramentoIvaRecord> apurados, Map<UUID, ApuramentoIvaDeclaracaoRecord> declaracoes,
            NavigableMap<YearMonth, FechoPeriodoRecord> fechados, Map<YearMonth, ReaberturaPeriodoRecord> reabertos) {

        Estado estado(YearMonth mes) {
            if (fechados.ceilingKey(mes) != null || saltado(mes)) return Estado.FECHADO;
            return apurados.containsKey(mes) ? Estado.IVA_APURADO : Estado.ABERTO;
        }

        boolean saltado(YearMonth mes) {
            return !apurados.containsKey(mes) && apurados.higherKey(mes) != null;
        }

        boolean declarado(YearMonth mes) {
            return apurados.containsKey(mes) && declaracoes.containsKey(apurados.get(mes).getId());
        }

        Optional<YearMonth> porApurarAntesDe(YearMonth mes) {
            return comMovimento.headSet(mes, false).stream().filter(m -> estado(m) == Estado.ABERTO).findFirst();
        }

        Optional<YearMonth> porFecharAntesDe(YearMonth mes) {
            return comMovimento.headSet(mes, false).stream().filter(m -> estado(m) != Estado.FECHADO).findFirst();
        }
    }

    private final DSLContext bd;

    Meses(DSLContext bd) {
        this.bd = bd;
    }

    Historia ler() {
        var movimento = new TreeSet<YearMonth>();
        bd.selectDistinct(LANCAMENTO.PERIODO).from(LANCAMENTO).forEach(r -> movimento.add(YearMonth.parse(r.value1())));
        var apurados = new TreeMap<YearMonth, ApuramentoIvaRecord>();
        bd.selectFrom(APURAMENTO_IVA).whereNotExists(selectOne().from(APURAMENTO_IVA_ESTORNO).where(APURAMENTO_IVA_ESTORNO.APURAMENTO.eq(APURAMENTO_IVA.ID)))
            .forEach(a -> apurados.put(YearMonth.parse(a.getPeriodo()), a));
        var fechados = new TreeMap<YearMonth, FechoPeriodoRecord>();
        bd.selectFrom(FECHO_PERIODO).whereNotExists(selectOne().from(REABERTURA_PERIODO).where(REABERTURA_PERIODO.FECHO.eq(FECHO_PERIODO.ID)))
            .forEach(f -> fechados.put(YearMonth.parse(f.getPeriodo()), f));
        var reabertos = new TreeMap<YearMonth, ReaberturaPeriodoRecord>();
        bd.select(FECHO_PERIODO.PERIODO, REABERTURA_PERIODO).from(REABERTURA_PERIODO).join(FECHO_PERIODO).on(FECHO_PERIODO.ID.eq(REABERTURA_PERIODO.FECHO)).orderBy(FECHO_PERIODO.VERSAO)
            .forEach(r -> reabertos.put(YearMonth.parse(r.value1()), r.value2()));
        return new Historia(movimento, apurados, bd.selectFrom(APURAMENTO_IVA_DECLARACAO).fetchMap(APURAMENTO_IVA_DECLARACAO.APURAMENTO), fechados, reabertos);
    }
}
