package mz.gestpro.nucleo.series;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.FonteDeAvisos;
import org.springframework.stereotype.Component;

/** Avisa antes de {@link RegistoDeSeries#exigirEspaco} parar a emissão. */
@Component
class AvisoDoDisco implements FonteDeAvisos {
    private static final long POUCO = 2L << 30, QUASE_NADA = 500L << 20;

    private final Ficheiros ficheiros;

    AvisoDoDisco(Ficheiros ficheiros) {
        this.ficheiros = ficheiros;
    }

    @Override
    public String nome() {
        return "NUCLEO";
    }

    @Override
    public List<Aviso> avisos() {
        var livres = ficheiros.espacoLivre();
        if (livres >= POUCO) return List.of();
        var urgente = livres < QUASE_NADA;
        return List.of(new Aviso("DISCO_CHEIO", urgente ? Gravidade.URGENTE : Gravidade.AVISO, null, Map.of("livres", livres), urgente ? null : "core_tenancy:configurar"));
    }
}
