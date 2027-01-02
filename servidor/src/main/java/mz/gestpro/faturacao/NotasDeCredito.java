package mz.gestpro.faturacao;

import static mz.gestpro.faturacao.Saldos.NC_CANCELADA;
import static mz.gestpro.faturacao.Saldos.NC_LIQUIDADA;
import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_CREDITO;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_CREDITO_LINHA;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.faturacao.Vendas.LinhaACreditar;
import mz.gestpro.nucleo.Clientes.Adquirente;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.FaturaRecord;
import mz.gestprobd.tables.records.NotaCreditoLinhaRecord;
import mz.gestprobd.tables.records.NotaCreditoRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Emitir e cancelar. O que se faz ao valor de uma nota está em {@link Liquidacoes}. */
@Service
@Transactional
class NotasDeCredito {
    record Conteudo(UUID fatura, String motivo, Instant dataEmissao, List<LinhaACreditar> linhas) {}

    /** Com a fatura trancada e as contas feitas; falta numerar. */
    record PorEmitir(NotaCreditoRecord cabecalho, List<NotaCreditoLinhaRecord> linhas, Adquirente cliente, Instant data, BigDecimal total) {}

    enum Estado { EMITIDA, LIQUIDADA, CANCELADA }

    record Resumo(NotaCreditoRecord nota, Estado estado) {}

    record Pagina(List<Resumo> itens, int total) {}

    private record Creditado(BigDecimal quantidade, BigDecimal subtotal, BigDecimal iva, BigDecimal desconto) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;

    NotasDeCredito(DSLContext bd, Clock clock, Documentos documentos, Lancamentos lancamentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
    }

    Documento<NotaCreditoRecord> emitir(UUID id, Conteudo pedido, UUID autor) {
        // Duas notas da mesma fatura ao mesmo tempo: a segunda espera aqui e já conta com a primeira.
        documentos.trancar("fatura", pedido.fatura());
        documentos.trancar("nota", id);
        var emitida = documentos.procurar(NOTA_CREDITO, id);
        if (emitida.isPresent()) {
            if (!conteudo(emitida.get()).equals(pedido)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return emitida.get();
        }
        // Aqui, e não em emitir(PorEmitir): o POS chama essa já com o caixa e o stock presos, e tomou o período ao preparar.
        lancamentos.exigirPeriodoAberto(pedido.dataEmissao(), true);
        return emitir(preparar(id, pedido), autor);
    }

    /** @param pedido com {@code linhas} vazio, credita tudo o que resta */
    PorEmitir preparar(UUID id, Conteudo pedido) {
        if (bd.fetchExists(NOTA_CREDITO, NOTA_CREDITO.ID.eq(id))) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
        var fatura = documentos.obter(FATURA, pedido.fatura());
        var f = fatura.cabecalho();
        exigirDepoisDaFatura(pedido.dataEmissao(), f);

        var linhas = linhas(id, fatura, pedido.linhas());
        var total = Documento.somar(linhas, NotaCreditoLinhaRecord::getTotal);
        // Uma nota sem valor não corrige nada, e a base não a guarda.
        if (total.signum() == 0) throw new Recusa(CodigoErro.NC_EXCEDE_FATURA);

        var c = NOTA_CREDITO.newRecord();
        c.setId(id);
        c.setFatura(f.getId());
        c.setFaturaNumero(f.getNumero());
        c.setMotivo(pedido.motivo());
        // A quem se facturou, com os dados de então: o cliente pode ter mudado desde aí.
        var cliente = new Adquirente(f.getCliente(), f.getClienteNome(), f.getClienteNuit(), f.getClienteMorada(), 0, BigDecimal.ZERO);
        return new PorEmitir(c, linhas, cliente, pedido.dataEmissao(), total);
    }

    Documento<NotaCreditoRecord> emitir(PorEmitir nota, UUID autor) {
        return documentos.emitir(Series.Tipo.NOTA_CREDITO, nota.cabecalho(), nota.linhas(), nota.data(), nota.cliente(), autor, NotasDeCredito::lancamento);
    }

    /** Com a fatura trancada. */
    boolean temPorLiquidar(UUID fatura) {
        return bd.fetchExists(NOTA_CREDITO, NOTA_CREDITO.FATURA.eq(fatura), DSL.not(NC_LIQUIDADA), DSL.not(NC_CANCELADA));
    }

    static void exigirDepoisDaFatura(Instant data, FaturaRecord fatura) {
        if (Maputo.dia(data).isBefore(Maputo.dia(fatura.getDataEmissao()))) throw new Recusa(CodigoErro.NOTA_ANTERIOR_A_FATURA);
    }

    private List<NotaCreditoLinhaRecord> linhas(UUID nota, Documento<FaturaRecord> fatura, List<LinhaACreditar> pedidas) {
        var daFatura = fatura.registos().stream().collect(Collectors.toMap(r -> r.get("ordem", Integer.class), r -> r));
        if (pedidas.stream().map(LinhaACreditar::ordem).distinct().count() != pedidas.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (!daFatura.keySet().containsAll(pedidas.stream().map(LinhaACreditar::ordem).toList())) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        var creditado = creditado(fatura.uuid("id"));
        var aCreditar = pedidas.isEmpty() ? daFatura.keySet().stream().sorted().map(o -> new LinhaACreditar(o, null)).toList() : pedidas;

        var linhas = new ArrayList<NotaCreditoLinhaRecord>();
        for (var pedida : aCreditar) {
            var origem = daFatura.get(pedida.ordem());
            var linha = creditar(LinhaDeFatura.de(origem), creditado.get(pedida.ordem()), pedida.quantidade());
            if (linha == null) continue;
            var r = linha.em(new NotaCreditoLinhaRecord(), linhas.size());
            r.setNota(nota);
            r.setFatura(fatura.uuid("id"));
            r.setFaturaOrdem(pedida.ordem());
            r.setContaVendas(origem.get("conta_vendas", String.class));
            linhas.add(r);
        }
        return linhas;
    }

    /** As notas canceladas devolvem o que tinham creditado. */
    private Map<Integer, Creditado> creditado(UUID fatura) {
        var l = NOTA_CREDITO_LINHA;
        return bd.select(l.FATURA_ORDEM, sum(l.QUANTIDADE), sum(l.SUBTOTAL), sum(l.IVA), sum(l.DESCONTO))
            .from(l).join(NOTA_CREDITO).on(NOTA_CREDITO.ID.eq(l.NOTA)).where(l.FATURA.eq(fatura), DSL.not(NC_CANCELADA)).groupBy(l.FATURA_ORDEM)
            .fetchMap(l.FATURA_ORDEM, r -> new Creditado(r.value2(), r.value3(), r.value4(), r.value5()));
    }

    /**
     * Arredonda como uma fatura, sobre a parte do desconto. A que esgota a quantidade leva o que sobra do valor, para a soma das
     * notas dar a linha ao cêntimo; as anteriores nunca passam disso.
     *
     * @param quantidade {@code null}: o que resta. Devolve {@code null} se já não restar nada
     */
    private static LinhaDeFatura creditar(LinhaDeFatura l, Creditado feito, BigDecimal quantidade) {
        var antes = feito == null ? new Creditado(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO) : feito;
        var resta = l.quantidade().subtract(antes.quantidade());
        if (quantidade == null && resta.signum() == 0) return null;
        var q = quantidade == null ? resta : quantidade;
        if (q.compareTo(resta) > 0) throw new Recusa(CodigoErro.NC_EXCEDE_FATURA);
        BigDecimal desconto = l.desconto().subtract(antes.desconto()), subtotal = l.subtotal().subtract(antes.subtotal()), iva = l.iva().subtract(antes.iva());
        if (q.compareTo(resta) < 0) {
            desconto = l.desconto().multiply(q).divide(l.quantidade(), 2, RoundingMode.HALF_UP).min(desconto);
            subtotal = q.multiply(l.precoUnitario()).subtract(desconto).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).min(subtotal);
            iva = subtotal.multiply(l.taxaIva()).setScale(2, RoundingMode.HALF_UP).min(iva);
        }
        return new LinhaDeFatura(l.produto(), l.descricao(), q.setScale(4), l.precoUnitario(), desconto, l.taxaIva(), l.motivoIsencao(), subtotal, iva, subtotal.add(iva));
    }

    private static Conteudo conteudo(Documento<NotaCreditoRecord> d) {
        var n = d.cabecalho();
        return new Conteudo(n.getFatura(), n.getMotivo(), n.getDataEmissao(),
            d.registos().stream().map(l -> new LinhaACreditar(l.get("fatura_ordem", Integer.class), l.get("quantidade", BigDecimal.class))).toList());
    }

    private static Lancamento lancamento(Documento<?> d) {
        var numero = d.texto("numero");
        var partidas = new ArrayList<Partida>(Contas.receita(d, Lado.DEBITO, "NC " + numero + " — estorno receita"));
        partidas.add(new Partida(Contas.CLIENTES, Lado.CREDITO, d.valor("total"), "NC " + numero + " — redução clientes"));
        partidas.addAll(Contas.iva(d, Lado.DEBITO, "NC " + numero + " — estorno IVA"));
        return Contas.lancamento(d, "Nota de crédito " + numero, partidas);
    }

    /** Só enquanto não se fez nada ao valor dela. O documento fica; o lançamento desfaz-se com outro, de hoje. */
    void cancelar(UUID id, String motivo, UUID autor) {
        var nota = trancar(id);
        if (estado(id) != Estado.EMITIDA) throw new Recusa(CodigoErro.NOTA_JA_TERMINADA);
        var agora = clock.instant();
        exigirQueSePossaCancelar(lancamentos, nota.getDataEmissao(), agora, CodigoErro.NC_PERIODO_IVA_APURADO);
        var c = bd.newRecord(NOTA_CREDITO_CANCELAMENTO);
        c.setNota(id);
        c.setMotivo(motivo);
        c.setLancamento(lancamentos.estornar(nota.getLancamento(), agora, autor));
        c.setAutor(autor);
        c.setCanceladaEm(agora);
        c.insert();
        auditoria.registar("nota_credito", id.toString(), "CANCELAR", Map.of("estado", Estado.EMITIDA), Map.of("estado", Estado.CANCELADA, "motivo", motivo), autor);
    }

    /** O IVA de uma nota de um mês já apurado ou fechado está na declaração: corrige-se com outro documento. O estorno é de hoje, e o mês de hoje toma-se depois. */
    static void exigirQueSePossaCancelar(Lancamentos lancamentos, Instant emissao, Instant agora, CodigoErro recusa) {
        if (!lancamentos.aceitaLancamento(emissao, true)) throw new Recusa(recusa);
        lancamentos.exigirPeriodoAberto(agora, true);
    }

    /** A fatura primeiro: é a ordem de docs/contratos/servidor.md. */
    NotaCreditoRecord trancar(UUID id) {
        var nota = bd.fetchOptional(NOTA_CREDITO, NOTA_CREDITO.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        documentos.trancar("fatura", nota.getFatura());
        documentos.trancar("nota", id);
        return nota;
    }

    @Transactional(readOnly = true)
    Estado estado(UUID id) {
        return bd.select(NC_CANCELADA, NC_LIQUIDADA).from(NOTA_CREDITO).where(NOTA_CREDITO.ID.eq(id)).fetchSingle(r -> estado(r.value1(), r.value2()));
    }

    private static Estado estado(boolean cancelada, boolean liquidada) {
        return cancelada ? Estado.CANCELADA : liquidada ? Estado.LIQUIDADA : Estado.EMITIDA;
    }

    @Transactional(readOnly = true)
    Documento<NotaCreditoRecord> obter(UUID id) {
        return documentos.obter(NOTA_CREDITO, id);
    }

    @Transactional(readOnly = true)
    Pagina listar(String pesquisa, UUID fatura, int pagina) {
        var filtro = DSL.and(Documentos.pesquisa(pesquisa), fatura == null ? DSL.noCondition() : NOTA_CREDITO.FATURA.eq(fatura));
        return new Pagina(bd.select(NOTA_CREDITO, DSL.field(NC_CANCELADA), DSL.field(NC_LIQUIDADA)).from(NOTA_CREDITO).where(filtro)
            .orderBy(NOTA_CREDITO.DATA_EMISSAO.desc(), NOTA_CREDITO.SEQUENCIA.desc(), NOTA_CREDITO.ID).limit(Faturas.POR_PAGINA).offset((long) pagina * Faturas.POR_PAGINA)
            .fetch(r -> new Resumo(r.value1(), estado(r.value2(), r.value3()))), bd.fetchCount(NOTA_CREDITO, filtro));
    }
}
