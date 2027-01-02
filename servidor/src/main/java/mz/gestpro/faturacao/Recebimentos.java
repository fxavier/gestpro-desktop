package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_DEBITO;
import static mz.gestprobd.Tables.RECEBIMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO_ANULACAO;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Meios.Escolha;
import mz.gestpro.faturacao.NotasDeCredito.Estado;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Gaveta.Movimento;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestprobd.tables.records.RecebimentoRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que se recebe depois da emissão, de faturas e de notas de débito. Um recebimento não se altera: anula-se. */
@Service
@Transactional
class Recebimentos {
    /** Nos lançamentos. Não é o da fatura, para a verificação de integridade não o tomar por uma segunda emissão. */
    static final String DOCUMENTO = "Recebimento";

    record Pedido(UUID id, BigDecimal valor, Instant recebidoEm, Escolha por, String observacoes) {}

    /** @param motivoDaAnulacao vazio se não foi anulado */
    record Recebido(RecebimentoRecord recebimento, String motivoDaAnulacao, boolean naoCobrado) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final NotasDeDebito notasDeDebito;
    private final Saldos saldos;
    private final Meios meios;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;

    Recebimentos(DSLContext bd, Clock clock, Documentos documentos, NotasDeDebito notasDeDebito, Saldos saldos, Meios meios, Lancamentos lancamentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.notasDeDebito = notasDeDebito;
        this.saldos = saldos;
        this.meios = meios;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
    }

    Recebido receberFatura(UUID fatura, Pedido p, UtilizadorAutenticado autor) {
        return receberFatura(fatura, p, clock.instant(), autor);
    }

    /** @param registadoEm o instante em que se registou a própria factura, se for no mesmo passo ({@link Contingencia}) */
    Recebido receberFatura(UUID fatura, Pedido p, Instant registadoEm, UtilizadorAutenticado autor) {
        // Dois recebimentos ao mesmo tempo: o segundo espera aqui e já conta com o primeiro.
        documentos.trancar("fatura", fatura);
        var repetido = repetido(fatura, null, p);
        if (repetido.isPresent()) return repetido.get();
        var f = bd.fetchOptional(FATURA, FATURA.ID.eq(fatura)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        exigirDepoisDaEmissao(p.recebidoEm(), f.getDataEmissao());
        documentos.exigirQueNaoSejaFutura(p.recebidoEm());
        if (p.valor().compareTo(saldos.daFatura(fatura).aReceber()) > 0) throw new Recusa(CodigoErro.PAGAMENTO_EXCEDE_SALDO);
        return receber(fatura, null, "da factura " + f.getNumero(), p, registadoEm, autor);
    }

    /** Uma nota de débito paga-se inteira. */
    Recebido receberNotaDeDebito(UUID nota, Pedido p, UtilizadorAutenticado autor) {
        var n = notasDeDebito.trancar(nota);
        var repetido = repetido(null, nota, p);
        if (repetido.isPresent()) return repetido.get();
        if (notasDeDebito.estado(nota) != Estado.EMITIDA) throw new Recusa(CodigoErro.NOTA_JA_TERMINADA);
        exigirDepoisDaEmissao(p.recebidoEm(), n.getDataEmissao());
        documentos.exigirQueNaoSejaFutura(p.recebidoEm());
        int diferenca = p.valor().compareTo(n.getTotal());
        if (diferenca != 0) throw new Recusa(diferenca > 0 ? CodigoErro.PAGAMENTO_EXCEDE_SALDO : CodigoErro.PEDIDO_INVALIDO);
        return receber(null, nota, "da nota de débito " + n.getNumero(), p, clock.instant(), autor);
    }

    static void exigirDepoisDaEmissao(Instant data, Instant emissao) {
        if (Maputo.dia(data).isBefore(Maputo.dia(emissao))) throw new Recusa(CodigoErro.PAGAMENTO_ANTERIOR_A_EMISSAO);
    }

    /** Também tranca o id: o mesmo pode vir para dois documentos ao mesmo tempo. */
    private Optional<Recebido> repetido(UUID fatura, UUID nota, Pedido p) {
        documentos.trancar("recebimento", p.id());
        var gravado = ler(RECEBIMENTO.ID.eq(p.id())).stream().findFirst();
        gravado.map(Recebido::recebimento).ifPresent(r -> {
            if (!pedido(r).equals(p) || !Objects.equals(r.getFatura(), fatura) || !Objects.equals(r.getNotaDebito(), nota)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
        });
        return gravado;
    }

    private static Pedido pedido(RecebimentoRecord r) {
        return new Pedido(r.getId(), r.getValor(), r.getRecebidoEm(), new Escolha(Meio.valueOf(r.getMeio()), r.getContaBancaria(), r.getSessaoCaixa()), r.getObservacoes());
    }

    /** Os que se registaram com a factura, mesmo os que depois se anularam. Os seguintes são sempre de um instante posterior. */
    Set<Pedido> registadosEm(UUID fatura, Instant quando) {
        return bd.selectFrom(RECEBIMENTO).where(RECEBIMENTO.FATURA.eq(fatura), RECEBIMENTO.REGISTADO_EM.eq(quando)).fetchSet(Recebimentos::pedido);
    }

    private Recebido receber(UUID fatura, UUID nota, String deQue, Pedido p, Instant registadoEm, UtilizadorAutenticado autor) {
        var destino = meios.resolver(p.por(), autor);
        var emDinheiro = p.por().meio() == Meio.DINHEIRO;
        lancamentos.exigirPeriodoAberto(p.recebidoEm(), false);
        if (emDinheiro) meios.exigirAberta(p.por().sessaoCaixa(), autor.posto());
        var historico = "Recebimento " + deQue;
        var r = bd.newRecord(RECEBIMENTO);
        r.setId(p.id());
        r.setFatura(fatura);
        r.setNotaDebito(nota);
        r.setValor(p.valor());
        r.setRecebidoEm(p.recebidoEm());
        r.setMeio(p.por().meio().name());
        r.setContaBancaria(p.por().contaBancaria());
        r.setSessaoCaixa(p.por().sessaoCaixa());
        r.setObservacoes(p.observacoes());
        r.setLancamento(lancamentos.registar(new Lancamento(destino.diario(), p.recebidoEm(), "PAGAMENTO", DOCUMENTO, p.id(), historico, autor.id(),
            List.of(new Partida(destino.conta(), Lado.DEBITO, p.valor(), historico), new Partida(Contas.CLIENTES, Lado.CREDITO, p.valor(), historico)))));
        r.setAutor(autor.id());
        r.setRegistadoEm(registadoEm);
        r.insert();
        if (emDinheiro) meios.registar(p.por().sessaoCaixa(), Movimento.RECEBIMENTO, p.valor(), historico, DOCUMENTO, p.id(), autor.id());
        return new Recebido(r, null, false);
    }

    /**
     * O dinheiro sai de uma sessão aberta agora, que pode não ser aquela onde entrou.
     *
     * @param naoCobrado um cheque devolvido ou uma transferência que falhou: o dinheiro nunca entrou, e por isso não há o que devolver
     */
    Recebido anular(UUID id, String motivo, UUID sessaoCaixa, boolean naoCobrado, UtilizadorAutenticado autor) {
        var r = bd.fetchOptional(RECEBIMENTO, RECEBIMENTO.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (r.getFatura() != null) documentos.trancar("fatura", r.getFatura());
        else documentos.trancar("nota", r.getNotaDebito());
        if (bd.fetchExists(RECEBIMENTO_ANULACAO, RECEBIMENTO_ANULACAO.RECEBIMENTO.eq(id))) throw new Recusa(CodigoErro.RECEBIMENTO_JA_ANULADO);
        // O Consumidor Final nunca fica a dever: o que ele pagou só volta por uma nota de crédito.
        if (r.getFatura() != null && bd.fetchValue(FATURA.CLIENTE, FATURA.ID.eq(r.getFatura())).equals(Clientes.CONSUMIDOR_FINAL)) throw new Recusa(CodigoErro.CLIENTE_TECNICO);
        var meio = Meio.valueOf(r.getMeio());
        var emDinheiro = meio == Meio.DINHEIRO;
        meios.exigirPermissao(meio, autor);
        if (naoCobrado && meio != Meio.CHEQUE && meio != Meio.TRANSFERENCIA) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        // Com a fatura trancada. O que uma nota já devolveu por conta de um cheque sem cobertura volta a ser dívida do cliente. De uma nota de débito nunca se devolve nada: só se anula o recebimento, e uma vez.
        if (!naoCobrado && r.getFatura() != null && !saldos.podeAnular(r.getFatura(), r.getValor())) throw new Recusa(CodigoErro.RECEBIMENTO_JA_DEVOLVIDO);
        var agora = clock.instant();
        lancamentos.exigirPeriodoAberto(agora, false);
        if (emDinheiro) meios.exigirAbertaComSaldo(sessaoCaixa, autor.posto(), r.getValor());
        else if (sessaoCaixa != null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);

        var a = bd.newRecord(RECEBIMENTO_ANULACAO);
        a.setRecebimento(id);
        a.setMotivo(motivo);
        a.setSessaoCaixa(sessaoCaixa);
        a.setNaoCobrado(naoCobrado);
        a.setLancamento(lancamentos.estornar(r.getLancamento(), agora, autor.id()));
        a.setAutor(autor.id());
        a.setAnuladoEm(agora);
        if (naoCobrado && r.getFatura() != null) {
            var antes = saldos.entradas(r.getFatura());
            a.setFicouRecebido(antes.recebido().subtract(r.getValor()));
            a.setFicouDevolvido(antes.devolvido());
        }
        a.insert();
        var numero = r.getFatura() != null ? bd.fetchValue(FATURA.NUMERO, FATURA.ID.eq(r.getFatura())) : bd.fetchValue(NOTA_DEBITO.NUMERO, NOTA_DEBITO.ID.eq(r.getNotaDebito()));
        if (emDinheiro) meios.registar(sessaoCaixa, Movimento.DEVOLUCAO, r.getValor(), "Anulação do recebimento de " + numero, DOCUMENTO, id, autor.id());
        auditoria.registar("recebimento", id.toString(), "ANULAR", Map.of("anulado", false), Map.of("anulado", true, "motivo", motivo, "naoCobrado", naoCobrado), autor.id());
        return new Recebido(r, motivo, naoCobrado);
    }

    @Transactional(readOnly = true)
    List<Recebido> daFatura(UUID fatura) {
        if (!bd.fetchExists(FATURA, FATURA.ID.eq(fatura))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        return ler(RECEBIMENTO.FATURA.eq(fatura));
    }

    /** O que está de pé, se houver. */
    @Transactional(readOnly = true)
    Optional<Recebido> daNotaDeDebito(UUID nota) {
        return ler(RECEBIMENTO.NOTA_DEBITO.eq(nota).and(Saldos.RECEBIMENTO_VIVO)).stream().findFirst();
    }

    private List<Recebido> ler(Condition quais) {
        return bd.select(RECEBIMENTO, RECEBIMENTO_ANULACAO.MOTIVO, RECEBIMENTO_ANULACAO.NAO_COBRADO).from(RECEBIMENTO).leftJoin(RECEBIMENTO_ANULACAO).on(RECEBIMENTO_ANULACAO.RECEBIMENTO.eq(RECEBIMENTO.ID))
            .where(quais).orderBy(RECEBIMENTO.REGISTADO_EM, RECEBIMENTO.ID).fetch(r -> new Recebido(r.value1(), r.value2(), Boolean.TRUE.equals(r.value3())));
    }
}
