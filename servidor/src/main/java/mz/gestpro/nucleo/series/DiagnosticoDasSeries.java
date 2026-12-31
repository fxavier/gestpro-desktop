package mz.gestpro.nucleo.series;

import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.springframework.stereotype.Component;

/** A situação do registo externo e o último número de cada série, na base e no registo. */
@Component
class DiagnosticoDasSeries implements SeccaoDoDiagnostico {
    private final DecisaoDasSeries series;

    DiagnosticoDasSeries(DecisaoDasSeries series) {
        this.series = series;
    }

    @Override
    public String ficheiro() {
        return "series.json";
    }

    @Override
    public Object conteudo() {
        return series.consultar();
    }
}
