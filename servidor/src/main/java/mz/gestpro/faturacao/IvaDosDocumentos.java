package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.nucleo.DocumentosComIva;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.TaxasDeIva.Vigencia;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class IvaDosDocumentos implements DocumentosComIva {
    private final DSLContext bd;

    IvaDosDocumentos(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean comTaxaForaDe(List<Vigencia> tabela, LocalDate dia) {
        var data = field(name("data_emissao"), Instant.class);
        var taxa = field(name("taxa_iva"), BigDecimal.class);
        var emVigor = DSL.or(tabela.stream()
            .map(v -> taxa.eq(v.taxa()).and(data.ge(inicio(v.desde()))).and(v.ate() == null ? DSL.noCondition() : data.lt(inicio(v.ate().plusDays(1))))).toList());
        return Stream.of(Especie.FATURA, Especie.NOTA_DEBITO).anyMatch(e -> bd.fetchExists(DSL.selectOne().from(e.tabela).join(e.linhas).on(e.dono().eq(field(name("id"), UUID.class)))
            .where(data.ge(inicio(dia.plusDays(1))), DSL.not(emVigor))));
    }

    private static Instant inicio(LocalDate dia) {
        return dia.atStartOfDay(Maputo.FUSO).toInstant();
    }
}
