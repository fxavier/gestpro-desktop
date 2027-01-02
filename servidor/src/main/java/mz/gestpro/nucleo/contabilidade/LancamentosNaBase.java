package mz.gestpro.nucleo.contabilidade;

import static java.util.stream.Collectors.toCollection;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.DIARIO;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.max;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class LancamentosNaBase implements Lancamentos {
    /** IVA dedutível, liquidado e regularizações: o que o apuramento salda. */
    private static final Pattern DO_IVA = Pattern.compile("443[234]");

    private final DSLContext bd;
    private final Clock clock;
    private final Periodos periodos;

    LancamentosNaBase(DSLContext bd, Clock clock, Periodos periodos) {
        this.bd = bd;
        this.clock = clock;
        this.periodos = periodos;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void exigirPeriodoAberto(Instant data, boolean fiscal) {
        var mes = mes(data);
        periodos.partilhar(mes);
        var estado = periodos.estado(mes);
        if (!estado.aceita(fiscal)) throw new Recusa(estado == Periodos.Estado.FECHADO ? CodigoErro.PERIODO_FECHADO : CodigoErro.PERIODO_IVA_APURADO, Map.of("mes", mes.toString()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean aceitaLancamento(Instant data, boolean fiscal) {
        periodos.partilhar(mes(data));
        return periodos.estado(mes(data)).aceita(fiscal);
    }

    /** Sem transacção aberta o diário soltava-se antes de o documento existir: por isso é obrigatória. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID registar(Lancamento l) {
        return gravar(l, null, false);
    }

    /** O do apuramento do IVA, e o do estorno dele: entram num mês já apurado, que a todos os outros se recusa. Quem chama tem o mês só para si. */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID registarDoApuramento(Lancamento l) {
        return gravar(l, null, true);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    UUID estornarDoApuramento(UUID lancamento, Instant data, UUID autor) {
        return estornar(lancamento, data, autor, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID estornar(UUID lancamento, Instant data, UUID autor) {
        return estornar(lancamento, data, autor, false);
    }

    private UUID estornar(UUID lancamento, Instant data, UUID autor, boolean doApuramento) {
        var l = bd.selectFrom(LANCAMENTO).where(LANCAMENTO.ID.eq(lancamento)).fetchSingle();
        var contrarias = bd.selectFrom(PARTIDA).where(PARTIDA.LANCAMENTO.eq(lancamento)).orderBy(PARTIDA.ORDEM)
            .fetch(p -> new Partida(p.getConta(), Lado.valueOf(p.getLado()) == Lado.DEBITO ? Lado.CREDITO : Lado.DEBITO, p.getValor(), p.getHistorico()));
        return gravar(new Lancamento(l.getDiario(), data, l.getOrigem(), ESTORNO, lancamento, "ESTORNO: " + l.getHistorico(), autor, contrarias), lancamento, doApuramento);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean aceita(String conta) {
        return bd.fetchExists(CONTA_PGC, CONTA_PGC.CODIGO.eq(conta), CONTA_PGC.ACEITA_LANCAMENTO.isTrue());
    }

    private UUID gravar(Lancamento l, UUID estorna, boolean doApuramento) {
        var total = verificar(l.partidas());
        // A base arredonda aos microssegundos, o que podia empurrar a data para o mês seguinte ao do período.
        var data = l.data().truncatedTo(ChronoUnit.MICROS);
        var mes = mes(data);
        var periodo = mes.toString();
        // Não é aqui que se recusa: quem chama já perguntou, no seu lugar da ordem das trancas. As contas conferem-se para apanhar quem perguntou mal.
        var fiscal = !doApuramento && l.partidas().stream().anyMatch(p -> DO_IVA.matcher(p.conta()).lookingAt());
        if (!periodos.estado(mes).aceita(fiscal)) throw new IllegalStateException("O mês " + mes + " já não aceita este lançamento");

        exigir(bd.selectFrom(DIARIO).where(DIARIO.CODIGO.eq(l.diario())).forUpdate().fetchOptional().isPresent(), "Diário desconhecido: " + l.diario());
        // Numa instrução à parte: só assim vê o que gravou quem tinha a tranca antes.
        var ultimo = bd.select(max(LANCAMENTO.NUMERO)).from(LANCAMENTO)
            .where(LANCAMENTO.DIARIO.eq(l.diario()), LANCAMENTO.PERIODO.eq(periodo)).fetchSingle().value1();

        var id = UUID.randomUUID();
        bd.insertInto(LANCAMENTO)
            .set(LANCAMENTO.ID, id).set(LANCAMENTO.DIARIO, l.diario()).set(LANCAMENTO.PERIODO, periodo)
            .set(LANCAMENTO.NUMERO, ultimo == null ? 1 : ultimo + 1).set(LANCAMENTO.DATA, data).set(LANCAMENTO.ORIGEM, l.origem())
            .set(LANCAMENTO.DOCUMENTO_TIPO, l.documentoTipo()).set(LANCAMENTO.DOCUMENTO_ID, l.documentoId())
            .set(LANCAMENTO.HISTORICO, l.historico()).set(LANCAMENTO.VALOR_TOTAL, total)
            .set(LANCAMENTO.CRIADO_POR, l.autor()).set(LANCAMENTO.CRIADO_EM, clock.instant())
            .set(LANCAMENTO.ESTORNA, estorna)
            .execute();
        for (int i = 0; i < l.partidas().size(); i++) {
            var p = l.partidas().get(i);
            bd.insertInto(PARTIDA)
                .set(PARTIDA.LANCAMENTO, id).set(PARTIDA.ORDEM, i).set(PARTIDA.CONTA, p.conta()).set(PARTIDA.LADO, p.lado().name())
                .set(PARTIDA.VALOR, p.valor()).set(PARTIDA.HISTORICO, p.historico())
                .execute();
        }
        return id;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DeDocumento> deDocumentos(String documentoTipo) {
        var debitos = sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(Lado.DEBITO.name()));
        var creditos = sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(Lado.CREDITO.name()));
        var certo = coalesce(debitos.eq(LANCAMENTO.VALOR_TOTAL).and(creditos.eq(LANCAMENTO.VALOR_TOTAL)), false);
        return bd.select(LANCAMENTO.ID, LANCAMENTO.DOCUMENTO_ID, LANCAMENTO.HISTORICO, when(certo, LANCAMENTO.VALOR_TOTAL))
            .from(LANCAMENTO).leftJoin(PARTIDA).on(PARTIDA.LANCAMENTO.eq(LANCAMENTO.ID))
            .where(LANCAMENTO.DOCUMENTO_TIPO.eq(documentoTipo)).groupBy(LANCAMENTO.ID).orderBy(LANCAMENTO.DATA, LANCAMENTO.NUMERO)
            .fetch(l -> new DeDocumento(l.value1(), l.value2(), l.value3(), l.value4()));
    }

    private static YearMonth mes(Instant data) {
        return YearMonth.from(Maputo.dia(data));
    }

    /** Antes de trancar o diário. Devolve o total, que é o de cada lado. */
    private BigDecimal verificar(List<Partida> partidas) {
        exigir(partidas.size() >= 2, "Um lançamento tem pelo menos duas partidas");
        for (var p : partidas) exigir(p.valor().signum() >= 0 && p.valor().scale() <= 2, "Valor inválido na conta " + p.conta());
        var debitos = somar(partidas, Lado.DEBITO);
        exigir(debitos.compareTo(somar(partidas, Lado.CREDITO)) == 0, "Partidas desequilibradas");

        var contas = partidas.stream().map(Partida::conta).collect(toCollection(TreeSet::new));
        contas.removeAll(bd.select(CONTA_PGC.CODIGO).from(CONTA_PGC).where(CONTA_PGC.CODIGO.in(contas), CONTA_PGC.ACEITA_LANCAMENTO.isTrue())
            .fetchSet(CONTA_PGC.CODIGO));
        exigir(contas.isEmpty(), "Contas que não aceitam lançamentos: " + contas);
        return debitos;
    }

    private static BigDecimal somar(List<Partida> partidas, Lado lado) {
        return partidas.stream().filter(p -> p.lado() == lado).map(Partida::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void exigir(boolean condicao, String defeito) {
        if (!condicao) throw new IllegalArgumentException(defeito);
    }
}
