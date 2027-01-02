package mz.gestpro.copias;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.copias.OperacoesDeCopias.Situacao;
import mz.gestprobd.tables.records.CopiaRecord;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Só do que está na base: olhar para o destino pode demorar mais do que um aviso pode esperar. */
@Component
class AvisosDasCopias implements FonteDeAvisos {
    private static final Duration TESTE_ANTIGO = Duration.ofDays(14);
    private static final String VE = "core_tenancy:configurar";

    private final Vigia vigia;
    private final Clock clock;

    AvisosDasCopias(Vigia vigia, Clock clock) {
        this.vigia = vigia;
        this.clock = clock;
    }

    @Override
    public String nome() {
        return "COPIAS";
    }

    @Override
    @Transactional(readOnly = true)
    public List<Aviso> avisos() {
        var avisos = new ArrayList<Aviso>();
        var agora = clock.instant();
        var situacao = OperacoesDeCopias.situacao(vigia);
        if (situacao != Situacao.ACTIVAS) avisos.add(new Aviso("COPIAS_POR_CONFIGURAR", Gravidade.FORTE, null, Map.of("falta", situacao.name()), VE));
        var boa = vigia.ultimaCopia();
        if (OperacoesDeCopias.atrasada(situacao, boa, agora)) {
            var dados = new HashMap<String, Object>();
            boa.ifPresent(c -> dados.put("ultimaEm", c.getIniciadaEm()));
            vigia.ultimaTentativa().map(CopiaRecord::getErro).ifPresent(e -> dados.put("erro", e));
            avisos.add(new Aviso("COPIA_ATRASADA", Gravidade.FORTE, boa.map(c -> c.getIniciadaEm().plus(OperacoesDeCopias.ATRASADA)).orElse(null), dados, VE));
        }
        var teste = vigia.ultimoTeste();
        if (teste.isPresent() && teste.get().getErro() != null) {
            var t = teste.get();
            avisos.add(new Aviso("RESTAURO_POR_TESTAR", Gravidade.FORTE, t.getIniciadaEm(), Map.of("ultimoEm", t.getIniciadaEm(), "erro", t.getErro()), VE));
        } else {
            // Se nunca se testou, conta-se da primeira cópia: antes dela não havia o que testar.
            teste.or(vigia::primeiraCopia).map(CopiaRecord::getIniciadaEm).filter(desde -> antigo(desde, agora)).ifPresent(desde ->
                avisos.add(new Aviso("RESTAURO_POR_TESTAR", Gravidade.AVISO, desde.plus(TESTE_ANTIGO), teste.isPresent() ? Map.of("ultimoEm", desde) : Map.of(), VE)));
        }
        return avisos;
    }

    private static boolean antigo(Instant desde, Instant agora) {
        return Duration.between(desde, agora).abs().compareTo(TESTE_ANTIGO) > 0;
    }
}
