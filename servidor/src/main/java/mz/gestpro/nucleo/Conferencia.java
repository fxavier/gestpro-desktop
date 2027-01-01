package mz.gestpro.nucleo;

import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static org.jooq.impl.DSL.sum;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jooq.Condition;
import org.jooq.DSLContext;

/** O que se confere numa base reposta de uma cópia. Não é a deste servidor, por isso recebe-se em cada pergunta. */
public final class Conferencia {
    /** @param ultimo zero se ainda não deu números */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Serie(int ultimo, String hash, String hashCompleto, boolean encerrada) {}

    private Conferencia() {}

    /** Por nome, por exemplo {@code FAT/2027}. */
    public static SortedMap<String, Serie> series(DSLContext bd) {
        var series = new TreeMap<String, Serie>();
        for (var s : bd.selectFrom(SERIE_DOCUMENTO))
            series.put(s.getPrefixo() + "/" + s.getAno(), new Serie(s.getProximoNumero() - 1, s.getUltimoHash(), s.getUltimoHashCompleto(), s.getEncerradaEm() != null));
        return series;
    }

    /** Em todos os lançamentos, os débitos e os créditos são iguais ao total. */
    public static boolean equilibrada(DSLContext bd) {
        return !bd.fetchExists(bd.select(LANCAMENTO.ID).from(LANCAMENTO).leftJoin(PARTIDA).on(PARTIDA.LANCAMENTO.eq(LANCAMENTO.ID))
            .groupBy(LANCAMENTO.ID).having(naoBate("DEBITO").or(naoBate("CREDITO"))));
    }

    /** Uma soma nova de cada vez: {@code filterWhere} acrescenta o filtro à que recebe. */
    private static Condition naoBate(String lado) {
        return sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(lado)).isDistinctFrom(LANCAMENTO.VALOR_TOTAL);
    }
}
