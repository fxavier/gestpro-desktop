package mz.gestpro.nucleo.contabilidade;

import static mz.gestprobd.Tables.APURAMENTO_IVA;
import static mz.gestprobd.Tables.APURAMENTO_IVA_DECLARACAO;
import static mz.gestprobd.Tables.APURAMENTO_IVA_ESTORNO;
import static mz.gestprobd.Tables.APURAMENTO_IVA_LINHA;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.DocumentosComIva;
import mz.gestpro.nucleo.HoraDoServidor;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.contabilidade.ApuramentoDoIva.Movimento;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Apurar, estornar e declarar o IVA de um mês, pelas regras de docs/contratos/periodos.md. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class Apuramentos {
    private static final String TABELA = "apuramento_iva";
    /** Onde a Faturação lança todo o IVA das vendas, seja qual for a taxa. */
    private static final String DAS_VENDAS = "44331";
    private static final BigDecimal TOLERANCIA = new BigDecimal("0.01");

    record Linha(String conta, BigDecimal taxa, BigDecimal base, BigDecimal imposto, BigDecimal divergencia) {}

    private final DSLContext bd;
    private final Clock clock;
    private final HoraDoServidor hora;
    private final Periodos periodos;
    private final Meses meses;
    private final LancamentosNaBase lancamentos;
    private final DocumentosComIva documentos;
    private final Auditoria auditoria;

    Apuramentos(DSLContext bd, Clock clock, HoraDoServidor hora, Periodos periodos, Meses meses, LancamentosNaBase lancamentos, DocumentosComIva documentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.hora = hora;
        this.periodos = periodos;
        this.meses = meses;
        this.lancamentos = lancamentos;
        this.documentos = documentos;
        this.auditoria = auditoria;
    }

    void apurar(YearMonth mes, UUID autor) {
        periodos.tomar(mes);
        exigirAcabado(mes);
        var historia = meses.ler();
        if (historia.saltado(mes)) throw new Recusa(CodigoErro.PERIODO_SEGUINTE_APURADO);
        var estado = historia.estado(mes);
        if (estado != Estado.ABERTO) throw new Recusa(estado == Estado.FECHADO ? CodigoErro.PERIODO_FECHADO : CodigoErro.PERIODO_JA_APURADO);
        historia.porApurarAntesDe(mes).ifPresent(m -> {
            throw new Recusa(CodigoErro.PERIODO_ANTERIOR_POR_APURAR, Map.of("mes", m.toString()));
        });

        var movimentos = movimentos(LANCAMENTO.PERIODO.eq(mes.toString()).and(PARTIDA.CONTA.startsWith("443")));
        if (movimentos.stream().anyMatch(m -> m.conta().startsWith("4432") && m.debitos().compareTo(m.creditos()) != 0)) throw new Recusa(CodigoErro.PRORATA_NAO_SUPORTADO);
        var credito = movimentos(LANCAMENTO.PERIODO.lt(mes.toString()).and(PARTIDA.CONTA.eq("4438"))).stream().map(m -> m.debitos().subtract(m.creditos())).findFirst().orElse(BigDecimal.ZERO);
        var contas = ApuramentoDoIva.calcular(movimentos, credito);

        var id = UUID.randomUUID();
        var lancamento = contas.partidas().isEmpty() ? null : lancamentos.registarDoApuramento(new Lancamento("OP", ultimoInstante(mes), "AJUSTE", "ApuramentoIva", id,
            "Apuramento IVA " + mes, autor, contas.partidas()));
        var versao = bd.fetchCount(APURAMENTO_IVA, APURAMENTO_IVA.PERIODO.eq(mes.toString())) + 1;
        bd.insertInto(APURAMENTO_IVA)
            .set(APURAMENTO_IVA.ID, id).set(APURAMENTO_IVA.PERIODO, mes.toString()).set(APURAMENTO_IVA.VERSAO, versao).set(APURAMENTO_IVA.LANCAMENTO, lancamento)
            .set(APURAMENTO_IVA.LIQUIDADO, contas.liquidado()).set(APURAMENTO_IVA.DEDUTIVEL, contas.dedutivel()).set(APURAMENTO_IVA.REGULARIZACOES, contas.regularizacoes())
            .set(APURAMENTO_IVA.CREDITO_ANTERIOR, contas.creditoAnterior()).set(APURAMENTO_IVA.SALDO, contas.saldo())
            .set(APURAMENTO_IVA.SEM_IVA_DAS_COMPRAS, true).set(APURAMENTO_IVA.POR, autor).set(APURAMENTO_IVA.EM, clock.instant())
            .execute();
        var linhas = linhas(contas.partidas(), documentos.basePorTaxa(mes));
        for (int i = 0; i < linhas.size(); i++) {
            var l = linhas.get(i);
            bd.insertInto(APURAMENTO_IVA_LINHA)
                .set(APURAMENTO_IVA_LINHA.APURAMENTO, id).set(APURAMENTO_IVA_LINHA.ORDEM, i).set(APURAMENTO_IVA_LINHA.CONTA, l.conta()).set(APURAMENTO_IVA_LINHA.TAXA, l.taxa())
                .set(APURAMENTO_IVA_LINHA.BASE, l.base()).set(APURAMENTO_IVA_LINHA.IMPOSTO, l.imposto()).set(APURAMENTO_IVA_LINHA.DIVERGENCIA, l.divergencia())
                .execute();
        }
        auditoria.registar(TABELA, id.toString(), "APURAR", Map.of(), Map.of("mes", mes.toString(), "versao", versao, "saldo", contas.saldo().toPlainString()), autor);
    }

    /**
     * Uma linha por taxa, com a base e o IVA dos documentos, e uma por cada outra conta saldada. O que a conta das vendas tiver a mais
     * ou a menos do que os documentos sai numa linha sem base, para a soma dar sempre o que se lançou, e é essa a divergência.
     */
    static List<Linha> linhas(List<Partida> partidas, List<DocumentosComIva.BasePorTaxa> bases) {
        var linhas = new ArrayList<Linha>();
        var semDocumento = partidas.stream().filter(p -> p.conta().equals(DAS_VENDAS)).map(Apuramentos::imposto).findFirst().orElse(BigDecimal.ZERO);
        for (var b : bases) {
            if (b.base().signum() == 0 && b.iva().signum() == 0) continue;
            linhas.add(new Linha(DAS_VENDAS, b.taxa(), b.base(), b.iva(), null));
            semDocumento = semDocumento.subtract(b.iva());
        }
        if (semDocumento.signum() != 0) linhas.add(new Linha(DAS_VENDAS, null, null, semDocumento, semDocumento.abs().compareTo(TOLERANCIA) > 0 ? semDocumento : null));
        // A 4435 é só de passagem.
        partidas.stream().filter(p -> !p.conta().equals(DAS_VENDAS) && !p.conta().equals("4435")).forEach(p -> linhas.add(new Linha(p.conta(), null, null, imposto(p), null)));
        return linhas;
    }

    /** Negativo se a conta tinha o saldo do lado contrário. Na 4437 e na 4438 é o valor, como no gespro. */
    private static BigDecimal imposto(Partida p) {
        var contrario = p.conta().startsWith("4432") ? Lado.DEBITO : Lado.CREDITO;
        return p.conta().matches("443[234].*") && p.lado() == contrario ? p.valor().negate() : p.valor();
    }

    private List<Movimento> movimentos(Condition quais) {
        var debitos = coalesce(sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(Lado.DEBITO.name())), BigDecimal.ZERO);
        var creditos = coalesce(sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(Lado.CREDITO.name())), BigDecimal.ZERO);
        return bd.select(PARTIDA.CONTA, debitos, creditos).from(PARTIDA).join(LANCAMENTO).on(LANCAMENTO.ID.eq(PARTIDA.LANCAMENTO)).where(quais)
            .groupBy(PARTIDA.CONTA).orderBy(PARTIDA.CONTA.collate("C")).fetch(m -> new Movimento(m.value1(), m.value2(), m.value3()));
    }

    void estornar(YearMonth mes, String motivo, UUID autor) {
        periodos.tomar(mes);
        var historia = meses.ler();
        var apuramento = historia.apurados().get(mes);
        if (apuramento == null) throw new Recusa(CodigoErro.PERIODO_NAO_APURADO);
        if (historia.declarado(mes)) throw new Recusa(CodigoErro.IVA_JA_DECLARADO);
        if (historia.estado(mes) == Estado.FECHADO) throw new Recusa(CodigoErro.PERIODO_FECHADO);
        if (historia.apurados().higherKey(mes) != null) throw new Recusa(CodigoErro.PERIODO_SEGUINTE_APURADO);

        var contrario = apuramento.getLancamento() == null ? null : lancamentos.estornarDoApuramento(apuramento.getLancamento(), ultimoInstante(mes), autor);
        var e = APURAMENTO_IVA_ESTORNO;
        bd.insertInto(e).set(e.APURAMENTO, apuramento.getId()).set(e.LANCAMENTO, contrario).set(e.MOTIVO, motivo).set(e.POR, autor).set(e.EM, clock.instant()).execute();
        auditoria.registar(TABELA, apuramento.getId().toString(), "ESTORNAR", Map.of(), Map.of("mes", mes.toString(), "motivo", motivo), autor);
    }

    /** @param visto o apuramento que quem declara tinha à frente: se já for outro, são números que ninguém viu */
    void declarar(YearMonth mes, UUID visto, LocalDate entregueEm, String referencia, UUID autor) {
        periodos.tomar(mes);
        var historia = meses.ler();
        var apuramento = historia.apurados().get(mes);
        if (apuramento == null || !apuramento.getId().equals(visto)) throw new Recusa(CodigoErro.PERIODO_NAO_APURADO);
        if (historia.declarado(mes)) throw new Recusa(CodigoErro.IVA_JA_DECLARADO);
        if (entregueEm.isBefore(mes.atEndOfMonth()) || entregueEm.isAfter(Maputo.dia(hora.agora()))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);

        var d = APURAMENTO_IVA_DECLARACAO;
        bd.insertInto(d).set(d.APURAMENTO, apuramento.getId()).set(d.ENTREGUE_EM, entregueEm).set(d.REFERENCIA, referencia).set(d.POR, autor).set(d.EM, clock.instant()).execute();
        auditoria.registar(TABELA, apuramento.getId().toString(), "DECLARAR", Map.of(), Map.of("mes", mes.toString(), "entregueEm", entregueEm.toString(), "referencia", referencia), autor);
    }

    void exigirAcabado(YearMonth mes) {
        if (hora.recuado()) throw new Recusa(CodigoErro.RELOGIO_RECUADO);
        if (hora.agora().isBefore(fim(mes))) throw new Recusa(CodigoErro.PERIODO_POR_TERMINAR);
    }

    static Instant inicio(YearMonth mes) {
        return mes.atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
    }

    /** O primeiro instante do mês seguinte. */
    static Instant fim(YearMonth mes) {
        return inicio(mes.plusMonths(1));
    }

    /** Ao milissegundo, como no gespro. */
    private static Instant ultimoInstante(YearMonth mes) {
        return fim(mes).minusMillis(1);
    }
}
