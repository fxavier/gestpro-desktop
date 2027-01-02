package mz.gestpro.faturacao;

import static mz.gestpro.faturacao.Saldos.ND_CANCELADA;
import static mz.gestpro.faturacao.Saldos.ND_RECEBIDA;
import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_DEBITO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.faturacao.NotasDeCredito.Estado;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.NotaDebitoLinhaRecord;
import mz.gestprobd.tables.records.NotaDebitoRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Um valor a mais que o cliente passa a dever, com ou sem fatura de referência. Recebe-se por inteiro, em {@link Recebimentos}. */
@Service
@Transactional
class NotasDeDebito {
    enum Natureza {
        ACERTO_PRECO("711"), JUROS_MORA("781"), PENALIZACAO("769"), DESPESAS_REPERCUTIDAS(null), OUTRO(null);

        /** A que se credita se o pedido não trouxer outra; vazia: tem de trazer. */
        private final String conta;

        Natureza(String conta) {
            this.conta = conta;
        }

        /** As despesas repercutidas abatem um gasto; o resto é rendimento. */
        private String classe() {
            return this == DESPESAS_REPERCUTIDAS ? "6" : "7";
        }
    }

    /** @param contaCredito a pedida, ou vazia */
    record Conteudo(UUID cliente, UUID fatura, Natureza natureza, String contaCredito, String motivo, Instant dataEmissao, List<LinhaDeFatura> linhas) {
        Conteudo {
            if (contaCredito == null) contaCredito = natureza.conta;
        }
    }

    record Resumo(NotaDebitoRecord nota, Estado estado) {}

    record Pagina(List<Resumo> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final Clientes clientes;
    private final TaxasDeIva taxas;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;

    NotasDeDebito(DSLContext bd, Clock clock, Documentos documentos, Clientes clientes, TaxasDeIva taxas, Lancamentos lancamentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.clientes = clientes;
        this.taxas = taxas;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
    }

    Documento<NotaDebitoRecord> emitir(UUID id, Conteudo pedido, UUID autor) {
        documentos.trancar("nota", id);
        var emitida = documentos.procurar(NOTA_DEBITO, id);
        if (emitida.isPresent()) {
            if (!conteudo(emitida.get()).equals(pedido)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return emitida.get();
        }

        if (pedido.cliente().equals(Clientes.CONSUMIDOR_FINAL)) throw new Recusa(CodigoErro.CLIENTE_TECNICO);
        // Também a um cliente desactivado: a dívida pode ser de antes.
        var cliente = clientes.obter(pedido.cliente());
        var conta = pedido.contaCredito();
        if (conta == null || !conta.startsWith(pedido.natureza().classe()) || !lancamentos.aceita(conta)) throw new Recusa(CodigoErro.CONTA_CREDITO_INVALIDA);
        taxas.exigirVigentes(pedido.linhas().stream().map(LinhaDeFatura::taxaIva).collect(Collectors.toSet()), pedido.dataEmissao());
        lancamentos.exigirPeriodoAberto(pedido.dataEmissao(), true);
        if (Documento.somar(pedido.linhas(), LinhaDeFatura::total).signum() == 0) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);

        var c = NOTA_DEBITO.newRecord();
        c.setId(id);
        if (pedido.fatura() != null) {
            var fatura = documentos.obter(FATURA, pedido.fatura()).cabecalho();
            if (!fatura.getCliente().equals(pedido.cliente())) throw new Recusa(CodigoErro.FATURA_DE_OUTRO_CLIENTE);
            NotasDeCredito.exigirDepoisDaFatura(pedido.dataEmissao(), fatura);
            c.setFatura(fatura.getId());
            c.setFaturaNumero(fatura.getNumero());
        }
        c.setNatureza(pedido.natureza().name());
        c.setContaCredito(conta);
        c.setMotivo(pedido.motivo());
        var linhas = IntStream.range(0, pedido.linhas().size()).mapToObj(i -> {
            var r = pedido.linhas().get(i).em(new NotaDebitoLinhaRecord(), i);
            r.setNota(id);
            return r;
        }).toList();
        return documentos.emitir(Series.Tipo.NOTA_DEBITO, c, linhas, pedido.dataEmissao(), cliente, autor, NotasDeDebito::lancamento);
    }

    private static Conteudo conteudo(Documento<NotaDebitoRecord> d) {
        var n = d.cabecalho();
        return new Conteudo(n.getCliente(), n.getFatura(), Natureza.valueOf(n.getNatureza()), n.getContaCredito(), n.getMotivo(), n.getDataEmissao(), d.linhas());
    }

    private static Lancamento lancamento(Documento<?> d) {
        var numero = d.texto("numero");
        var partidas = new ArrayList<Partida>();
        partidas.add(new Partida(Contas.CLIENTES, Lado.DEBITO, d.valor("total"), "ND " + numero + " — débito clientes"));
        partidas.add(new Partida(d.texto("conta_credito"), Lado.CREDITO, d.valor("subtotal"), "ND " + numero + " — débito adicional"));
        partidas.addAll(Contas.iva(d, Lado.CREDITO, "ND " + numero + " — IVA adicional"));
        return Contas.lancamento(d, "Nota de débito " + numero, partidas);
    }

    /** Só por receber. */
    void cancelar(UUID id, String motivo, UUID autor) {
        var nota = trancar(id);
        if (estado(id) != Estado.EMITIDA) throw new Recusa(CodigoErro.NOTA_JA_TERMINADA);
        var agora = clock.instant();
        NotasDeCredito.exigirQueSePossaCancelar(lancamentos, nota.getDataEmissao(), agora, CodigoErro.ND_PERIODO_IVA_APURADO);
        var c = bd.newRecord(NOTA_DEBITO_CANCELAMENTO);
        c.setNota(id);
        c.setMotivo(motivo);
        c.setLancamento(lancamentos.estornar(nota.getLancamento(), agora, autor));
        c.setAutor(autor);
        c.setCanceladaEm(agora);
        c.insert();
        auditoria.registar("nota_debito", id.toString(), "CANCELAR", Map.of("estado", Estado.EMITIDA), Map.of("estado", Estado.CANCELADA, "motivo", motivo), autor);
    }

    NotaDebitoRecord trancar(UUID id) {
        documentos.trancar("nota", id);
        return bd.fetchOptional(NOTA_DEBITO, NOTA_DEBITO.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    @Transactional(readOnly = true)
    Estado estado(UUID id) {
        return bd.select(ND_CANCELADA, ND_RECEBIDA).from(NOTA_DEBITO).where(NOTA_DEBITO.ID.eq(id)).fetchSingle(r -> estado(r.value1(), r.value2()));
    }

    private static Estado estado(boolean cancelada, boolean recebida) {
        return cancelada ? Estado.CANCELADA : recebida ? Estado.LIQUIDADA : Estado.EMITIDA;
    }

    @Transactional(readOnly = true)
    Documento<NotaDebitoRecord> obter(UUID id) {
        return documentos.obter(NOTA_DEBITO, id);
    }

    @Transactional(readOnly = true)
    Pagina listar(String pesquisa, UUID cliente, int pagina) {
        var filtro = DSL.and(Documentos.pesquisa(pesquisa), cliente == null ? DSL.noCondition() : NOTA_DEBITO.CLIENTE.eq(cliente));
        return new Pagina(bd.select(NOTA_DEBITO, DSL.field(ND_CANCELADA), DSL.field(ND_RECEBIDA)).from(NOTA_DEBITO).where(filtro)
            .orderBy(NOTA_DEBITO.DATA_EMISSAO.desc(), NOTA_DEBITO.SEQUENCIA.desc(), NOTA_DEBITO.ID).limit(Faturas.POR_PAGINA).offset((long) pagina * Faturas.POR_PAGINA)
            .fetch(r -> new Resumo(r.value1(), estado(r.value2(), r.value3()))), bd.fetchCount(NOTA_DEBITO, filtro));
    }
}
