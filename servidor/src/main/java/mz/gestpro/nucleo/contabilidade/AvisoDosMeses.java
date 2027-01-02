package mz.gestpro.nucleo.contabilidade;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.nucleo.HoraDoServidor;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Um mês tem até ao dia 10 do seguinte para se fechar. */
@Component
class AvisoDosMeses implements FonteDeAvisos {
    private static final int PRAZO = 10;

    private final Meses meses;
    private final HoraDoServidor hora;

    AvisoDosMeses(Meses meses, HoraDoServidor hora) {
        this.meses = meses;
        this.hora = hora;
    }

    @Override
    public String nome() {
        return "NUCLEO";
    }

    @Override
    @Transactional(readOnly = true)
    public List<Aviso> avisos() {
        // Assim, um mês que ficou para trás não deixa de se avisar nos primeiros dez dias de cada mês.
        var limite = YearMonth.from(Maputo.dia(hora.agora()).minusDays(PRAZO));
        var historia = meses.ler();
        var porFechar = historia.comMovimento().headSet(limite, false).stream().filter(m -> historia.estado(m) != Estado.FECHADO).toList();
        if (porFechar.isEmpty()) return List.of();
        var mes = porFechar.getFirst();
        var desde = mes.plusMonths(1).atDay(PRAZO + 1).atStartOfDay(Maputo.FUSO).toInstant();
        return List.of(new Aviso("MES_POR_FECHAR", Gravidade.AVISO, desde, Map.of("mes", mes.toString(), "quantos", porFechar.size()), "financas:fechar_periodo"));
    }
}
