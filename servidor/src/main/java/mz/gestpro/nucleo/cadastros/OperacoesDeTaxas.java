package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;

import java.time.Clock;
import java.util.List;
import mz.gestpro.contratos.Operacao;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperacoesDeTaxas {
    private final TaxasDeIvaNaBase taxas;
    private final Clock clock;

    OperacoesDeTaxas(TaxasDeIvaNaBase taxas, Clock clock) {
        this.taxas = taxas;
        this.clock = clock;
    }

    @GetMapping("/api/v1/taxas-iva")
    @Operacao(classe = CONSULTA, modulo = NUCLEO)
    List<String> listarTaxasDeIva() {
        return taxas.vigentes(clock.instant()).stream().map(TaxasDeIvaNaBase::texto).toList();
    }
}
