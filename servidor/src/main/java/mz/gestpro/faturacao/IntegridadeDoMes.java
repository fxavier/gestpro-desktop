package mz.gestpro.faturacao;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.nucleo.ImpedimentosDoFecho;
import mz.gestpro.nucleo.Maputo;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Só se fecha um mês com os documentos conferidos depois de ele acabar. Uma verificação que não chegou ao fim não conta. */
@Component
@Order(1)
class IntegridadeDoMes implements ImpedimentosDoFecho {
    private final Verificacoes verificacoes;

    IntegridadeDoMes(Verificacoes verificacoes) {
        this.verificacoes = verificacoes;
    }

    @Override
    public List<Impedimento> doMes(YearMonth mes) {
        var ultima = verificacoes.ultima();
        var acabou = mes.plusMonths(1).atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
        if (ultima.resultado() == null || ultima.feitaEm().isBefore(acabou)) return List.of(new Impedimento("INTEGRIDADE_POR_VERIFICAR", Map.of()));
        return ultima.resultado().falhas().isEmpty() ? List.of() : List.of(new Impedimento("INTEGRIDADE_FALHADA", Map.of()));
    }
}
