package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_CREDITO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Clientes.Adquirente;
import mz.gestpro.nucleo.Empresas;
import mz.gestpro.nucleo.Gaveta;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Sem transacção aberta, a tranca do documento soltava-se entre preparar e emitir: por isso é obrigatória. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class VendasNaBase implements Vendas {
    private static final BigDecimal CEM = new BigDecimal("100"), MAXIMO_DE_UNIDADES = BigDecimal.TEN.pow(10);

    private record Venda(UUID id, Adquirente cliente, List<LinhaDeFatura> linhas, Map<UUID, String> contas, List<Pagamento> pagamentos, Instant data, UtilizadorAutenticado autor,
            BigDecimal total) implements Preparada {}

    private record Credito(NotasDeCredito.PorEmitir nota, boolean anulacao, BigDecimal aDevolver, UtilizadorAutenticado autor) implements CreditoPreparado {
        @Override
        public BigDecimal total() {
            return nota.total();
        }

        @Override
        public Instant data() {
            return nota.data();
        }

        @Override
        public List<Linha> linhas() {
            return nota.linhas().stream().filter(l -> l.getProduto() != null).map(l -> new Linha(l.getProduto(), l.getQuantidade(), null)).toList();
        }
    }

    private final Clock clock;
    private final Documentos documentos;
    private final Empresas empresas;
    private final Clientes clientes;
    private final Produtos produtos;
    private final Meios meios;
    private final NotasDeCredito notas;
    private final Liquidacoes liquidacoes;
    private final Saldos saldos;
    private final TaxasDeIva taxas;
    private final Lancamentos lancamentos;

    VendasNaBase(Clock clock, Documentos documentos, Empresas empresas, Clientes clientes, Produtos produtos, Meios meios,
            NotasDeCredito notas, Liquidacoes liquidacoes, Saldos saldos, TaxasDeIva taxas, Lancamentos lancamentos) {
        this.clock = clock;
        this.documentos = documentos;
        this.empresas = empresas;
        this.clientes = clientes;
        this.produtos = produtos;
        this.meios = meios;
        this.notas = notas;
        this.liquidacoes = liquidacoes;
        this.saldos = saldos;
        this.taxas = taxas;
        this.lancamentos = lancamentos;
    }

    @Override
    public Preparada preparar(UUID id, UUID cliente, List<Linha> linhas, List<Pagamento> pagamentos, UtilizadorAutenticado autor) {
        exigir(!linhas.isEmpty() && linhas.size() <= 200 && !pagamentos.isEmpty());
        for (var l : linhas) exigir(l.quantidade().signum() > 0 && casas(l.quantidade()) <= 4 && l.quantidade().compareTo(MAXIMO_DE_UNIDADES) < 0
            && desconto(l).signum() >= 0 && desconto(l).compareTo(CEM) <= 0);
        for (var p : pagamentos) exigir(p.valor().signum() > 0 && casas(p.valor()) <= 2);
        documentos.trancar("fatura", id);
        if (documentos.procurar(FATURA, id).isPresent()) throw new Recusa(CodigoErro.FATURA_JA_EMITIDA);

        var aCredito = somar(pagamentos, Meio.CREDITO).signum() > 0;
        if (aCredito && cliente == null) throw new Recusa(CodigoErro.CLIENTE_OBRIGATORIO);
        var adquirente = aCredito ? clientes.paraCredito(cliente) : clientes.obter(cliente == null ? Clientes.CONSUMIDOR_FINAL : cliente);
        var isenta = empresas.emitente().regimeIva().equals("ISENTO");
        var data = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var vendidos = produtos.obter(linhas.stream().map(Linha::produto).collect(Collectors.toSet()), data);
        lancamentos.exigirPeriodoAberto(data, true);
        if (vendidos.values().stream().anyMatch(p -> !p.activo())) throw new Recusa(CodigoErro.PRODUTO_INACTIVO);
        if (vendidos.values().stream().anyMatch(p -> p.taxaIva() == null)) throw new Recusa(CodigoErro.TAXA_IVA_SEM_VIGENCIA);

        var calculadas = linhas.stream().map(l -> calcular(l, vendidos.get(l.produto()), isenta)).toList();
        var total = Documento.somar(calculadas, LinhaDeFatura::total);
        Documentos.exigirValor(total);
        exigir(total.signum() > 0);
        if (Documento.somar(pagamentos, Pagamento::valor).compareTo(total) != 0)
            throw new Recusa(CodigoErro.PAGAMENTOS_NAO_BATEM_TOTAL, Map.of("total", total.toPlainString()));
        var contas = vendidos.values().stream().collect(Collectors.toMap(Produtos.Produto::id, Produtos.Produto::contaVendas));
        return new Venda(id, adquirente, calculadas, contas, List.copyOf(pagamentos), data, autor, total);
    }

    @Override
    public Emitida emitir(Preparada preparada, String numeroDaVenda, UUID sessaoCaixa) {
        var v = (Venda) preparada;
        var dinheiro = somar(v.pagamentos(), Meio.DINHEIRO);
        if (dinheiro.signum() > 0) meios.exigirAberta(sessaoCaixa, v.autor().posto());

        var credito = somar(v.pagamentos(), Meio.CREDITO);
        var tipo = credito.signum() > 0 ? Series.Tipo.FATURA : Series.Tipo.FATURA_RECIBO;
        var f = FATURA.newRecord();
        f.setId(v.id());
        f.setTipo(tipo.name());
        f.setRecebidoNaEmissao(v.total().subtract(credito));
        f.setDataVencimento(credito.signum() > 0 ? v.data().plus(Duration.ofDays(v.cliente().diasPagamento())) : v.data());
        var d = documentos.emitir(tipo, f, Faturas.registos(v.id(), v.linhas(), v.contas()), v.data(), v.cliente(), v.autor().id(), e -> lancamento(e, v.pagamentos()));
        var numero = d.texto("numero");
        if (dinheiro.signum() > 0) meios.registar(sessaoCaixa, Gaveta.Movimento.VENDA, dinheiro, "Venda " + numeroDaVenda, d.especie().documento, v.id(), v.autor().id());
        return new Emitida(v.id(), numero, v.total(), credito.signum() > 0 ? saldos.avisoDeCredito(v.cliente().id()) : null);
    }

    @Override
    public CreditoPreparado prepararCredito(UUID nota, UUID fatura, List<LinhaACreditar> linhas, String motivo, UtilizadorAutenticado autor) {
        exigir(!motivo.isBlank());
        for (var l : linhas) exigir(l.quantidade().signum() > 0 && casas(l.quantidade()) <= 4);
        documentos.trancar("fatura", fatura);
        documentos.trancar("nota", nota);
        taxas.prender();
        var agora = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        lancamentos.exigirPeriodoAberto(agora, true);
        var anulacao = linhas.isEmpty();
        if (anulacao && notas.temPorLiquidar(fatura)) throw new Recusa(CodigoErro.VENDA_COM_NOTA_CREDITO);
        var porEmitir = notas.preparar(nota, new NotasDeCredito.Conteudo(fatura, motivo, agora, linhas));
        empresas.emitente();
        return new Credito(porEmitir, anulacao, liquidacoes.aDevolver(fatura, porEmitir.total()), autor);
    }

    @Override
    public Emitida creditar(CreditoPreparado preparado, String numeroDaVenda, List<Pagamento> devolucao, UUID sessaoCaixa) {
        var c = (Credito) preparado;
        for (var p : devolucao) exigir(p.valor().signum() > 0 && casas(p.valor()) <= 2 && p.meio() != Meio.CREDITO);
        if (Documento.somar(devolucao, Pagamento::valor).compareTo(c.aDevolver()) != 0) throw new Recusa(CodigoErro.PAGAMENTOS_NAO_BATEM_TOTAL);
        var dinheiro = somar(devolucao, Meio.DINHEIRO);
        if (dinheiro.signum() > 0) meios.exigirAbertaComSaldo(sessaoCaixa, c.autor().posto(), dinheiro);

        var nota = notas.emitir(c.nota(), c.autor().id()).cabecalho();
        var saidas = devolucao.stream().map(p -> new Liquidacoes.Saida(new Meios.Escolha(p.meio(), null, p.meio() == Meio.DINHEIRO ? sessaoCaixa : null), Contas.de(p.meio()), p.valor())).toList();
        liquidacoes.gravar(nota, saidas, "Devolução da nota de crédito " + nota.getNumero() + (c.anulacao() ? " (anulação de " + nota.getFaturaNumero() + ")" : ""),
            (c.anulacao() ? "Anulação" : "Devolução") + " da venda " + numeroDaVenda + " (NC " + nota.getNumero() + ")", nota.getDataEmissao(), c.autor().id());
        return new Emitida(nota.getId(), nota.getNumero(), nota.getTotal(), null);
    }

    @Override
    public Map<UUID, Faturada> faturadas(Set<UUID> faturas) {
        return documentos.obter(FATURA, List.copyOf(faturas)).stream().map(d -> new Faturada(d.uuid("id"), d.tipo(), d.texto("numero"), d.texto("cliente_nome"), d.valor("subtotal"),
            d.valor("iva_total"), d.valor("total"), d.linhas())).collect(Collectors.toMap(Faturada::id, f -> f));
    }

    @Override
    public Map<UUID, Creditada> creditadas(Set<UUID> notas) {
        return documentos.obter(NOTA_CREDITO, List.copyOf(notas)).stream().map(d -> new Creditada(d.uuid("id"), d.texto("numero"), d.valor("total"),
            d.registos().stream().map(l -> new LinhaACreditar(l.get("fatura_ordem", Integer.class), l.get("quantidade", BigDecimal.class))).toList(),
            liquidacoes.daNota(d.uuid("id")).stream().filter(l -> l.getMeio() != null).map(l -> new Pagamento(Meio.valueOf(l.getMeio()), l.getValor())).toList()))
            .collect(Collectors.toMap(Creditada::id, n -> n));
    }

    @Override
    public Set<UUID> procurar(String pesquisa) {
        return documentos.procurar(FATURA, pesquisa);
    }

    /** O desconto é a diferença para o preço cheio, depois de arredondar o subtotal, como no gespro. */
    private static LinhaDeFatura calcular(Linha l, Produtos.Produto p, boolean empresaIsenta) {
        var cheio = l.quantidade().multiply(p.precoVenda());
        var subtotal = cheio.multiply(CEM.subtract(desconto(l))).divide(CEM).setScale(2, RoundingMode.HALF_UP);
        var iva = subtotal.multiply(p.taxaIva()).setScale(2, RoundingMode.HALF_UP);
        var motivo = p.taxaIva().signum() > 0 ? null
            : empresaIsenta ? "Isento de IVA — sujeito passivo enquadrado no regime de isenção (Código do IVA)." : "Isento de IVA nos termos do Código do IVA.";
        return new LinhaDeFatura(p.id(), p.nome(), l.quantidade().setScale(4), p.precoVenda().setScale(2), cheio.subtract(subtotal).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP),
            p.taxaIva().setScale(6), motivo, subtotal, iva, subtotal.add(iva));
    }

    private static Lancamento lancamento(Documento<?> d, List<Pagamento> pagamentos) {
        var numero = d.texto("numero");
        var partidas = new ArrayList<Partida>();
        for (var p : pagamentos) partidas.add(new Partida(Contas.de(p.meio()), Lado.DEBITO, p.valor(), numero + " — recebimento (" + p.meio() + ")"));
        partidas.addAll(Contas.receita(d, Lado.CREDITO, numero + " — receita de vendas"));
        partidas.addAll(Contas.iva(d, Lado.CREDITO, numero + " — IVA liquidado"));
        return Contas.lancamento(d, "Venda POS " + numero, partidas);
    }

    static BigDecimal somar(List<Pagamento> pagamentos, Meio meio) {
        return Documento.somar(pagamentos.stream().filter(p -> p.meio() == meio).toList(), Pagamento::valor);
    }

    private static BigDecimal desconto(Linha l) {
        return l.descontoPercentagem() == null ? BigDecimal.ZERO : l.descontoPercentagem();
    }

    static int casas(BigDecimal valor) {
        return Math.max(0, valor.stripTrailingZeros().scale());
    }

    static void exigir(boolean condicao) {
        if (!condicao) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }
}
