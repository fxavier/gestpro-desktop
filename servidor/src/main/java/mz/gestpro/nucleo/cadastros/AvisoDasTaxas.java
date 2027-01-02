package mz.gestpro.nucleo.cadastros;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class AvisoDasTaxas implements FonteDeAvisos {
    private static final Duration ANTIGAS = Duration.ofDays(180);

    private final TaxasDeIvaNaBase taxas;
    private final Clock clock;

    AvisoDasTaxas(TaxasDeIvaNaBase taxas, Clock clock) {
        this.taxas = taxas;
        this.clock = clock;
    }

    @Override
    public String nome() {
        return "NUCLEO";
    }

    @Override
    @Transactional(readOnly = true)
    public List<Aviso> avisos() {
        var emitidoEm = taxas.consultar().emitidoEm();
        var idade = Duration.between(emitidoEm, clock.instant());
        if (idade.compareTo(ANTIGAS) <= 0) return List.of();
        return List.of(new Aviso("TAXAS_ANTIGAS", Gravidade.AVISO, emitidoEm.plus(ANTIGAS), Map.of("dias", idade.toDays()), "core_tenancy:configurar"));
    }
}
