package mz.gestpro.caixa;

import static mz.gestprobd.Tables.SESSAO_CAIXA;
import static mz.gestprobd.Tables.TERMINAL_POS;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.nucleo.ImpedimentosDoFecho;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Um caixa aberto no mês, ou antes dele, ainda pode ter dinheiro desse mês por contar. */
@Component
@Order(2)
class CaixasPorFechar implements ImpedimentosDoFecho {
    private final DSLContext bd;

    CaixasPorFechar(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public List<Impedimento> doMes(YearMonth mes) {
        var terminais = bd.select(TERMINAL_POS.ID, TERMINAL_POS.NOME).from(SESSAO_CAIXA).join(TERMINAL_POS).on(TERMINAL_POS.ID.eq(SESSAO_CAIXA.TERMINAL))
            .where(SESSAO_CAIXA.ESTADO.eq(SessoesDeCaixa.Estado.ABERTA.name()), SESSAO_CAIXA.ABERTA_EM.lt(mes.plusMonths(1).atDay(1).atStartOfDay(Maputo.FUSO).toInstant()))
            .orderBy(TERMINAL_POS.NOME, TERMINAL_POS.CODIGO).fetch(t -> Map.of("id", t.value1(), "nome", t.value2()));
        return terminais.isEmpty() ? List.of() : List.of(new Impedimento("CAIXA_ABERTO", Map.of("terminais", terminais)));
    }
}
