package mz.gestpro.nucleo.cadastros;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.springframework.stereotype.Component;

/** A idade das taxas: o primeiro que se pergunta quando o IVA de um documento parece errado. */
@Component
class DiagnosticoDasTaxas implements SeccaoDoDiagnostico {
    private final TaxasDeIvaNaBase taxas;
    private final Clock clock;

    DiagnosticoDasTaxas(TaxasDeIvaNaBase taxas, Clock clock) {
        this.taxas = taxas;
        this.clock = clock;
    }

    @Override
    public String ficheiro() {
        return "taxas.json";
    }

    @Override
    public Object conteudo() {
        var t = taxas.consultar();
        return Map.of("pacote", t.numero(), "emitidoEm", t.emitidoEm(), "idadeEmDias", Duration.between(t.emitidoEm(), clock.instant()).toDays(), "iva", t.iva());
    }
}
