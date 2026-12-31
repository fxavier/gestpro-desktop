package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.DocumentosComIva;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.TaxasDeIva.Vigencia;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record5;
import org.jooq.Select;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class IvaDosDocumentos implements DocumentosComIva {
    private static final Field<UUID> ID = field(name("id"), UUID.class);
    private static final Field<String> TIPO = field(name("tipo"), String.class), NUMERO = field(name("numero"), String.class);
    private static final Field<Instant> DATA = field(name("data_emissao"), Instant.class);
    private static final Field<BigDecimal> TAXA = field(name("taxa_iva"), BigDecimal.class);

    private final DSLContext bd;

    IvaDosDocumentos(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public int contarAfectados(List<Vigencia> tabela) {
        return bd.fetchCount(afectados(tabela));
    }

    @Override
    public List<Afectado> listarAfectados(List<Vigencia> tabela, int pagina) {
        return bd.selectFrom(afectados(tabela).asTable("afectado")).orderBy(DATA, NUMERO, ID).limit(Faturas.POR_PAGINA).offset((long) pagina * Faturas.POR_PAGINA)
            .fetch(r -> new Afectado(r.value1(), r.value2(), r.value3(), r.value4(), List.of(r.value5())));
    }

    private static Select<Record5<UUID, String, String, Instant, BigDecimal[]>> afectados(List<Vigencia> tabela) {
        return daEspecie(Especie.FATURA, TIPO, tabela).unionAll(daEspecie(Especie.NOTA_DEBITO, inline(Especie.NOTA_DEBITO.name()), tabela));
    }

    private static Select<Record5<UUID, String, String, Instant, BigDecimal[]>> daEspecie(Especie e, Field<String> tipo, List<Vigencia> tabela) {
        var emVigor = DSL.or(tabela.stream()
            .map(v -> TAXA.eq(v.taxa()).and(DATA.ge(inicio(v.desde()))).and(v.ate() == null ? DSL.noCondition() : DATA.lt(inicio(v.ate().plusDays(1))))).toList());
        return DSL.select(ID, tipo.as(TIPO), NUMERO, DATA, DSL.arrayAggDistinct(TAXA).orderBy(TAXA.desc()).as("taxas"))
            .from(e.tabela).join(e.linhas).on(e.dono().eq(ID)).where(DSL.not(emVigor)).groupBy(ID);
    }

    private static Instant inicio(LocalDate dia) {
        return dia.atStartOfDay(Maputo.FUSO).toInstant();
    }
}
