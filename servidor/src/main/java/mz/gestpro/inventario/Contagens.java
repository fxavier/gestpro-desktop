package mz.gestpro.inventario;

import java.util.Map;
import mz.gestpro.contratos.Auditoria;
import static mz.gestprobd.Tables.CONTAGEM_STOCK;
import static mz.gestprobd.Tables.CONTAGEM_STOCK_ITEM;
import static mz.gestprobd.Tables.SALDO_STOCK;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.inventario.StockNaBase.Movimento;
import mz.gestpro.inventario.StockNaBase.Razao;
import mz.gestpro.inventario.StockNaBase.Tipo;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Produtos.Produto;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.tables.records.ContagemStockItemRecord;
import mz.gestprobd.tables.records.ContagemStockRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * EM_CONTAGEM → RECONCILIADA → CONCLUIDA, ou EM_CONTAGEM → CANCELADA. Quem muda uma contagem ou um item tranca primeiro
 * a contagem e só depois os saldos.
 */
@Service
@Transactional
class Contagens {
    private static final String APROVAR = "inventario:contagens:aprovar-discrepancia";
    /** O limite de 5% sem dividir: |diferença| × 20 > saldo. Sobre saldo zero, qualquer diferença passa dele. */
    private static final BigDecimal VINTE = BigDecimal.valueOf(20);

    enum Estado { EM_CONTAGEM, RECONCILIADA, CONCLUIDA, CANCELADA }

    enum EstadoDoItem { PENDENTE, CONTADO, JUSTIFICADO, AJUSTADO }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Resumo(UUID id, String numero, UUID armazem, UUID categoria, boolean cega, String estado, UUID abertaPor, Instant abertaEm, Instant terminadaEm) {}

    record Pagina(List<Resumo> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Contagem(@JsonUnwrapped Resumo resumo, String observacoes, String motivoCancelamento, UUID reconciliadaPor, Instant reconciliadaEm, List<Item> itens) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Item(UUID produto, String sku, String nome, String estado, String saldoSistema, String contada, String diferenca, String justificacao) {}

    private final DSLContext bd;
    private final Clock clock;
    private final StockNaBase stock;
    private final ArmazensNaBase armazens;
    private final Produtos produtos;
    private final Series series;
    private final Auditoria auditoria;

    Contagens(DSLContext bd, Clock clock, StockNaBase stock, ArmazensNaBase armazens, Produtos produtos, Series series, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.stock = stock;
        this.armazens = armazens;
        this.produtos = produtos;
        this.series = series;
        this.auditoria = auditoria;
    }

    Pagina listar(long saltar) {
        return new Pagina(bd.selectFrom(CONTAGEM_STOCK).orderBy(CONTAGEM_STOCK.ABERTA_EM.desc(), CONTAGEM_STOCK.NUMERO.desc())
            .limit(Campos.POR_PAGINA).offset(saltar).fetch(Contagens::resumo), bd.fetchCount(CONTAGEM_STOCK));
    }

    Contagem consultar(UUID id) {
        return contagem(bd.selectFrom(CONTAGEM_STOCK).where(CONTAGEM_STOCK.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    /** O saldo de cada item é só uma indicação: fixa-se outra vez ao contar. Por isso aqui não se trancam saldos. */
    Contagem abrir(UUID armazem, UUID categoria, boolean cega, String observacoes, UUID autor) {
        armazens.exigir(armazem);
        var ambito = Set.copyOf(produtos.queControlamStock(null, categoria));
        var comSaldo = bd.select(SALDO_STOCK.PRODUTO).from(SALDO_STOCK).where(SALDO_STOCK.ARMAZEM.eq(armazem), SALDO_STOCK.PRODUTO.eq(DSL.any(StockNaBase.ids(ambito))))
            .fetchSet(SALDO_STOCK.PRODUTO);
        // Trancados, nenhum deixa de controlar stock antes de a contagem se ver.
        var porContar = StockNaBase.comStock(produtos.trancar(comSaldo));
        var agora = clock.instant();
        var c = bd.newRecord(CONTAGEM_STOCK);
        c.setId(UUID.randomUUID());
        c.setNumero(series.numerar(Series.Tipo.CONTAGEM_STOCK, agora).texto());
        c.setArmazem(armazem);
        c.setCategoria(categoria);
        c.setCega(cega);
        c.setEstado(Estado.EM_CONTAGEM.name());
        c.setObservacoes(observacoes);
        c.setAbertaPor(autor);
        c.setAbertaEm(agora);
        // É o índice único que decide. A recusa desfaz a transacção e devolve o número.
        if (bd.insertInto(CONTAGEM_STOCK).set(c).onConflictDoNothing().execute() == 0) throw new Recusa(CodigoErro.CONTAGEM_EM_ABERTO);
        bd.insertInto(CONTAGEM_STOCK_ITEM, CONTAGEM_STOCK_ITEM.CONTAGEM, CONTAGEM_STOCK_ITEM.PRODUTO, CONTAGEM_STOCK_ITEM.SALDO_SISTEMA, CONTAGEM_STOCK_ITEM.ESTADO)
            .select(DSL.select(DSL.val(c.getId()), SALDO_STOCK.PRODUTO, SALDO_STOCK.SALDO, DSL.val(EstadoDoItem.PENDENTE.name())).from(SALDO_STOCK)
                .where(SALDO_STOCK.ARMAZEM.eq(armazem), SALDO_STOCK.PRODUTO.eq(DSL.any(StockNaBase.ids(porContar))))).execute();
        return contagem(c);
    }

    /**
     * O saldo do sistema é o deste momento: o que se vendeu antes já não conta, e o que se vender depois não estraga a diferença.
     * Um pedido repetido devolve o item como está, mesmo com a contagem já fechada.
     */
    Item contar(UUID id, UUID pedido, UUID produto, BigDecimal quantidade, UUID autor) {
        var c = trancar(id);
        var feito = bd.selectFrom(CONTAGEM_STOCK_ITEM).where(CONTAGEM_STOCK_ITEM.CONTAGEM.eq(id), CONTAGEM_STOCK_ITEM.ULTIMO_PEDIDO.eq(pedido)).fetchOne();
        if (feito != null) {
            if (!feito.getProduto().equals(produto) || feito.getContada().compareTo(quantidade) != 0) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return item(c, feito);
        }
        exigirAberta(c);
        stock.exigirQueControlam(Set.of(produto));
        stock.trancarSaldos(Set.of(c.getArmazem()), Set.of(produto));
        var i = bd.newRecord(CONTAGEM_STOCK_ITEM);
        i.setContagem(id);
        i.setProduto(produto);
        i.setSaldoSistema(stock.saldo(c.getArmazem(), produto));
        i.setContada(Campos.quantidade(quantidade));
        i.setEstado(EstadoDoItem.CONTADO.name());
        i.setJustificacao(null);
        i.setUltimoPedido(pedido);
        bd.insertInto(CONTAGEM_STOCK_ITEM).set(i).onConflict(CONTAGEM_STOCK_ITEM.CONTAGEM, CONTAGEM_STOCK_ITEM.PRODUTO).doUpdate().set(i).execute();
        // O item não diz quem o contou.
        auditoria.registar("contagem_stock_item", id.toString(), "CONTAR", Map.of(), Map.of("produto", produto.toString(), "contada", Campos.texto(i.getContada())), autor);
        return item(c, i);
    }

    Item justificar(UUID id, UUID produto, String justificacao, UUID autor) {
        var c = trancarAberta(id);
        var i = bd.selectFrom(CONTAGEM_STOCK_ITEM).where(CONTAGEM_STOCK_ITEM.CONTAGEM.eq(id), CONTAGEM_STOCK_ITEM.PRODUTO.eq(produto)).fetchOptional()
            .orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (i.getContada() == null) throw new Recusa(CodigoErro.ITEM_POR_CONTAR);
        i.setEstado(EstadoDoItem.JUSTIFICADO.name());
        i.setJustificacao(justificacao);
        i.update();
        auditoria.registar("contagem_stock_item", id.toString(), "JUSTIFICAR", Map.of(), Map.of("produto", produto.toString(), "justificacao", justificacao), autor);
        return item(c, i);
    }

    /** Aplica cada diferença ao saldo actual. A justificada aceita-se sem mexer no stock, mas também precisa de aprovação acima do limite. */
    Contagem reconciliar(UUID id, UtilizadorAutenticado autor) {
        var c = trancarAberta(id);
        var itens = bd.selectFrom(CONTAGEM_STOCK_ITEM).where(CONTAGEM_STOCK_ITEM.CONTAGEM.eq(id)).orderBy(CONTAGEM_STOCK_ITEM.PRODUTO).fetch();
        if (itens.stream().anyMatch(i -> i.getContada() == null)) throw new Recusa(CodigoErro.ITENS_PENDENTES);
        if (!autor.permissoes().contains(APROVAR) && itens.stream().anyMatch(i -> diferenca(i).abs().multiply(VINTE).compareTo(i.getSaldoSistema()) > 0))
            throw new Recusa(CodigoErro.DISCREPANCIA_SEM_APROVACAO);

        var porAjustar = itens.stream().filter(i -> i.getEstado().equals(EstadoDoItem.CONTADO.name()) && diferenca(i).signum() != 0).toList();
        stock.trancarSaldos(Set.of(c.getArmazem()), porAjustar.stream().map(ContagemStockItemRecord::getProduto).collect(Collectors.toSet()));
        for (var i : porAjustar) {
            var diferenca = diferenca(i);
            i.setMovimento(stock.mover(id, id, new Movimento(diferenca.signum() > 0 ? Tipo.ENTRADA : Tipo.SAIDA, i.getProduto(), c.getArmazem(), diferenca.abs(),
                Razao.AjusteInventario, "Ajuste de contagem " + c.getNumero()), autor.id()));
            i.setEstado(EstadoDoItem.AJUSTADO.name());
            i.update();
        }
        c.setEstado(Estado.RECONCILIADA.name());
        c.setReconciliadaPor(autor.id());
        c.setReconciliadaEm(clock.instant());
        c.update();
        return contagem(c);
    }

    Contagem concluir(UUID id, UUID autor) {
        var c = trancar(id);
        switch (Estado.valueOf(c.getEstado())) {
            case EM_CONTAGEM -> throw new Recusa(CodigoErro.CONTAGEM_POR_RECONCILIAR);
            case CONCLUIDA, CANCELADA -> throw new Recusa(CodigoErro.CONTAGEM_NAO_ABERTA);
            case RECONCILIADA -> {}
        }
        return terminar(c, Estado.CONCLUIDA, "CONCLUIR", autor);
    }

    Contagem cancelar(UUID id, String motivo, UUID autor) {
        var c = trancarAberta(id);
        c.setMotivoCancelamento(motivo);
        return terminar(c, Estado.CANCELADA, "CANCELAR", autor);
    }

    private Contagem terminar(ContagemStockRecord c, Estado estado, String operacao, UUID autor) {
        var depois = new LinkedHashMap<String, String>();
        depois.put("estado", estado.name());
        if (c.getMotivoCancelamento() != null) depois.put("motivo", c.getMotivoCancelamento());
        // A contagem não guarda quem a terminou.
        auditoria.registar("contagem_stock", c.getId().toString(), operacao, Map.of("estado", c.getEstado()), depois, autor);
        c.setEstado(estado.name());
        c.setTerminadaEm(clock.instant());
        c.update();
        return contagem(c);
    }

    private ContagemStockRecord trancarAberta(UUID id) {
        var c = trancar(id);
        exigirAberta(c);
        return c;
    }

    private static void exigirAberta(ContagemStockRecord c) {
        if (!aberta(c)) throw new Recusa(CodigoErro.CONTAGEM_NAO_ABERTA);
    }

    private ContagemStockRecord trancar(UUID id) {
        return bd.selectFrom(CONTAGEM_STOCK).where(CONTAGEM_STOCK.ID.eq(id)).forUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static boolean aberta(ContagemStockRecord c) {
        return c.getEstado().equals(Estado.EM_CONTAGEM.name());
    }

    private static BigDecimal diferenca(ContagemStockItemRecord i) {
        return i.getContada().subtract(i.getSaldoSistema());
    }

    private Contagem contagem(ContagemStockRecord c) {
        var registos = bd.selectFrom(CONTAGEM_STOCK_ITEM).where(CONTAGEM_STOCK_ITEM.CONTAGEM.eq(c.getId())).fetch();
        var fichas = produtos.obter(registos.intoSet(CONTAGEM_STOCK_ITEM.PRODUTO));
        var itens = registos.stream().map(i -> item(c, i, fichas.get(i.getProduto()))).sorted(Comparator.comparing(Item::nome).thenComparing(Item::sku)).toList();
        return new Contagem(resumo(c), c.getObservacoes(), c.getMotivoCancelamento(), c.getReconciliadaPor(), c.getReconciliadaEm(), itens);
    }

    private Item item(ContagemStockRecord c, ContagemStockItemRecord i) {
        return item(c, i, produtos.obter(Set.of(i.getProduto())).get(i.getProduto()));
    }

    /** Numa contagem cega ainda aberta, quem conta não vê o que o sistema espera: nem na lista, nem na resposta a contar. */
    private static Item item(ContagemStockRecord c, ContagemStockItemRecord i, Produto p) {
        var escondido = c.getCega() && aberta(c);
        return new Item(p.id(), p.sku(), p.nome(), i.getEstado(), escondido ? null : Campos.texto(i.getSaldoSistema()),
            i.getContada() == null ? null : Campos.texto(i.getContada()), escondido || i.getContada() == null ? null : Campos.texto(diferenca(i)), i.getJustificacao());
    }

    private static Resumo resumo(ContagemStockRecord c) {
        return new Resumo(c.getId(), c.getNumero(), c.getArmazem(), c.getCategoria(), c.getCega(), c.getEstado(), c.getAbertaPor(), c.getAbertaEm(), c.getTerminadaEm());
    }
}
