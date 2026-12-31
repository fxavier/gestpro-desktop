package mz.gestpro.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import mz.gestpro.CenarioDaApi;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Um armazém vazio por teste. Depois de cada um, os saldos têm de ser a soma dos movimentos. */
abstract class CenarioDeInventario extends CenarioDaApi {
    static final UUID AUTOR = UUID.fromString("0193f2c4-7a10-7c3e-9b1d-5f0a2e8c4d33");

    @Autowired DSLContext bd;
    @Autowired Stock stock;
    private TransactionTemplate transaccao;
    String armazem;

    @Autowired
    void transaccoes(PlatformTransactionManager gestor) {
        transaccao = new TransactionTemplate(gestor);
    }

    @BeforeEach
    void umArmazem() {
        if (comLicenca()) armazem = criarArmazem();
    }

    @AfterEach
    void oSaldoEASomaDosMovimentos() {
        assertThat(bd.fetch("""
            SELECT * FROM saldo_stock s FULL JOIN (
                SELECT produto, armazem, sum(CASE WHEN tipo LIKE '%ENTRADA' THEN quantidade ELSE -quantidade END) AS soma FROM movimento_stock GROUP BY produto, armazem
            ) m USING (produto, armazem) WHERE coalesce(s.saldo, -1) <> coalesce(m.soma, 0)""")).isEmpty();
        assertThat(bd.fetch("""
            SELECT id FROM produto WHERE NOT controla_stock AND (id IN (SELECT produto FROM saldo_stock WHERE saldo <> 0)
                OR id IN (SELECT i.produto FROM contagem_stock_item i JOIN contagem_stock c ON c.id = i.contagem WHERE c.estado = 'EM_CONTAGEM'))""")).isEmpty();
    }

    String criarArmazem() {
        return criado("/armazens", Map.of("codigo", "A" + unico(), "nome", "Loja")).texto("id");
    }

    String criarProduto(Object... mudancas) {
        return criado("/produtos", com(Map.of("sku", "P" + unico(), "nome", "Arroz 5 kg", "unidadeMedida", "un", "precoVenda", "450", "categoriaIva", "NORMAL"), mudancas)).texto("id");
    }

    /** Um produto com esta quantidade no armazém do teste. */
    String comStock(String quantidade) {
        var produto = criarProduto();
        criado("/stock/entradas", entrada(produto, quantidade));
        return produto;
    }

    R criado(String caminho, Object corpo) {
        var r = pedir("POST", caminho, admin, corpo);
        assertThat(r.estado()).as("%s %s", caminho, r.corpo()).isEqualTo(201);
        return r;
    }

    Map<String, Object> entrada(String produto, String quantidade, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "produto", produto, "armazem", armazem, "quantidade", quantidade, "razao", "Manual"), mudancas);
    }

    Map<String, Object> saida(String produto, String quantidade, Object... mudancas) {
        return entrada(produto, quantidade, com(Map.of("motivo", "Partiu-se", "razao", "Perda"), mudancas));
    }

    private Map<String, Object> entrada(String produto, String quantidade, Map<String, Object> mudancas) {
        var tudo = entrada(produto, quantidade);
        tudo.putAll(mudancas);
        return tudo;
    }

    Map<String, Object> transferencia(String produto, String destino, String quantidade, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "produto", produto, "origem", armazem, "destino", destino, "quantidade", quantidade, "motivo", "Falta na loja"), mudancas);
    }

    String saldo(String produto) {
        return saldo(produto, armazem);
    }

    String saldo(String produto, String armazem) {
        return stock.disponivel(id(armazem), Set.of(id(produto))).get(id(produto)).setScale(4).toPlainString();
    }

    /** Do mais recente para o mais antigo: tipo, quantidade e documento. */
    List<String> movimentos(String produto) {
        var lista = new ArrayList<String>();
        pedir("GET", "/stock/movimentos?produto=" + produto, admin, null).corpo().get("itens")
            .forEach(m -> lista.add(m.get("tipo").asString() + " " + m.get("quantidade").asString() + " " + m.get("documentoTipo").asString()));
        return lista;
    }

    void emTransaccao(Runnable accao) {
        transaccao.executeWithoutResult(t -> accao.run());
    }

    /** Faz {@code primeiro} e só o confirma quando {@code segundo}, noutra ligação, estiver à espera dele ou já tiver acabado sem esperar. */
    <T> T aMeioDe(Runnable primeiro, Callable<T> segundo) throws Exception {
        return aMeioDe(primeiro, segundo, () -> {});
    }

    /** {@code entretanto} corre com o segundo parado e o primeiro por confirmar. */
    <T> T aMeioDe(Runnable primeiro, Callable<T> segundo, Runnable entretanto) throws Exception {
        try (var fio = Executors.newSingleThreadExecutor()) {
            return transaccao.execute(t -> {
                primeiro.run();
                var resultado = fio.submit(segundo);
                await().pollInSameThread().until(() -> resultado.isDone()
                    || bd.fetchValue("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid))").equals(1L));
                entretanto.run();
                return resultado;
            }).get();
        }
    }

    /** Como o POS faz: uma transacção, e a venda só existe se nada for recusado. */
    UUID vender(Object... produtoEQuantidade) {
        var venda = UUID.randomUUID();
        emTransaccao(() -> stock.baixarDaVenda(venda, id(armazem), linhas(produtoEQuantidade), AUTOR));
        return venda;
    }

    static List<Stock.Linha> linhas(Object... produtoEQuantidade) {
        var linhas = new ArrayList<Stock.Linha>();
        for (int i = 0; i < produtoEQuantidade.length; i += 2) linhas.add(new Stock.Linha(id((String) produtoEQuantidade[i]), new BigDecimal((String) produtoEQuantidade[i + 1])));
        return linhas;
    }

    static UUID id(String texto) {
        return UUID.fromString(texto);
    }
}
