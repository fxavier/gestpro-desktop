package mz.gestpro.nucleo.contabilidade;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.nucleo.ImpedimentosDoFecho;
import mz.gestpro.nucleo.contabilidade.Meses.Historia;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Fechar e reabrir um mês, pelas regras de docs/contratos/periodos.md. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class Fechos {
    /** Como fica gravada: em texto com 2 casas. O saldo é o acumulado, segundo a natureza da conta. */
    record LinhaDoBalancete(String conta, String debitos, String creditos, String saldo) {}

    private final Balancetes balancetes;
    private final RegistoExterno registo;
    private final ObjectProvider<ImpedimentosDoFecho> dosModulos;

    Fechos(Balancetes balancetes, RegistoExterno registo, ObjectProvider<ImpedimentosDoFecho> dosModulos) {
        this.balancetes = balancetes;
        this.registo = registo;
        this.dosModulos = dosModulos;
    }

    /** Todos de uma vez, e pela ordem do contrato. Um mês já fechado não tem nenhum. */
    List<Impedimento> impedimentos(Historia historia, YearMonth mes) {
        return historia.estado(mes) == Estado.FECHADO ? List.of() : impedimentos(historia, mes, balancete(mes));
    }

    private List<Impedimento> impedimentos(Historia historia, YearMonth mes, List<Balancetes.Conta> balancete) {
        var todos = new ArrayList<Impedimento>();
        if (!historia.apurados().containsKey(mes)) todos.add(new Impedimento("IVA_POR_APURAR", Map.of()));
        historia.porFecharAntesDe(mes).ifPresent(m -> todos.add(new Impedimento("MES_ANTERIOR_ABERTO", Map.of("mes", m.toString()))));
        if (Balancetes.total(balancete, Balancetes.Conta::debitos).compareTo(Balancetes.total(balancete, Balancetes.Conta::creditos)) != 0) todos.add(new Impedimento("BALANCETE_DESEQUILIBRADO", Map.of()));
        try {
            registo.exigirSeriesDecididas();
        } catch (Recusa e) {
            todos.add(new Impedimento(e.codigo().name(), Map.of()));
        }
        dosModulos.orderedStream().forEach(m -> todos.addAll(m.doMes(mes)));
        return todos;
    }

    private List<Balancetes.Conta> balancete(YearMonth mes) {
        return balancetes.entre(Apuramentos.inicio(mes), Apuramentos.fim(mes));
    }

    private static String texto(BigDecimal valor) {
        return valor.setScale(2).toPlainString();
    }

    static List<LinhaDoBalancete> lido(JSONB gravado) {
        return JsonMapper.shared().readValue(gravado.data(), new TypeReference<>() {});
    }
}
