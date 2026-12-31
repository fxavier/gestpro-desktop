package mz.gestpro.caixa;

import static mz.gestprobd.Tables.MOVIMENTO_CAIXA;
import static mz.gestprobd.Tables.SESSAO_CAIXA;
import static mz.gestprobd.Tables.TERMINAL_POS;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.EstadoDeModulo;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.Talao;
import mz.gestprobd.tables.records.MovimentoCaixaRecord;
import mz.gestprobd.tables.records.SessaoCaixaRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * O dinheiro de cada Terminal POS, da abertura ao fecho. Nada aqui vai para a contabilidade: a abertura, as sangrias, os reforços
 * e a diferença ficam no relatório do caixa, como no gespro (ADR-0041). A ordem das trancas está em docs/contratos/servidor.md.
 */
@Service
@Transactional
class SessoesDeCaixa implements Caixas, UsoDoModulo {
    static final int POR_PAGINA = 50;
    private static final String FECHAR_DE_OUTRO = "caixa:fechar_de_outro", ABERTURA = "ABERTURA", FECHAMENTO = "FECHAMENTO";

    enum Estado { ABERTA, FECHADA, CANCELADA }

    /** O que se faz à mão, sem documento. */
    enum Manual {
        REFORCO("Reforço"), SANGRIA("Sangria");

        private final String nome;

        Manual(String nome) {
            this.nome = nome;
        }
    }

    record Sessao(SessaoCaixaRecord dados, BigDecimal entradas, BigDecimal saidas) {
        BigDecimal esperado() {
            return dados.getFundoInicial().add(entradas).subtract(saidas);
        }
    }

    record Pagina<T>(List<T> itens, int total) {}

    static final List<String> SAEM = List.of(Manual.SANGRIA.name(), Movimento.DEVOLUCAO.name(), Movimento.PAGAMENTO.name());
    /** A abertura e o fecho ficam de fora: o fundo já conta por si, e o fecho é uma contagem. */
    private static final Field<BigDecimal> ENTRADAS = total(SESSAO_CAIXA.TOTAL_ENTRADAS, Movimento.VENDA.name(), Movimento.RECEBIMENTO.name(), Manual.REFORCO.name()),
        SAIDAS = total(SESSAO_CAIXA.TOTAL_SAIDAS, SAEM.toArray(String[]::new));

    private final DSLContext bd;
    private final Clock clock;
    private final TerminaisPos terminais;
    private final Series series;
    private final RegistoExterno registo;
    private final Auditoria auditoria;
    private final ObjectProvider<AoTerminarCaixa> aoTerminar;
    private final EstadoDeModulo estado;

    SessoesDeCaixa(DSLContext bd, Clock clock, TerminaisPos terminais, Series series, RegistoExterno registo, Auditoria auditoria, ObjectProvider<AoTerminarCaixa> aoTerminar,
            EstadoDeModulo estado) {
        this.bd = bd;
        this.clock = clock;
        this.terminais = terminais;
        this.series = series;
        this.registo = registo;
        this.auditoria = auditoria;
        this.aoTerminar = aoTerminar;
        this.estado = estado;
    }

    @Override
    public Modulo modulo() {
        return Modulo.CAIXA;
    }

    /** Não há caixa sem terminal. */
    @Override
    public boolean jaUsado() {
        return bd.fetchExists(TERMINAL_POS);
    }

    Sessao abrir(UUID id, UUID terminal, BigDecimal fundo, UtilizadorAutenticado autor) {
        esperarPeloMesmoPedido("caixa:" + id);
        var existente = procurar(SESSAO_CAIXA.ID.eq(id), 0);
        if (!existente.isEmpty()) {
            var s = existente.getFirst().dados();
            if (!s.getTerminal().equals(terminal) || !s.getResponsavel().equals(autor.id()) || s.getFundoInicial().compareTo(fundo) != 0) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            registo.confirmarNoFim(); // não numera, mas devolve um número
            return existente.getFirst();
        }
        terminais.exigirLivre(terminal, autor.posto());

        var agora = clock.instant();
        var s = bd.newRecord(SESSAO_CAIXA);
        s.setId(id);
        s.setNumero(series.numerar(Series.Tipo.SESSAO_CAIXA, agora).texto());
        s.setTerminal(terminal);
        s.setResponsavel(autor.id());
        s.setEstado(Estado.ABERTA.name());
        s.setFundoInicial(fundo);
        s.setAbertaEm(agora);
        s.insert();
        acrescentar(UUID.randomUUID(), id, ABERTURA, fundo, "Abertura de caixa — fundo inicial " + fundo.toPlainString() + " MZN", null, null, autor.id());
        return consultar(id);
    }

    /** Uma sangria ou um reforço. Repetir o pedido devolve o caixa como está, mesmo que entretanto tenha fechado. */
    Sessao mover(UUID id, UUID sessao, Manual tipo, BigDecimal valor, String motivo, UtilizadorAutenticado autor) {
        var descricao = tipo.nome + ": " + motivo;
        esperarPeloMesmoPedido("movimento-caixa:" + id);
        var existente = bd.selectFrom(MOVIMENTO_CAIXA).where(MOVIMENTO_CAIXA.ID.eq(id)).fetchOne();
        if (existente != null) {
            if (!existente.getCriadoPor().equals(autor.id())) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            if (!existente.getSessao().equals(sessao) || !existente.getTipo().equals(tipo.name()) || existente.getValor().compareTo(valor) != 0
                || !existente.getDescricao().equals(descricao)) throw new Recusa(CodigoErro.MOVIMENTO_JA_REGISTADO);
            return consultar(sessao);
        }
        var s = consultar(sessao).dados();
        // Sem trancar o Terminal: se ele mudar de Posto agora mesmo, este movimento foi feito antes.
        terminais.exigirNoPosto(s.getTerminal(), autor.posto());
        if (!s.getResponsavel().equals(autor.id()) && !autor.permissoes().contains(FECHAR_DE_OUTRO)) throw new Recusa(CodigoErro.SESSAO_CAIXA_DE_OUTRO);
        if (tipo == Manual.SANGRIA) exigirAbertaComSaldo(sessao, autor.posto(), valor);
        else exigirAberta(sessao, autor.posto());
        acrescentar(id, sessao, tipo.name(), valor, descricao, null, null, autor.id());
        return consultar(sessao);
    }

    Sessao fechar(UUID id, BigDecimal contado, String observacoes, UtilizadorAutenticado autor) {
        var aprovador = exigirResponsavel(id, autor);
        var s = trancarParaTerminar(id);
        s.dados().setEstado(Estado.FECHADA.name());
        s.dados().setContado(contado);
        s.dados().setTotalEntradas(s.entradas());
        s.dados().setTotalSaidas(s.saidas());
        s.dados().setDiferenca(contado.subtract(s.esperado()));
        s.dados().setObservacoes(observacoes);
        // Antes de mudar o estado: a base não aceita movimentos num caixa terminado.
        acrescentar(UUID.randomUUID(), id, FECHAMENTO, contado, "Fecho de caixa — fundo final " + contado.toPlainString() + " MZN", null, null, autor.id());
        terminar(s.dados(), "FECHAR", autor.id(), aprovador);
        return consultar(id);
    }

    Sessao cancelar(UUID id, String motivo, UtilizadorAutenticado autor) {
        var aprovador = exigirResponsavel(id, autor);
        var s = trancarParaTerminar(id);
        if (bd.fetchExists(MOVIMENTO_CAIXA, MOVIMENTO_CAIXA.SESSAO.eq(id), MOVIMENTO_CAIXA.TIPO.ne(ABERTURA))) throw new Recusa(CodigoErro.CAIXA_COM_MOVIMENTOS);
        s.dados().setEstado(Estado.CANCELADA.name());
        s.dados().setMotivoCancelamento(motivo);
        terminar(s.dados(), "CANCELAR", autor.id(), aprovador);
        return consultar(id);
    }

    @Transactional(readOnly = true)
    Sessao consultar(UUID id) {
        return procurar(SESSAO_CAIXA.ID.eq(id), 0).stream().findFirst().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    @Transactional(readOnly = true)
    Pagina<Sessao> listar(UUID terminal, Estado estado, int pagina) {
        var filtro = DSL.and(terminal == null ? DSL.noCondition() : SESSAO_CAIXA.TERMINAL.eq(terminal),
            estado == null ? DSL.noCondition() : SESSAO_CAIXA.ESTADO.eq(estado.name()));
        return new Pagina<>(procurar(filtro, pagina), bd.fetchCount(SESSAO_CAIXA, filtro));
    }

    @Transactional(readOnly = true)
    Pagina<MovimentoCaixaRecord> movimentos(UUID sessao, int pagina) {
        consultar(sessao);
        var filtro = MOVIMENTO_CAIXA.SESSAO.eq(sessao);
        return new Pagina<>(bd.selectFrom(MOVIMENTO_CAIXA).where(filtro).orderBy(MOVIMENTO_CAIXA.CRIADO_EM, MOVIMENTO_CAIXA.ID)
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch(), bd.fetchCount(MOVIMENTO_CAIXA, filtro));
    }

    /** Só depois de terminado: a contagem é cega, e com o caixa aberto o papel mostrava o esperado a quem vai contar. */
    @Transactional(readOnly = true)
    ResumoDeCaixa.Dados resumir(UUID id) {
        var s = consultar(id);
        if (s.dados().getEstado().equals(Estado.ABERTA.name())) throw new Recusa(CodigoErro.TERMINAL_COM_CAIXA_ABERTO);
        var terminal = bd.fetchSingle(TERMINAL_POS, TERMINAL_POS.ID.eq(s.dados().getTerminal()));
        var somas = bd.select(MOVIMENTO_CAIXA.TIPO, count(), sum(MOVIMENTO_CAIXA.VALOR)).from(MOVIMENTO_CAIXA).where(MOVIMENTO_CAIXA.SESSAO.eq(id)).groupBy(MOVIMENTO_CAIXA.TIPO)
            .fetch(r -> new ResumoDeCaixa.Soma(r.value1(), r.value2(), ResumoDeCaixa.comSinal(r.value1(), r.value3())));
        var manuais = bd.selectFrom(MOVIMENTO_CAIXA).where(MOVIMENTO_CAIXA.SESSAO.eq(id), MOVIMENTO_CAIXA.TIPO.in(Manual.REFORCO.name(), Manual.SANGRIA.name()))
            .orderBy(MOVIMENTO_CAIXA.CRIADO_EM, MOVIMENTO_CAIXA.ID).fetch();
        return new ResumoDeCaixa.Dados(s, terminal, somas, manuais);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Aberta> abertaNoTerminal(UUID terminal) {
        return bd.selectFrom(SESSAO_CAIXA).where(SESSAO_CAIXA.TERMINAL.eq(terminal), SESSAO_CAIXA.ESTADO.eq(Estado.ABERTA.name()))
            .fetchOptional(SessoesDeCaixa::aberta);
    }

    @Override
    @Transactional(readOnly = true)
    public Situacao situacao(UUID sessao) {
        return bd.select(SESSAO_CAIXA.TERMINAL, TERMINAL_POS.POSTO, SESSAO_CAIXA.ESTADO).from(SESSAO_CAIXA).join(TERMINAL_POS).on(TERMINAL_POS.ID.eq(SESSAO_CAIXA.TERMINAL))
            .where(SESSAO_CAIXA.ID.eq(sessao)).fetchOptional(r -> new Situacao(r.value1(), r.value2(), r.value3().equals(Estado.ABERTA.name())))
            .orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    @Override
    @Transactional(readOnly = true)
    public void exigirNoPosto(UUID terminal, UUID posto) {
        terminais.exigirNoPosto(terminal, posto);
    }

    /** Sem a transacção de quem chama a tranca soltava-se logo, e o caixa podia fechar antes do movimento. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Aberta exigirAberta(UUID sessao, UUID posto) {
        var s = prender(sessao);
        terminais.exigirNoPosto(s.getTerminal(), posto);
        return aberta(s);
    }

    private SessaoCaixaRecord prender(UUID sessao) {
        estado.exigirActivo(Modulo.CAIXA);
        return exigirEstadoAberto(bd.selectFrom(SESSAO_CAIXA).where(SESSAO_CAIXA.ID.eq(sessao)).forShare().fetchOne());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Aberta exigirAbertaComSaldo(UUID sessao, UUID posto, BigDecimal valor) {
        estado.exigirActivo(Modulo.CAIXA);
        var s = trancar(sessao);
        terminais.exigirNoPosto(s.dados().getTerminal(), posto);
        if (s.esperado().compareTo(valor) < 0) throw new Recusa(CodigoErro.SALDO_DE_CAIXA_INSUFICIENTE);
        return aberta(s.dados());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) {
        // Quem chamou já a tem trancada, e isto não espera. Se se esqueceu, nem assim o movimento cai num caixa fechado.
        prender(sessao);
        acrescentar(UUID.randomUUID(), sessao, tipo.name(), valor, descricao, documentoTipo, documento, autor);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean recebeuNaVenda(UUID documento, UUID posto) {
        return bd.fetchExists(bd.selectOne().from(MOVIMENTO_CAIXA).join(SESSAO_CAIXA).on(SESSAO_CAIXA.ID.eq(MOVIMENTO_CAIXA.SESSAO))
            .join(TERMINAL_POS).on(TERMINAL_POS.ID.eq(SESSAO_CAIXA.TERMINAL))
            .where(MOVIMENTO_CAIXA.DOCUMENTO_ID.eq(documento), MOVIMENTO_CAIXA.TIPO.eq(Movimento.VENDA.name()), TERMINAL_POS.POSTO.eq(posto)));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] impulso(UUID sessao, UUID posto) {
        var aFrente = bd.fetchExists(bd.selectOne().from(SESSAO_CAIXA).join(TERMINAL_POS).on(TERMINAL_POS.ID.eq(SESSAO_CAIXA.TERMINAL))
            .where(SESSAO_CAIXA.ID.eq(sessao), SESSAO_CAIXA.ESTADO.eq(Estado.ABERTA.name()), TERMINAL_POS.POSTO.eq(posto)));
        return aFrente ? Talao.soGaveta() : null;
    }

    /** O gancho corre antes da tranca, porque uma venda tranca primeiro a sessão POS. Por isso o estado se lê de novo depois. */
    private Sessao trancarParaTerminar(UUID id) {
        exigirEstadoAberto(consultar(id).dados());
        aoTerminar.orderedStream().forEach(a -> a.antesDeTerminar(id));
        return trancar(id);
    }

    /** No caixa de outro, só com a permissão ou com a aprovação de quem a tem, que se devolve para a Auditoria. */
    private Optional<UUID> exigirResponsavel(UUID id, UtilizadorAutenticado autor) {
        return consultar(id).dados().getResponsavel().equals(autor.id()) ? Optional.empty() : autor.exigir(FECHAR_DE_OUTRO);
    }

    /** Os totais lêem-se numa instrução à parte: só assim incluem o que gravou quem tinha a tranca antes. */
    private Sessao trancar(UUID id) {
        exigirEstadoAberto(bd.selectFrom(SESSAO_CAIXA).where(SESSAO_CAIXA.ID.eq(id)).forUpdate().fetchOne());
        return consultar(id);
    }

    private void terminar(SessaoCaixaRecord s, String operacao, UUID autor, Optional<UUID> aprovador) {
        s.setTerminadaEm(clock.instant());
        s.setTerminadaPor(autor);
        s.update();
        var depois = new LinkedHashMap<String, String>();
        depois.put("estado", s.getEstado());
        if (s.getMotivoCancelamento() != null) depois.put("motivo", s.getMotivoCancelamento());
        aprovador.ifPresent(a -> depois.put("aprovadaPor", a.toString()));
        auditoria.registar("sessao_caixa", s.getId().toString(), operacao, Map.of("estado", Estado.ABERTA), depois, autor);
    }

    /** Dois pedidos com o mesmo id: o segundo espera aqui e encontra o que o primeiro gravou. */
    private void esperarPeloMesmoPedido(String chave) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val(chave));
    }

    private void acrescentar(UUID id, UUID sessao, String tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) {
        var m = bd.newRecord(MOVIMENTO_CAIXA);
        m.setId(id);
        m.setSessao(sessao);
        m.setTipo(tipo);
        m.setValor(valor.setScale(2)); // com mais casas é um defeito de quem chama: a base arredondava em silêncio
        m.setDescricao(descricao);
        m.setDocumentoTipo(documentoTipo);
        m.setDocumentoId(documento);
        m.setCriadoPor(autor);
        m.setCriadoEm(clock.instant());
        m.insert();
    }

    private List<Sessao> procurar(Condition filtro, int pagina) {
        return bd.select(SESSAO_CAIXA, ENTRADAS, SAIDAS).from(SESSAO_CAIXA).where(filtro).orderBy(SESSAO_CAIXA.ABERTA_EM.desc(), SESSAO_CAIXA.NUMERO.desc())
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch(r -> new Sessao(r.value1(), r.value2(), r.value3()));
    }

    private static SessaoCaixaRecord exigirEstadoAberto(SessaoCaixaRecord s) {
        if (s == null) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        if (!s.getEstado().equals(Estado.ABERTA.name())) throw new Recusa(CodigoErro.SESSAO_CAIXA_FECHADA);
        return s;
    }

    private static Aberta aberta(SessaoCaixaRecord s) {
        return new Aberta(s.getId(), s.getTerminal(), s.getResponsavel());
    }

    /** O do fecho, se já houve; senão, a soma dos movimentos. */
    private static Field<BigDecimal> total(Field<BigDecimal> doFecho, String... tipos) {
        return coalesce(doFecho, field(select(sum(MOVIMENTO_CAIXA.VALOR)).from(MOVIMENTO_CAIXA)
            .where(MOVIMENTO_CAIXA.SESSAO.eq(SESSAO_CAIXA.ID), MOVIMENTO_CAIXA.TIPO.in(tipos))), inline(new BigDecimal("0.00")));
    }
}
