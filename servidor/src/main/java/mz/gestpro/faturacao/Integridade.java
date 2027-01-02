package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_CREDITO;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_CREDITO_LIQUIDACAO;
import static mz.gestprobd.Tables.NOTA_DEBITO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO_ANULACAO;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.faturacao.Documentos.Anterior;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.DeDocumento;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.jooq.Record4;
import org.jooq.Select;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Volta a fazer as contas e os hashes de tudo o que foi emitido e confere cada documento com o seu lançamento. Apanha o
 * que se mude com os triggers desligados no que os hashes cobrem; o que fica de fora está em docs/contratos/servidor.md.
 */
@Service
class Integridade {
    static final int LOTE = 500, MAXIMO = 1000;
    private static final Pattern NUMERO = Pattern.compile("(ENS-)?[A-Z]+(-[A-Z0-9]{4})?/[0-9]{4}/[0-9]{6,}");
    private static final String ANTES_DO_NUMERO = "\\b([Ff]atura|factura|crédito|débito) ";

    enum Motivo { HASH_NAO_BATE, NUMERO_EM_FALTA, NUMERO_ACIMA_DO_ULTIMO, TOTAIS_NAO_BATEM, LANCAMENTO_NAO_BATE, FATURA_EM_FALTA, LACUNA_NAO_BATE }

    record Falha(String numero, Motivo motivo) {}

    record Intervalo(String desde, String ate) {}

    /** @param perdidos números que um restauro perdeu, já decididos: não são falhas. Vazio não sai na resposta */
    record Resultado(int verificadas, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Intervalo> perdidos, List<Falha> falhas) {}

    private final DSLContext bd;
    private final Documentos documentos;
    private final Series series;
    private final Lancamentos lancamentos;

    Integridade(DSLContext bd, Documentos documentos, Series series, Lancamentos lancamentos) {
        this.bd = bd;
        this.documentos = documentos;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    /** Um só instantâneo da base: o que se emitir entretanto não se vê, por isso tudo o que sobra é falha. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Resultado verificar(int lote) {
        var falhas = new LinkedHashSet<Falha>();
        var perdidos = new ArrayList<Intervalo>();
        int verificadas = 0;
        for (var especie : Especie.values()) {
            var porLancar = new LinkedHashMap<UUID, DeDocumento>();
            for (var l : lancamentos.deDocumentos(especie.documento)) porLancar.put(l.lancamento(), l);
            if (especie == Especie.NOTA_CREDITO) tirarDevolucoes(porLancar);
            for (var tipo : especie.series)
                for (var serie : series.estados(tipo)) {
                    var todas = series.lacunas(serie.serie());
                    var lacunas = todas.stream().filter(Series.Lacuna::decidida).toList();
                    for (var l : lacunas) perdidos.add(new Intervalo(serie.numero(l.desde()), serie.numero(l.ate())));
                    // Uma lacuna sem decisão não desculpa nada: os números dela continuam em falta.
                    for (var l : todas) if (!l.decidida()) falhas.add(new Falha(serie.numero(l.desde()), Motivo.LACUNA_NAO_BATE));
                    verificadas += verificar(especie, serie, lacunas, lote, porLancar, falhas);
                }
            if (especie == Especie.FATURA) verificadas += verificar(especie, Contingencia.cadeia(bd), List.of(), lote, porLancar, falhas);
            // Os que sobram: o documento foi apagado, ou já tem outro lançamento.
            var existem = documentos.existentes(especie.tabela, porLancar.values().stream().map(DeDocumento::documento).toList());
            for (var l : porLancar.values())
                falhas.add(new Falha(numero(l.historico()), existem.contains(l.documento()) ? Motivo.LANCAMENTO_NAO_BATE : Motivo.FATURA_EM_FALTA));
        }
        verificarMovimentos(falhas);
        return new Resultado(verificadas, perdidos, falhas.stream().limit(MAXIMO).toList());
    }

    /** Uma nota tem o lançamento da emissão e, se se devolveu dinheiro, outro. Só sai daqui o que bate com o que se devolveu. */
    private void tirarDevolucoes(LinkedHashMap<UUID, DeDocumento> porLancar) {
        var l = NOTA_CREDITO_LIQUIDACAO;
        bd.select(l.LANCAMENTO, l.NOTA, sum(l.VALOR)).from(l).where(l.LANCAMENTO.isNotNull()).groupBy(l.LANCAMENTO, l.NOTA)
            .forEach(d -> porLancar.computeIfPresent(d.value1(), (id, lancado) -> lancado.documento().equals(d.value2()) && lancado.total() != null && lancado.total().compareTo(d.value3()) == 0 ? null : lancado));
    }

    /** O que não tem hash mas tem lançamento, nos dois sentidos, e as notas que só têm parte da sua liquidação. */
    private void verificarMovimentos(Set<Falha> falhas) {
        var daFatura = RECEBIMENTO.leftJoin(FATURA).on(FATURA.ID.eq(RECEBIMENTO.FATURA)).leftJoin(NOTA_DEBITO).on(NOTA_DEBITO.ID.eq(RECEBIMENTO.NOTA_DEBITO));
        var numero = coalesce(FATURA.NUMERO, NOTA_DEBITO.NUMERO, inline("?"));
        conferir(lancamentos.deDocumentos(Recebimentos.DOCUMENTO), select(RECEBIMENTO.LANCAMENTO, RECEBIMENTO.ID, RECEBIMENTO.VALOR, numero).from(daFatura), falhas);

        // Um lançamento contrário tem por documento o que desfaz. Os de outros módulos não são daqui.
        var meus = new HashSet<UUID>();
        for (var tipo : List.of(Recebimentos.DOCUMENTO, Especie.NOTA_CREDITO.documento, Especie.NOTA_DEBITO.documento))
            for (var l : lancamentos.deDocumentos(tipo)) meus.add(l.lancamento());
        conferir(lancamentos.deDocumentos(Lancamentos.ESTORNO).stream().filter(l -> meus.contains(l.documento())).toList(),
            select(RECEBIMENTO_ANULACAO.LANCAMENTO, RECEBIMENTO.LANCAMENTO, RECEBIMENTO.VALOR, numero).from(daFatura.join(RECEBIMENTO_ANULACAO).on(RECEBIMENTO_ANULACAO.RECEBIMENTO.eq(RECEBIMENTO.ID)))
                .unionAll(select(NOTA_CREDITO_CANCELAMENTO.LANCAMENTO, NOTA_CREDITO.LANCAMENTO, NOTA_CREDITO.TOTAL, NOTA_CREDITO.NUMERO)
                    .from(NOTA_CREDITO_CANCELAMENTO).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(NOTA_CREDITO_CANCELAMENTO.NOTA)))
                .unionAll(select(NOTA_DEBITO_CANCELAMENTO.LANCAMENTO, NOTA_DEBITO.LANCAMENTO, NOTA_DEBITO.TOTAL, NOTA_DEBITO.NUMERO)
                    .from(NOTA_DEBITO_CANCELAMENTO).join(NOTA_DEBITO).on(NOTA_DEBITO.ID.eq(NOTA_DEBITO_CANCELAMENTO.NOTA))), falhas);

        bd.select(NOTA_CREDITO.NUMERO).from(NOTA_CREDITO).join(NOTA_CREDITO_LIQUIDACAO).on(NOTA_CREDITO_LIQUIDACAO.NOTA.eq(NOTA_CREDITO.ID))
            .groupBy(NOTA_CREDITO.ID).having(sum(NOTA_CREDITO_LIQUIDACAO.VALOR).ne(NOTA_CREDITO.TOTAL)).forEach(n -> falhas.add(new Falha(n.value1(), Motivo.LANCAMENTO_NAO_BATE)));
    }

    /** @param gravados lançamento, o documento que ele cita, valor e número */
    private void conferir(List<DeDocumento> lancados, Select<Record4<UUID, UUID, BigDecimal, String>> gravados, Set<Falha> falhas) {
        var porLancar = new LinkedHashMap<UUID, DeDocumento>();
        for (var l : lancados) porLancar.put(l.lancamento(), l);
        for (var g : bd.fetch(gravados)) {
            var l = porLancar.remove(g.value1());
            if (l == null || !l.documento().equals(g.value2()) || l.total() == null || l.total().compareTo(g.value3()) != 0 || !cita(l.historico(), g.value4()))
                falhas.add(new Falha(g.value4(), Motivo.LANCAMENTO_NAO_BATE));
        }
        for (var l : porLancar.values()) falhas.add(new Falha(numero(l.historico()), Motivo.LANCAMENTO_NAO_BATE));
    }

    private int verificar(Especie especie, Series.Estado serie, List<Series.Lacuna> lacunas, int lote, LinkedHashMap<UUID, DeDocumento> porLancar, Set<Falha> falhas) {
        int verificados = 0, esperado = 1;
        var anterior = Anterior.NENHUM;
        List<? extends Documento<?>> seguintes;
        do {
            seguintes = documentos.daSerie(especie.tabela, serie.serie(), esperado, lote);
            for (var d : seguintes) {
                var numero = d.texto("numero");
                emFalta(serie, lacunas, esperado, d.sequencia(), falhas);
                if (d.sequencia() > esperado) anterior = lacunas.stream().filter(l -> l.ate() == d.sequencia() - 1).findFirst().map(Anterior::de).orElse(anterior);
                if (lacunas.stream().anyMatch(l -> l.tem(d.sequencia()))) falhas.add(new Falha(numero, Motivo.LACUNA_NAO_BATE));
                esperado = d.sequencia() + 1;
                verificados++;
                if (d.sequencia() > serie.ultimo()) falhas.add(new Falha(numero, Motivo.NUMERO_ACIMA_DO_ULTIMO));
                var l = porLancar.remove(d.uuid("lancamento"));
                if (l == null || !l.documento().equals(d.uuid("id")) || l.total() == null || l.total().compareTo(d.valor("total")) != 0) falhas.add(new Falha(numero, Motivo.LANCAMENTO_NAO_BATE));
                if (!totaisCertos(d)) falhas.add(new Falha(numero, Motivo.TOTAIS_NAO_BATEM));
                if (!Documentos.intacto(d, anterior)) falhas.add(new Falha(numero, Motivo.HASH_NAO_BATE));
                // O gravado, e não o calculado: um documento alterado não acusa todos os seguintes.
                anterior = Anterior.de(d.cabecalho());
            }
        } while (seguintes.size() == lote);
        emFalta(serie, lacunas, esperado, serie.ultimo() + 1, falhas);
        return verificados;
    }

    /** O número que o histórico cita: o que vem depois de «factura», e só sem isso o que tiver a forma dos nossos, que um papel também pode ter no fim. */
    static String numero(String historico) {
        var citado = historico.replaceFirst("^.*" + ANTES_DO_NUMERO, "");
        if (!citado.equals(historico)) return citado.replaceFirst(" \\(.*", ""); // «(anulação de FR/2027/000001)»
        var n = NUMERO.matcher(historico);
        return n.find() ? n.group() : historico;
    }

    /** Se acaba neste número, inteiro: «A 12» não cita «12». */
    private static boolean cita(String historico, String numero) {
        return historico.matches(".*" + ANTES_DO_NUMERO + Pattern.quote(numero));
    }

    /** Um contador adulterado pode saltar milhões de números: param no máximo, para não esgotar a memória. */
    private static void emFalta(Series.Estado serie, List<Series.Lacuna> lacunas, int desde, int ate, Set<Falha> falhas) {
        for (int i = desde; i < ate && falhas.size() < MAXIMO; i++) {
            int n = i;
            if (lacunas.stream().noneMatch(l -> l.tem(n))) falhas.add(new Falha(serie.numero(n), Motivo.NUMERO_EM_FALTA));
        }
    }

    private static boolean totaisCertos(Documento<?> d) {
        return d.registos().size() == d.cabecalho().get("numero_de_linhas", Integer.class) && d.somar("subtotal").compareTo(d.valor("subtotal")) == 0
            && d.somar("iva").compareTo(d.valor("iva_total")) == 0 && d.valor("subtotal").add(d.valor("iva_total")).compareTo(d.valor("total")) == 0;
    }
}
