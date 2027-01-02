package mz.gestpro.nucleo.series;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.nucleo.series.RegistoDeSeries.Ficheiro;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * O que {@link DecisaoDasSeries#consultar} diz, sem olhar para o destino das cópias, que pode não responder. Não se perde nada: se o
 * destino desmentir o registo, quem o ouvir deixa-o escrito em {@code restauro}.
 */
@Component
class AvisoDasSeries implements FonteDeAvisos {
    private final RegistoDeSeries registo;
    private final TransactionTemplate transaccao;

    AvisoDasSeries(RegistoDeSeries registo, PlatformTransactionManager gestor) {
        this.registo = registo;
        this.transaccao = new TransactionTemplate(gestor);
    }

    @Override
    public String nome() {
        return "NUCLEO";
    }

    @Override
    public List<Aviso> avisos() {
        // Este não depende do disco, que pode não responder.
        var porDecidir = transaccao.execute(t -> porDecidir());
        return porDecidir.isEmpty() ? registo.comparar(this::avisos, a -> !a.isEmpty()) : porDecidir;
    }

    /** Outra vez o que está por decidir: pode ter-se detectado entretanto. */
    private List<Aviso> avisos(Ficheiro ficheiro) {
        var porDecidir = porDecidir();
        var motivo = registo.motivo(ficheiro, registo.base());
        return !porDecidir.isEmpty() || motivo == null ? porDecidir : List.of(aviso(motivo.name(), null));
    }

    private List<Aviso> porDecidir() {
        return registo.porDecidir().map(r -> aviso(r.getMotivo(), r.getDetectadoEm())).stream().toList();
    }

    /** Pára a venda: é para todos. */
    private static Aviso aviso(String motivo, java.time.Instant desde) {
        return new Aviso("SERIES_POR_CONFIRMAR", Gravidade.URGENTE, desde, Map.of("motivo", motivo), null);
    }
}
