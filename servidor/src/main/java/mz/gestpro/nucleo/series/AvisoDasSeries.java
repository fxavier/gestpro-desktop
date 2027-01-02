package mz.gestpro.nucleo.series;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import org.springframework.stereotype.Component;

/**
 * O que {@link DecisaoDasSeries#consultar} diz, sem olhar para o destino das cópias, que pode não responder. Não se perde nada: se o
 * destino desmentir o registo, quem o ouvir deixa-o escrito em {@code restauro}.
 */
@Component
class AvisoDasSeries implements FonteDeAvisos {
    private final RegistoDeSeries registo;

    AvisoDasSeries(RegistoDeSeries registo) {
        this.registo = registo;
    }

    @Override
    public String nome() {
        return "NUCLEO";
    }

    @Override
    public List<Aviso> avisos() {
        var porDecidir = registo.porDecidir();
        if (porDecidir.isPresent()) return List.of(aviso(porDecidir.get().getMotivo(), porDecidir.get().getDetectadoEm()));
        // Primeiro o ficheiro e depois a base, como em toda a parte.
        var ficheiro = registo.ler();
        return Optional.ofNullable(registo.motivo(ficheiro, registo.base())).map(m -> List.of(aviso(m.name(), null))).orElse(List.of());
    }

    /** Pára a venda: é para todos. */
    private static Aviso aviso(String motivo, java.time.Instant desde) {
        return new Aviso("SERIES_POR_CONFIRMAR", Gravidade.URGENTE, desde, Map.of("motivo", motivo), null);
    }
}
