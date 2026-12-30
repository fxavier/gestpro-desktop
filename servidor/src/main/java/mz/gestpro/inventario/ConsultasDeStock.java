package mz.gestpro.inventario;

import static mz.gestprobd.Tables.MOVIMENTO_STOCK;
import static mz.gestprobd.Tables.SALDO_STOCK;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.nucleo.Produtos;
import mz.gestprobd.tables.records.SaldoStockRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** As listas. Os nomes e a pesquisa vêm do Núcleo, que é o dono dos produtos. */
@Service
@Transactional
class ConsultasDeStock {
    private static final int MAXIMO_DE_ALERTAS = 500;

    record Saldo(UUID produto, String sku, String nome, String unidadeMedida, UUID armazem, String saldo) {}

    record PaginaSaldos(List<Saldo> itens, int total) {}

    record Alerta(UUID produto, String sku, String nome, String saldo, String minimo) {}

    record Alertas(List<Alerta> itens) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Movimento(UUID id, UUID pedido, UUID produto, String sku, String nome, UUID armazem, String tipo, String quantidade, String documentoTipo,
        UUID documento, String motivo, UUID criadoPor, Instant criadoEm) {}

    record PaginaMovimentos(List<Movimento> itens, int total) {}

    private final DSLContext bd;
    private final Produtos produtos;

    ConsultasDeStock(DSLContext bd, Produtos produtos) {
        this.bd = bd;
        this.produtos = produtos;
    }

    Saldo saldo(UUID produto, UUID armazem) {
        return comNomes(bd.selectFrom(SALDO_STOCK).where(SALDO_STOCK.PRODUTO.eq(produto), SALDO_STOCK.ARMAZEM.eq(armazem)).fetch()).getFirst();
    }

    /** Pela ordem dos nomes que o Núcleo deu. */
    PaginaSaldos saldos(String pesquisa, UUID armazem, long saltar) {
        var p = DSL.unnest(produtos.queControlamStock(pesquisa, null).toArray(UUID[]::new)).withOrdinality().as("p", "id", "ordem");
        var origem = SALDO_STOCK.join(p).on(p.field("id", UUID.class).eq(SALDO_STOCK.PRODUTO));
        var filtro = armazem == null ? DSL.noCondition() : SALDO_STOCK.ARMAZEM.eq(armazem);
        var linhas = bd.select(SALDO_STOCK.fields()).from(origem).where(filtro).orderBy(p.field("ordem"), SALDO_STOCK.ARMAZEM)
            .limit(Campos.POR_PAGINA).offset(saltar).fetchInto(SALDO_STOCK);
        return new PaginaSaldos(comNomes(linhas), bd.fetchCount(DSL.selectOne().from(origem).where(filtro)));
    }

    Alertas alertas() {
        var minimos = produtos.stockMinimos();
        var total = DSL.sum(SALDO_STOCK.SALDO);
        var saldos = bd.select(SALDO_STOCK.PRODUTO, total).from(SALDO_STOCK).where(SALDO_STOCK.PRODUTO.eq(DSL.any(StockNaBase.ids(minimos.keySet()))))
            .groupBy(SALDO_STOCK.PRODUTO).fetchMap(SALDO_STOCK.PRODUTO, total);
        var emFalta = minimos.keySet().stream().filter(p -> saldos.getOrDefault(p, BigDecimal.ZERO).compareTo(minimos.get(p)) < 0).limit(MAXIMO_DE_ALERTAS).toList();
        var fichas = produtos.obter(Set.copyOf(emFalta));
        return new Alertas(emFalta.stream().map(p -> new Alerta(p, fichas.get(p).sku(), fichas.get(p).nome(),
            Campos.texto(saldos.getOrDefault(p, BigDecimal.ZERO)), Campos.texto(minimos.get(p)))).toList());
    }

    PaginaMovimentos movimentos(UUID produto, UUID armazem, long saltar) {
        var filtro = DSL.and(produto == null ? DSL.noCondition() : MOVIMENTO_STOCK.PRODUTO.eq(produto),
            armazem == null ? DSL.noCondition() : MOVIMENTO_STOCK.ARMAZEM.eq(armazem));
        var linhas = bd.selectFrom(MOVIMENTO_STOCK).where(filtro).orderBy(MOVIMENTO_STOCK.CRIADO_EM.desc(), MOVIMENTO_STOCK.ID.desc())
            .limit(Campos.POR_PAGINA).offset(saltar).fetch();
        var fichas = produtos.obter(linhas.intoSet(MOVIMENTO_STOCK.PRODUTO));
        var itens = linhas.map(m -> new Movimento(m.getId(), m.getPedido(), m.getProduto(), fichas.get(m.getProduto()).sku(), fichas.get(m.getProduto()).nome(),
            m.getArmazem(), m.getTipo(), Campos.texto(m.getQuantidade()), m.getDocumentoTipo(), m.getDocumentoId(), m.getMotivo(), m.getCriadoPor(), m.getCriadoEm()));
        return new PaginaMovimentos(itens, bd.fetchCount(MOVIMENTO_STOCK, filtro));
    }

    private List<Saldo> comNomes(List<SaldoStockRecord> linhas) {
        var fichas = produtos.obter(linhas.stream().map(SaldoStockRecord::getProduto).collect(Collectors.toSet()));
        return linhas.stream().map(s -> {
            var p = fichas.get(s.getProduto());
            return new Saldo(p.id(), p.sku(), p.nome(), p.unidadeMedida(), s.getArmazem(), Campos.texto(s.getSaldo()));
        }).toList();
    }
}
