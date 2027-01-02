package mz.gestpro.nucleo.contabilidade;

import static mz.gestprobd.Tables.FECHO_PERIODO;
import static mz.gestprobd.Tables.REABERTURA_PERIODO;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.ImpedimentosDoFecho;
import mz.gestpro.nucleo.contabilidade.Meses.Historia;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import org.jooq.DSLContext;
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

    private static final String TABELA = "fecho_periodo", ACEITAVEL = "INTEGRIDADE_FALHADA", REABRIR = "financas:periodo:reabrir";

    private final DSLContext bd;
    private final Clock clock;
    private final Periodos periodos;
    private final Meses meses;
    private final Apuramentos apuramentos;
    private final Balancetes balancetes;
    private final RegistoExterno registo;
    private final ObjectProvider<ImpedimentosDoFecho> dosModulos;
    private final Auditoria auditoria;

    Fechos(DSLContext bd, Clock clock, Periodos periodos, Meses meses, Apuramentos apuramentos, Balancetes balancetes, RegistoExterno registo, ObjectProvider<ImpedimentosDoFecho> dosModulos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.periodos = periodos;
        this.meses = meses;
        this.apuramentos = apuramentos;
        this.balancetes = balancetes;
        this.registo = registo;
        this.dosModulos = dosModulos;
        this.auditoria = auditoria;
    }

    /**
     * O mesmo {@code id} é um pedido repetido, e não faz nada, enquanto esse fecho estiver em vigor. Gasto noutro mês, ou num fecho que se
     * reabriu, recusa-se: quem repete não pode ler que o mês está fechado.
     *
     * @param integridadeAceite porque se fecha com a verificação em falha, ou nulo. Só fica gravado se foi preciso
     */
    void fechar(YearMonth mes, UUID id, String integridadeAceite, UtilizadorAutenticado autor) {
        if (integridadeAceite != null && !autor.permissoes().contains(REABRIR)) throw new Recusa(CodigoErro.SEM_PERMISSAO);
        periodos.tomar(mes);
        var historia = meses.ler();
        var emVigor = historia.fechados().get(mes);
        if (emVigor != null && emVigor.getId().equals(id)) return;
        if (bd.fetchExists(FECHO_PERIODO, FECHO_PERIODO.ID.eq(id))) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
        apuramentos.exigirAcabado(mes);
        if (historia.estado(mes) == Estado.FECHADO) throw new Recusa(CodigoErro.PERIODO_JA_FECHADO);
        var balancete = balancete(mes);
        var impedimentos = impedimentos(historia, mes, balancete);
        var aceitou = integridadeAceite != null && impedimentos.removeIf(i -> i.codigo().equals(ACEITAVEL));
        if (!impedimentos.isEmpty()) throw new Recusa(impedimentos);

        var versao = bd.fetchCount(FECHO_PERIODO, FECHO_PERIODO.PERIODO.eq(mes.toString())) + 1;
        var linhas = balancete.stream().map(c -> new LinhaDoBalancete(c.codigo(), texto(c.debitos()), texto(c.creditos()), texto(c.saldo()))).toList();
        bd.insertInto(FECHO_PERIODO)
            .set(FECHO_PERIODO.ID, id).set(FECHO_PERIODO.PERIODO, mes.toString()).set(FECHO_PERIODO.VERSAO, versao).set(FECHO_PERIODO.APURAMENTO, historia.apurados().get(mes).getId())
            .set(FECHO_PERIODO.BALANCETE, JSONB.valueOf(JsonMapper.shared().writeValueAsString(linhas))).set(FECHO_PERIODO.SEM_CUSTO_DAS_VENDAS, true)
            .set(FECHO_PERIODO.INTEGRIDADE_ACEITE, aceitou ? integridadeAceite : null).set(FECHO_PERIODO.POR, autor.id()).set(FECHO_PERIODO.EM, clock.instant())
            .execute();
        var depois = new HashMap<String, Object>(Map.of("mes", mes.toString(), "versao", versao));
        if (aceitou) depois.put("integridadeAceite", integridadeAceite);
        auditoria.registar(TABELA, id.toString(), "FECHAR", Map.of(), depois, autor.id());
    }

    void reabrir(YearMonth mes, String motivo, UUID autor) {
        periodos.tomar(mes);
        var historia = meses.ler();
        var fecho = historia.fechados().get(mes);
        if (fecho == null) throw new Recusa(CodigoErro.PERIODO_NAO_FECHADO);
        if (historia.fechados().higherKey(mes) != null) throw new Recusa(CodigoErro.PERIODO_SEGUINTE_FECHADO);
        if (historia.declarado(mes)) throw new Recusa(CodigoErro.IVA_JA_DECLARADO);

        var r = REABERTURA_PERIODO;
        bd.insertInto(r).set(r.FECHO, fecho.getId()).set(r.MOTIVO, motivo).set(r.POR, autor).set(r.EM, clock.instant()).execute();
        auditoria.registar(TABELA, fecho.getId().toString(), "REABRIR", Map.of(), Map.of("mes", mes.toString(), "motivo", motivo), autor);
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
