package mz.gestpro.vendaspos;

import static mz.gestprobd.Tables.SESSAO_POS;
import static mz.gestprobd.Tables.VENDA;
import static mz.gestprobd.Tables.VENDA_DEVOLUCAO;
import static mz.gestprobd.Tables.VENDA_LINHA;
import static mz.gestprobd.Tables.VENDA_PAGAMENTO;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.caixa.Caixas;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.PagamentosDaVenda;
import mz.gestpro.faturacao.Vendas;
import mz.gestpro.faturacao.Vendas.LinhaACreditar;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.inventario.Stock;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.VendaDevolucaoRecord;
import mz.gestprobd.tables.records.VendaRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vender e devolver: stock, documento, lançamento e caixa numa só transacção, pela ordem de trancas de docs/contratos/servidor.md.
 * As contas são da Faturação; aqui só se junta tudo.
 */
@Service
@Transactional
class VendasDoPos implements PagamentosDaVenda {
    static final int POR_PAGINA = 50;

    /** @param valor sem o troco */
    record Pagamento(Meio meio, BigDecimal valor, BigDecimal troco, String referencia) {
        /** O troco é só informação: repetir o pedido com outro não é outra venda. */
        Pagamento semTroco() {
            return new Pagamento(meio, valor, BigDecimal.ZERO, referencia);
        }
    }

    /** Com as escalas da base, para um pedido repetido ser igual ao que se gravou. */
    record Pedido(UUID id, UUID sessaoPos, UUID cliente, List<Vendas.Linha> linhas, List<Pagamento> pagamentos) {
        Pedido semTrocos() {
            return new Pedido(id, sessaoPos, cliente, linhas, pagamentos.stream().map(Pagamento::semTroco).toList());
        }
    }

    /** @param linhas vazias: tudo o que resta, ou seja, anular */
    record Devolucao(UUID id, String motivo, List<LinhaACreditar> linhas, List<Vendas.Pagamento> devolvido) {}

    record DevolucaoFeita(VendaDevolucaoRecord dados, Vendas.Creditada nota) {}

    /** @param avisoDeCredito só ao vender; nulo se não houver, ou se só se consulta */
    record Venda(VendaRecord dados, UUID operador, Vendas.Faturada fatura, List<Pagamento> pagamentos, List<DevolucaoFeita> devolucoes,
            Vendas.AvisoDeCredito avisoDeCredito) {
        boolean anulada() {
            return devolucoes.stream().anyMatch(d -> d.dados().getAnulacao());
        }
    }

    record Resumo(VendaRecord dados, Vendas.Faturada fatura, boolean anulada) {}

    record Pagina(List<Resumo> itens, int total) {}

    private static final Condition ANULADA = exists(selectOne().from(VENDA_DEVOLUCAO).where(VENDA_DEVOLUCAO.VENDA.eq(VENDA.ID), VENDA_DEVOLUCAO.ANULACAO.isTrue()));

    /**
     * O valor que se mostrou a quem aprova, por devolução recusada à espera de aprovação.
     * ponytail: em memória e só as últimas mil; reiniciar entre a recusa e o PIN perde a comparação. Com mais de um servidor, o valor tem de vir no pedido.
     */
    private final Map<UUID, BigDecimal> porAprovar = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, BigDecimal> maisAntiga) {
            return size() > 1000;
        }
    });

    private final DSLContext bd;
    private final SessoesPos sessoes;
    private final Caixas caixas;
    private final Stock stock;
    private final Series series;
    private final Vendas faturacao;
    private final Auditoria auditoria;

    VendasDoPos(DSLContext bd, SessoesPos sessoes, Caixas caixas, Stock stock, Series series, Vendas faturacao, Auditoria auditoria) {
        this.bd = bd;
        this.sessoes = sessoes;
        this.caixas = caixas;
        this.stock = stock;
        this.series = series;
        this.faturacao = faturacao;
        this.auditoria = auditoria;
    }

    Venda vender(Pedido p, UtilizadorAutenticado autor) {
        trancar(p.id());
        var feita = bd.fetchOptional(VENDA, VENDA.ID.eq(p.id()));
        if (feita.isPresent()) {
            var v = completa(feita.get());
            if (!v.operador().equals(autor.id()) || !pedido(v).equals(p.semTrocos())) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return v;
        }
        var caixa = sessoes.obter(p.sessaoPos()).getSessaoCaixa();
        var terminal = caixas.situacao(caixa).terminal();
        caixas.exigirNoPosto(terminal, autor.posto());

        var preparada = faturacao.preparar(p.id(), p.cliente(), p.linhas(), p.pagamentos().stream().map(x -> new Vendas.Pagamento(x.meio(), x.valor())).toList(), autor);
        // Só depois de preparar, que tranca o documento e as taxas. As duas sessões, mesmo sem dinheiro: a venda ou está na contagem do fecho ou não se faz.
        sessoes.trancarPropria(p.sessaoPos(), autor.id());
        caixas.exigirAberta(caixa, autor.posto());
        var armazem = sessoes.exigirArmazem(terminal);
        stock.baixarDaVenda(p.id(), armazem, p.linhas().stream().map(l -> new Stock.Linha(l.produto(), l.quantidade())).toList(), autor.id());
        var numero = series.numerar(Series.Tipo.VENDA, preparada.data()).texto();
        var emitida = faturacao.emitir(preparada, numero, caixa);

        var v = bd.newRecord(VENDA);
        v.setId(p.id());
        v.setNumero(numero);
        v.setSessaoPos(p.sessaoPos());
        v.setArmazem(armazem);
        v.setCliente(p.cliente());
        v.setFatura(p.id());
        v.setVendidaEm(preparada.data());
        v.setTotal(preparada.total());
        v.insert();
        bd.batchInsert(IntStream.range(0, p.linhas().size()).mapToObj(i -> {
            var l = bd.newRecord(VENDA_LINHA);
            l.setVenda(p.id());
            l.setOrdem(i);
            l.setProduto(p.linhas().get(i).produto());
            l.setQuantidade(p.linhas().get(i).quantidade());
            l.setDescontoPercentagem(p.linhas().get(i).descontoPercentagem());
            return l;
        }).toList()).execute();
        bd.batchInsert(IntStream.range(0, p.pagamentos().size()).mapToObj(i -> {
            var x = bd.newRecord(VENDA_PAGAMENTO);
            x.setVenda(p.id());
            x.setOrdem(i);
            x.setMeio(p.pagamentos().get(i).meio().name());
            x.setValor(p.pagamentos().get(i).valor());
            x.setTroco(p.pagamentos().get(i).troco());
            x.setReferencia(p.pagamentos().get(i).referencia());
            return x;
        }).toList()).execute();
        return completa(v, emitida.avisoDeCredito());
    }

    /** Anula o que resta da venda, ou devolve parte. A tranca da venda serve para as duas: ninguém mexe nela sem passar por aqui. */
    Venda devolver(UUID venda, Devolucao p, UtilizadorAutenticado autor) {
        trancar(venda);
        var v = obter(venda);
        var feita = bd.fetchOptional(VENDA_DEVOLUCAO, VENDA_DEVOLUCAO.ID.eq(p.id()));
        if (feita.isPresent()) {
            if (!mesma(feita.get(), venda, p, autor.id())) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return completa(v);
        }
        var anulacao = p.linhas().isEmpty();
        if (bd.fetchExists(VENDA, VENDA.ID.eq(venda), ANULADA)) throw new Recusa(CodigoErro.VENDA_JA_ANULADA);

        var credito = faturacao.prepararCredito(p.id(), v.getFatura(), p.linhas(), p.motivo(), autor);
        if (somar(p.devolvido()).compareTo(credito.aDevolver()) != 0)
            throw new Recusa(CodigoErro.PAGAMENTOS_NAO_BATEM_TOTAL, Map.of("aDevolver", credito.aDevolver().toPlainString()));
        // Só agora, com o valor certo: quem aprova aprova-o uma vez e a vê-lo. E antes das trancas do caixa, para não o prender à toa.
        var aprovador = exigirPermissoes(p, credito.total(), autor);
        var dinheiro = somar(p.devolvido().stream().filter(d -> d.meio() == Meio.DINHEIRO).toList());
        UUID caixa = null;
        if (dinheiro.signum() > 0) {
            caixa = sessoes.trancarADoPosto(autor);
            caixas.exigirAbertaComSaldo(caixa, autor.posto(), dinheiro);
        }
        // Os saldos trancam-se antes da série, mas o movimento só se grava com a nota numerada, porque a cita.
        stock.trancarDaVenda(venda, credito.linhas().stream().map(Vendas.Linha::produto).collect(Collectors.toSet()));
        var nota = faturacao.creditar(credito, v.getNumero(), p.devolvido(), caixa);
        stock.reporDaVenda(venda, p.id(), credito.linhas().stream().map(l -> new Stock.Linha(l.produto(), l.quantidade())).toList(),
            (anulacao ? "Anulação" : "Devolução") + " da venda " + v.getNumero() + " (NC " + nota.numero() + ")", autor.id());

        var d = bd.newRecord(VENDA_DEVOLUCAO);
        d.setId(p.id());
        d.setVenda(venda);
        d.setAnulacao(anulacao);
        d.setNotaCredito(p.id());
        d.setSessaoCaixa(caixa);
        d.setMotivo(p.motivo());
        d.setAutor(autor.id());
        d.setAprovadaPor(aprovador);
        d.setFeitaEm(credito.data());
        d.insert();
        if (anulacao) {
            var depois = new HashMap<String, String>(Map.of("anulada", "true", "motivo", p.motivo()));
            if (aprovador != null) depois.put("aprovadaPor", aprovador.toString());
            auditoria.registar("venda", venda.toString(), "ANULAR", Map.of("anulada", "false"), depois, autor.id());
        }
        return completa(v);
    }

    Venda consultar(UUID id) {
        return completa(obter(id));
    }

    Pagina listar(String pesquisa, UUID sessaoCaixa, int pagina) {
        // O talão é a Factura-Recibo: procura-se pelo número dela, pelo da venda ou pelo nome do cliente.
        // ponytail: traz os ids todos que condizem; com centenas de milhares de vendas, a Faturação que receba também a página.
        var filtro = DSL.and(
            pesquisa == null ? DSL.noCondition() : VENDA.NUMERO.containsIgnoreCase(pesquisa).or(VENDA.FATURA.eq(DSL.any(faturacao.procurar(pesquisa).toArray(UUID[]::new)))),
            sessaoCaixa == null ? DSL.noCondition() : VENDA.SESSAO_POS.in(DSL.select(SESSAO_POS.ID).from(SESSAO_POS).where(SESSAO_POS.SESSAO_CAIXA.eq(sessaoCaixa))));
        var vendas = bd.select(VENDA, DSL.field(ANULADA)).from(VENDA).where(filtro).orderBy(VENDA.VENDIDA_EM.desc(), VENDA.NUMERO.desc())
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch();
        var faturas = faturacao.faturadas(vendas.stream().map(r -> r.value1().getFatura()).collect(Collectors.toSet()));
        return new Pagina(vendas.map(r -> new Resumo(r.value1(), faturas.get(r.value1().getFatura()), r.value2())), bd.fetchCount(VENDA, filtro));
    }

    /** Dois pedidos sobre a mesma venda: o segundo espera aqui e encontra o que o primeiro gravou. */
    private void trancar(UUID venda) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val("venda:" + venda));
    }

    private VendaRecord obter(UUID id) {
        return bd.fetchOptional(VENDA, VENDA.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    /**
     * As da operação e as dos meios. Quem não as tem fica a saber o valor da nota, para o mostrar a quem aprova; e uma
     * aprovação não serve para outro valor, se entretanto entrou outra devolução.
     *
     * @return quem aprovou; nulo se não foi preciso
     */
    private UUID exigirPermissoes(Devolucao p, BigDecimal total, UtilizadorAutenticado autor) {
        try {
            var daOperacao = autor.exigir(p.linhas().isEmpty() ? "vendas:cancelar" : "vendas:devolucoes:processar");
            var dosMeios = exigirMeios(p.devolvido(), autor);
            var aprovador = daOperacao.or(() -> dosMeios).orElse(null);
            var mostrado = porAprovar.get(p.id());
            if (aprovador != null && mostrado != null && mostrado.compareTo(total) != 0) throw new Recusa(CodigoErro.APROVACAO_NECESSARIA);
            return aprovador;
        } catch (Recusa falta) {
            porAprovar.put(p.id(), total);
            throw new Recusa(falta.codigo(), Map.of("total", total.toPlainString()));
        }
    }

    /**
     * Cada meio tem a sua permissão, como na Faturação, e basta tê-la quem devolve ou quem aprovou.
     *
     * @return quem aprovou, se foi preciso
     */
    private static Optional<UUID> exigirMeios(List<Vendas.Pagamento> devolvido, UtilizadorAutenticado autor) {
        var faltam = devolvido.stream().map(d -> d.meio().permissao()).filter(p -> !autor.permissoes().contains(p)).collect(Collectors.toSet());
        if (faltam.isEmpty()) return Optional.empty();
        return Optional.of(autor.aprovador().filter(a -> a.permissoes().containsAll(faltam)).map(UtilizadorAutenticado.Aprovador::id)
            .orElseThrow(() -> new Recusa(CodigoErro.MEIO_PAGAMENTO_SEM_PERMISSAO)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Pago> daFatura(UUID fatura) {
        return bd.select(VENDA_PAGAMENTO.MEIO, VENDA_PAGAMENTO.VALOR, VENDA_PAGAMENTO.TROCO).from(VENDA_PAGAMENTO).join(VENDA).on(VENDA.ID.eq(VENDA_PAGAMENTO.VENDA))
            .where(VENDA.FATURA.eq(fatura)).orderBy(VENDA_PAGAMENTO.ORDEM).fetch(r -> new Pago(Meio.valueOf(r.value1()), r.value2(), r.value3()));
    }

    private Venda completa(VendaRecord v) {
        return completa(v, null);
    }

    private Venda completa(VendaRecord v, Vendas.AvisoDeCredito aviso) {
        var pagamentos = bd.selectFrom(VENDA_PAGAMENTO).where(VENDA_PAGAMENTO.VENDA.eq(v.getId())).orderBy(VENDA_PAGAMENTO.ORDEM)
            .fetch(x -> new Pagamento(Meio.valueOf(x.getMeio()), x.getValor(), x.getTroco(), x.getReferencia()));
        var devolucoes = bd.selectFrom(VENDA_DEVOLUCAO).where(VENDA_DEVOLUCAO.VENDA.eq(v.getId())).orderBy(VENDA_DEVOLUCAO.FEITA_EM, VENDA_DEVOLUCAO.ANULACAO, VENDA_DEVOLUCAO.ID).fetch();
        var notas = faturacao.creditadas(devolucoes.intoSet(VENDA_DEVOLUCAO.NOTA_CREDITO));
        return new Venda(v, sessoes.obter(v.getSessaoPos()).getOperador(), faturacao.faturadas(Set.of(v.getFatura())).get(v.getFatura()), pagamentos,
            devolucoes.map(d -> new DevolucaoFeita(d, notas.get(d.getNotaCredito()))), aviso);
    }

    /** O pedido que deu esta venda, sem os trocos. */
    private Pedido pedido(Venda v) {
        var linhas = bd.selectFrom(VENDA_LINHA).where(VENDA_LINHA.VENDA.eq(v.dados().getId())).orderBy(VENDA_LINHA.ORDEM)
            .fetch(l -> new Vendas.Linha(l.getProduto(), l.getQuantidade(), l.getDescontoPercentagem()));
        return new Pedido(v.dados().getId(), v.dados().getSessaoPos(), v.dados().getCliente(), linhas, v.pagamentos()).semTrocos();
    }

    private boolean mesma(VendaDevolucaoRecord d, UUID venda, Devolucao p, UUID autor) {
        if (!d.getVenda().equals(venda) || !d.getAutor().equals(autor) || !d.getMotivo().equals(p.motivo()) || d.getAnulacao() != p.linhas().isEmpty()) return false;
        var nota = faturacao.creditadas(Set.of(d.getNotaCredito())).get(d.getNotaCredito());
        // As liquidações não guardam a ordem do pedido, por isso conta-se quantas há de cada.
        return (d.getAnulacao() || nota.linhas().equals(p.linhas())) && semOrdem(nota.devolvido()).equals(semOrdem(p.devolvido()));
    }

    private static Map<Vendas.Pagamento, Long> semOrdem(List<Vendas.Pagamento> pagamentos) {
        return pagamentos.stream().collect(Collectors.groupingBy(x -> x, Collectors.counting()));
    }

    private static BigDecimal somar(List<Vendas.Pagamento> pagamentos) {
        return pagamentos.stream().map(Vendas.Pagamento::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
