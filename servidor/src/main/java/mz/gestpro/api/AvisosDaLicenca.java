package mz.gestpro.api;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.licenciamento.InformacaoDaLicenca;
import mz.gestpro.licenciamento.LicencaDaInstalacao;
import mz.gestpro.licenciamento.RelogioDaInstalacao;
import mz.gestpro.licenciamento.Renovacao;
import org.springframework.stereotype.Component;

/** Os do licenciamento. Estão aqui porque os limites contam o que é da Identidade e do Inventário. */
@Component
class AvisosDaLicenca implements FonteDeAvisos {
    private static final String VE = "core_tenancy:configurar";
    private static final int A_ACABAR = 30;
    private static final Duration SEM_CONTACTO = Duration.ofDays(14);

    private final LicencaDaInstalacao licenca;
    private final RelogioDaInstalacao relogio;
    private final LimitesExcedidos limites;
    private final Renovacao renovacao;
    private final Clock clock;

    AvisosDaLicenca(LicencaDaInstalacao licenca, RelogioDaInstalacao relogio, LimitesExcedidos limites, Renovacao renovacao, Clock clock) {
        this.licenca = licenca;
        this.relogio = relogio;
        this.limites = limites;
        this.renovacao = renovacao;
        this.clock = clock;
    }

    @Override
    public String nome() {
        return "LICENCIAMENTO";
    }

    @Override
    public List<Aviso> avisos() {
        return licenca.consultarSemPrender(this::avisos);
    }

    private List<Aviso> avisos(InformacaoDaLicenca l) {
        var avisos = new ArrayList<Aviso>();
        switch (l.situacao()) {
            case LEITURA -> avisos.add(emLeitura(l));
            case TOLERANCIA -> avisos.add(daValidade("LICENCA_EM_TOLERANCIA", Gravidade.URGENTE, l.licenca().orElseThrow().validaAte(), l));
            case PROVISORIA -> avisos.add(new Aviso("PERIODO_PROVISORIO", Gravidade.URGENTE, null, Map.of("dias", l.diasRestantes().orElseThrow(), "ate", l.provisorio().orElseThrow().ate()), VE));
            case VALIDA -> {
                var dias = l.diasRestantes().orElseThrow();
                if (dias <= A_ACABAR) {
                    avisos.add(daValidade("LICENCA_A_ACABAR", dias <= 7 ? Gravidade.URGENTE : dias <= 15 ? Gravidade.FORTE : Gravidade.AVISO, null, l));
                    semContacto(dias, avisos);
                }
            }
        }
        if (l.relogioRecuado()) avisos.add(new Aviso("RELOGIO_RECUADO", Gravidade.URGENTE, null, Map.of(), null));
        for (var e : limites.de(l)) avisos.add(new Aviso("LIMITE_EXCEDIDO", Gravidade.FORTE, null, Map.of("limite", e.limite(), "tem", e.tem(), "permite", e.permite()), VE));
        return avisos;
    }

    private static Aviso daValidade(String codigo, Gravidade gravidade, Instant desde, InformacaoDaLicenca l) {
        return new Aviso(codigo, gravidade, desde, Map.of("dias", l.diasRestantes().orElseThrow(), "validaAte", l.licenca().orElseThrow().validaAte()), VE);
    }

    /** Pára a venda: é para todos. */
    private Aviso emLeitura(InformacaoDaLicenca l) {
        String motivo;
        Instant desde = null;
        var periodo = l.provisorio().filter(p -> !p.porIniciar());
        if (periodo.isPresent()) {
            var terminou = !periodo.get().ate().isAfter(relogio.agora());
            motivo = terminou ? "PROVISORIO_TERMINADO" : "PROVISORIO_PARADO";
            if (terminou) desde = periodo.get().ate();
        } else if (l.motivo().isPresent()) {
            motivo = l.motivo().get().name();
        } else {
            motivo = "LICENCA_TERMINADA";
            desde = l.licenca().orElseThrow().toleranciaAte();
        }
        return new Aviso("INSTALACAO_EM_LEITURA", Gravidade.URGENTE, desde, Map.of("motivo", motivo), null);
    }

    private void semContacto(int dias, List<Aviso> avisos) {
        renovacao.semContacto().filter(r -> !clock.instant().isBefore(r.desde().plus(SEM_CONTACTO))).ifPresent(r -> {
            var dados = new HashMap<String, Object>(Map.of("dias", dias));
            if (r.contactoEm() != null) dados.put("contactoEm", r.contactoEm());
            avisos.add(new Aviso("RENOVACAO_SEM_CONTACTO", Gravidade.AVISO, r.desde().plus(SEM_CONTACTO), dados, VE));
        });
    }
}
