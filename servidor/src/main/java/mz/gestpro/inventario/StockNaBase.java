package mz.gestpro.inventario;

import static mz.gestprobd.Tables.MOVIMENTO_STOCK;
import static mz.gestprobd.Tables.SALDO_STOCK;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Produtos.Produto;
import mz.gestprobd.tables.records.MovimentoStockRecord;
import org.jooq.DSLContext;
import org.jooq.InsertSetMoreStep;
import org.jooq.Query;
import org.jooq.Record2;
import org.jooq.Select;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tudo o que muda um saldo passa por {@link #mover} ou, no stock inicial de um ficheiro, por {@link #importar}, que gravam também
 * o movimento: o saldo é sempre a soma deles. Quem chama {@code mover} trancou antes todos os saldos de que precisa.
 */
@Service
class StockNaBase implements Stock {
    enum Tipo {
        ENTRADA, SAIDA, TRANSFERENCIA_ENTRADA, TRANSFERENCIA_SAIDA;

        boolean entra() {
            return this == ENTRADA || this == TRANSFERENCIA_ENTRADA;
        }
    }

    /** Os {@code documento_tipo} da base. À mão só se escolhem {@code Manual}, {@code Perda} e {@code StockInicial}. */
    enum Razao { Venda, DevolucaoVenda, AjusteInventario, StockInicial, Perda, Manual, RecebimentoCompra }

    /** Com escalas fixas, dois movimentos iguais são {@code equals}: é assim que se reconhece um pedido repetido. */
    record Movimento(Tipo tipo, UUID produto, UUID armazem, BigDecimal quantidade, Razao razao, String motivo, BigDecimal custoUnitario) {
        Movimento {
            quantidade = Campos.quantidade(quantidade);
            if (custoUnitario != null) custoUnitario = custoUnitario.setScale(6);
        }

        Movimento(Tipo tipo, UUID produto, UUID armazem, BigDecimal quantidade, Razao razao, String motivo) {
            this(tipo, produto, armazem, quantidade, razao, motivo, null);
        }
    }

    private final DSLContext bd;
    private final Clock clock;
    private final Produtos produtos;
    private final ArmazensNaBase armazens;

    StockNaBase(DSLContext bd, Clock clock, Produtos produtos, ArmazensNaBase armazens) {
        this.bd = bd;
        this.clock = clock;
        this.produtos = produtos;
        this.armazens = armazens;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void trancar(UUID armazem, Set<UUID> produtos) {
        trancarSaldos(Set.of(armazem), trancarComStock(produtos));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void baixarDaVenda(UUID venda, UUID armazem, List<Linha> linhas, UUID autor) {
        armazens.exigirActivo(armazem);
        var comStock = trancarComStock(produtosDe(linhas));
        trancarSaldos(Set.of(armazem), comStock);
        for (var l : linhas)
            if (comStock.contains(l.produto()))
                mover(venda, venda, new Movimento(Tipo.SAIDA, l.produto(), armazem, l.quantidade(), Razao.Venda, null), autor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void trancarDaVenda(UUID venda, Set<UUID> produtos) {
        trancarRepostos(venda, produtos);
    }

    /** Dos pedidos, os que a venda baixou e ainda controlam stock, já trancados. */
    private Set<UUID> trancarRepostos(UUID venda, Set<UUID> pedidos) {
        var repostos = trancarComStock(porRepor(venda).keySet().stream().filter(pedidos::contains).collect(Collectors.toSet()));
        if (!repostos.isEmpty()) trancarSaldos(Set.of(armazemDaVenda(venda)), repostos);
        return repostos;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reporDaVenda(UUID venda, UUID documento, List<Linha> linhas, String motivo, UUID autor) {
        var repostos = trancarRepostos(venda, produtosDe(linhas));
        // Só depois de trancar: outra reposição da mesma venda pode ter acabado agora.
        var porRepor = porRepor(venda);
        for (var l : linhas) {
            if (!repostos.contains(l.produto())) continue;
            if (porRepor.merge(l.produto(), l.quantidade(), BigDecimal::subtract).signum() < 0)
                throw new IllegalArgumentException("A reposição passa do que a venda baixou");
            mover(documento, venda, new Movimento(Tipo.ENTRADA, l.produto(), armazemDaVenda(venda), l.quantidade(), Razao.DevolucaoVenda, motivo), autor);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void entrarDaRecepcao(UUID recepcao, UUID armazem, List<Recebida> linhas, UUID autor) {
        armazens.exigirActivo(armazem);
        var comStock = trancarComStock(linhas.stream().map(Recebida::produto).collect(Collectors.toSet()));
        trancarSaldos(Set.of(armazem), comStock);
        for (var l : linhas)
            if (comStock.contains(l.produto()))
                mover(recepcao, recepcao, new Movimento(Tipo.ENTRADA, l.produto(), armazem, l.quantidade(), Razao.RecebimentoCompra, null, l.custoUnitario()), autor);
    }

    @Override
    @Transactional
    public Map<UUID, BigDecimal> disponivel(UUID armazem, Set<UUID> produtos) {
        var saldos = new HashMap<UUID, BigDecimal>();
        comStock(this.produtos.obter(produtos)).forEach(p -> saldos.put(p, BigDecimal.ZERO));
        bd.selectFrom(SALDO_STOCK).where(SALDO_STOCK.ARMAZEM.eq(armazem), SALDO_STOCK.PRODUTO.eq(DSL.any(ids(saldos.keySet()))))
            .forEach(s -> saldos.put(s.getProduto(), s.getSaldo()));
        return saldos;
    }

    /**
     * Uma entrada, saída ou transferência pedida por um Posto. Repetida com os mesmos dados não faz nada; com outros é recusada.
     * Num armazém desactivado nada entra, mas o que lá ficou pode sair: a Licença pode já não deixar reactivá-lo.
     */
    @Transactional
    public void registar(UUID pedido, UUID autor, Movimento... movimentos) {
        // Dois pedidos com o mesmo id: o segundo espera aqui e encontra os movimentos do primeiro.
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val("movimento:" + pedido));
        var feitos = bd.selectFrom(MOVIMENTO_STOCK).where(MOVIMENTO_STOCK.PEDIDO.eq(pedido)).fetchSet(m -> new Movimento(Tipo.valueOf(m.getTipo()), m.getProduto(),
            m.getArmazem(), m.getQuantidade(), Razao.valueOf(m.getDocumentoTipo()), m.getMotivo(), m.getCustoUnitario()));
        if (!feitos.isEmpty()) {
            if (!feitos.equals(Set.of(movimentos))) throw new Recusa(CodigoErro.MOVIMENTO_JA_REGISTADO);
            return;
        }
        var dosArmazens = new HashSet<UUID>();
        var dosProdutos = new HashSet<UUID>();
        for (var m : movimentos) {
            if (m.tipo().entra()) armazens.exigirActivo(m.armazem());
            else armazens.exigir(m.armazem());
            dosArmazens.add(m.armazem());
            dosProdutos.add(m.produto());
        }
        exigirQueControlam(dosProdutos);
        trancarSaldos(dosArmazens, dosProdutos);
        exigirPrimeiroStockInicial(List.of(movimentos));
        for (var m : movimentos) mover(pedido, null, m, autor);
    }

    record Lugar(UUID produto, UUID armazem) {}

    /** Onde estes produtos já tiveram stock inicial, de um ficheiro ou à mão. */
    Set<Lugar> comStockInicial(Set<UUID> dosProdutos) {
        return bd.selectDistinct(MOVIMENTO_STOCK.PRODUTO, MOVIMENTO_STOCK.ARMAZEM).from(MOVIMENTO_STOCK)
            .where(MOVIMENTO_STOCK.PRODUTO.eq(DSL.any(ids(dosProdutos))), MOVIMENTO_STOCK.DOCUMENTO_TIPO.eq(Razao.StockInicial.name())).fetchSet(m -> new Lugar(m.value1(), m.value2()));
    }

    /** Só com os saldos já trancados: antes disso, o de outra pessoa podia estar por confirmar. */
    private void exigirPrimeiroStockInicial(List<Movimento> movimentos) {
        var iniciais = movimentos.stream().filter(m -> m.razao() == Razao.StockInicial).toList();
        if (iniciais.isEmpty()) return;
        var jaTem = comStockInicial(iniciais.stream().map(Movimento::produto).collect(Collectors.toSet()));
        if (iniciais.stream().anyMatch(m -> jaTem.contains(new Lugar(m.produto(), m.armazem())))) throw new Recusa(CodigoErro.STOCK_INICIAL_REPETIDO);
    }

    /** O stock inicial de um ficheiro: só entradas, sem repetir o produto no mesmo armazém. Os saldos trancam-se pela ordem de toda a gente. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void importar(UUID importacao, UUID autor, List<Movimento> entradas) {
        exigirQueControlam(entradas.stream().map(Movimento::produto).collect(Collectors.toSet()));
        var pares = DSL.table("unnest({0}, {1})", DSL.val(entradas.stream().map(Movimento::produto).toArray(UUID[]::new)), DSL.val(entradas.stream().map(Movimento::armazem).toArray(UUID[]::new)))
            .as("e", "produto", "armazem");
        var produto = DSL.field("e.produto", UUID.class);
        var armazem = DSL.field("e.armazem", UUID.class);
        trancarSaldos(DSL.select(produto, armazem).from(pares).orderBy(produto, armazem));
        exigirPrimeiroStockInicial(entradas);
        // Aos milhares, de uma vez: linha a linha, as vendas dos mesmos produtos esperavam meio minuto.
        for (int mudados : bd.batch(entradas.stream().map(this::noSaldo).toList()).execute()) if (mudados != 1) throw new IllegalStateException("Saldo por trancar");
        bd.batch(entradas.stream().map(m -> movimento(importacao, null, m, autor)).toList()).execute();
    }

    /** E ficam a controlar até ao fim da transacção. */
    void exigirQueControlam(Set<UUID> quais) {
        if (trancarComStock(quais).size() != quais.size()) throw new Recusa(CodigoErro.PRODUTO_SEM_STOCK);
    }

    /**
     * Cria a zero as linhas que faltam, porque sem linha não há o que trancar, e tranca as outras sem as reescrever:
     * {@code DO NOTHING} não trancava. A ordem é a do SQL, igual para toda a gente.
     */
    void trancarSaldos(Set<UUID> dosArmazens, Set<UUID> dosProdutos) {
        var p = DSL.unnest(ids(dosProdutos)).as("p", "id");
        var a = DSL.unnest(ids(dosArmazens)).as("a", "id");
        var produto = p.field("id", UUID.class);
        var armazem = a.field("id", UUID.class);
        trancarSaldos(DSL.select(produto, armazem).from(p).crossJoin(a).orderBy(produto, armazem));
    }

    private void trancarSaldos(Select<Record2<UUID, UUID>> produtosEArmazens) {
        bd.insertInto(SALDO_STOCK, SALDO_STOCK.PRODUTO, SALDO_STOCK.ARMAZEM).select(produtosEArmazens)
            .onConflict(SALDO_STOCK.PRODUTO, SALDO_STOCK.ARMAZEM).doUpdate().set(SALDO_STOCK.SALDO, SALDO_STOCK.SALDO).where(DSL.falseCondition()).execute();
    }

    /** Só com o saldo já trancado. Devolve o id do movimento. */
    UUID mover(UUID pedido, UUID documento, Movimento m, UUID autor) {
        if (noSaldo(m).execute() == 0) throw semStock(m);
        return movimento(pedido, documento, m, autor).returning(MOVIMENTO_STOCK.ID).fetchSingle().getId();
    }

    private Query noSaldo(Movimento m) {
        var doSaldo = SALDO_STOCK.PRODUTO.eq(m.produto()).and(SALDO_STOCK.ARMAZEM.eq(m.armazem()));
        return m.tipo().entra()
            ? bd.update(SALDO_STOCK).set(SALDO_STOCK.SALDO, SALDO_STOCK.SALDO.plus(m.quantidade())).where(doSaldo)
            : bd.update(SALDO_STOCK).set(SALDO_STOCK.SALDO, SALDO_STOCK.SALDO.minus(m.quantidade())).where(doSaldo, SALDO_STOCK.SALDO.ge(m.quantidade()));
    }

    private InsertSetMoreStep<MovimentoStockRecord> movimento(UUID pedido, UUID documento, Movimento m, UUID autor) {
        // Os da mesma transacção ficam pela ordem em que se fizeram, mesmo no mesmo instante.
        return bd.insertInto(MOVIMENTO_STOCK)
            .set(MOVIMENTO_STOCK.ID, DSL.field("uuidv7()", UUID.class)).set(MOVIMENTO_STOCK.PEDIDO, pedido)
            .set(MOVIMENTO_STOCK.PRODUTO, m.produto()).set(MOVIMENTO_STOCK.ARMAZEM, m.armazem())
            .set(MOVIMENTO_STOCK.TIPO, m.tipo().name()).set(MOVIMENTO_STOCK.QUANTIDADE, m.quantidade())
            .set(MOVIMENTO_STOCK.DOCUMENTO_TIPO, m.razao().name()).set(MOVIMENTO_STOCK.DOCUMENTO_ID, documento)
            .set(MOVIMENTO_STOCK.MOTIVO, m.motivo()).set(MOVIMENTO_STOCK.CUSTO_UNITARIO, m.custoUnitario())
            .set(MOVIMENTO_STOCK.CRIADO_POR, autor).set(MOVIMENTO_STOCK.CRIADO_EM, clock.instant());
    }

    BigDecimal saldo(UUID armazem, UUID produto) {
        return bd.select(SALDO_STOCK.SALDO).from(SALDO_STOCK).where(SALDO_STOCK.ARMAZEM.eq(armazem), SALDO_STOCK.PRODUTO.eq(produto)).fetchSingle(SALDO_STOCK.SALDO);
    }

    private Recusa semStock(Movimento m) {
        return new Recusa(CodigoErro.STOCK_INSUFICIENTE, Map.of("produto", m.produto().toString(), "nome", produtos.obter(Set.of(m.produto())).get(m.produto()).nome(),
            "disponivel", Campos.texto(saldo(m.armazem(), m.produto())), "pedido", Campos.texto(m.quantidade())));
    }

    /** Trancar os produtos antes dos saldos impede que um deles deixe de controlar stock a meio. */
    private Set<UUID> trancarComStock(Set<UUID> quais) {
        return comStock(produtos.trancar(quais));
    }

    static Set<UUID> comStock(Map<UUID, Produto> produtos) {
        return produtos.values().stream().filter(Produto::controlaStock).map(Produto::id).collect(Collectors.toSet());
    }

    private UUID armazemDaVenda(UUID venda) {
        return bd.selectDistinct(MOVIMENTO_STOCK.ARMAZEM).from(MOVIMENTO_STOCK)
            .where(MOVIMENTO_STOCK.DOCUMENTO_ID.eq(venda), MOVIMENTO_STOCK.DOCUMENTO_TIPO.eq(Razao.Venda.name())).fetchSingle(MOVIMENTO_STOCK.ARMAZEM);
    }

    /** Por produto que a venda baixou, o que ainda não voltou. */
    private Map<UUID, BigDecimal> porRepor(UUID venda) {
        var quantidade = DSL.sum(DSL.when(MOVIMENTO_STOCK.TIPO.eq(Tipo.SAIDA.name()), MOVIMENTO_STOCK.QUANTIDADE).otherwise(MOVIMENTO_STOCK.QUANTIDADE.neg()));
        return bd.select(MOVIMENTO_STOCK.PRODUTO, quantidade).from(MOVIMENTO_STOCK)
            .where(MOVIMENTO_STOCK.DOCUMENTO_ID.eq(venda), MOVIMENTO_STOCK.DOCUMENTO_TIPO.in(Razao.Venda.name(), Razao.DevolucaoVenda.name()))
            .groupBy(MOVIMENTO_STOCK.PRODUTO).fetchMap(MOVIMENTO_STOCK.PRODUTO, quantidade);
    }

    private static Set<UUID> produtosDe(List<Linha> linhas) {
        return linhas.stream().map(Linha::produto).collect(Collectors.toSet());
    }

    static UUID[] ids(Set<UUID> quais) {
        return quais.toArray(UUID[]::new);
    }
}
