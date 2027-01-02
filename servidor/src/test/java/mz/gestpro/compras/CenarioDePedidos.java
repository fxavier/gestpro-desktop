package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import mz.gestprobd.DefaultSchema;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Um pedido a um fornecedor, do rascunho à mercadoria. */
abstract class CenarioDePedidos extends CenarioDeCotacoes {
    /** O que muda por se entrar, e não por se comprar. */
    private static final Set<String> DE_ACESSO = Set.of("sessao", "posto", "relogio", "registo_acesso", "pin", "falha_entrada");

    @Autowired PlatformTransactionManager gestor;

    /** Sem produto, a 16%. */
    static Map<String, Object> livre(String quantidade, String preco, Object... mudancas) {
        return com(Map.of("descricao", "Transporte", "unidadeMedida", "un", "quantidade", quantidade, "precoUnitario", preco, "taxaIva", "0.16"), mudancas);
    }

    static Map<String, Object> doProduto(String produto, String quantidade, String preco, Object... mudancas) {
        var l = livre(quantidade, preco, mudancas);
        l.put("produto", produto);
        l.remove("taxaIva");
        return l;
    }

    Map<String, Object> pedido(List<?> linhas, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID().toString(), "fornecedor", mudancas.length > 0 && Arrays.asList(mudancas).contains("fornecedor") ? "" : criarFornecedor(), "data", INICIO.toString(), "condicoesPagamento", "30 dias",
            "prazoEntregaDias", 10, "entregaPrevista", "2027-01-25", "enderecoEntrega", "Av. 24 de Julho, 100", "linhas", linhas), mudancas);
    }

    static String doPedido(Map<String, Object> pedido) {
        return "/compras/pedidos/" + id(pedido);
    }

    JsonNode encomendado(Map<String, Object> pedido) {
        return criado("/compras/pedidos", pedido).corpo();
    }

    R encomendar(Map<String, Object> pedido) {
        return pedir("POST", "/compras/pedidos", admin, pedido);
    }

    JsonNode lido(Map<String, Object> pedido) {
        return feito(200, pedir("GET", doPedido(pedido), admin, null)).corpo();
    }

    R passar(Map<String, Object> pedido, String operacao, Object corpo) {
        return pedir("POST", doPedido(pedido) + "/" + operacao, admin, corpo);
    }

    /** A mudança passou, e a resposta é o documento inteiro. */
    JsonNode passou(Map<String, Object> pedido, String operacao, Object corpo) {
        var r = feito(200, passar(pedido, operacao, corpo)).corpo();
        assertThat(r).isEqualTo(lido(pedido));
        return r;
    }

    static String estado(JsonNode documento) {
        return documento.get("estado").asString();
    }

    void pedidoNoutroEstado(R r, Map<String, Object> pedido, String estado) {
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(CodigoErro.DOCUMENTO_NOUTRO_ESTADO);
        assertThat(campos(r.corpo().get("detalhes"), "documento", "numero", "estado")).containsExactly(PEDIDO, lido(pedido).get("numero").asString(), estado);
    }

    static List<String> campos(JsonNode n, String... campos) {
        return Arrays.stream(campos).map(c -> n.has(c) ? n.get(c).asString() : null).toList();
    }

    static List<List<String>> lista(JsonNode documento, String lista, String... campos) {
        return documento.get(lista).valueStream().map(n -> campos(n, campos)).toList();
    }

    /** Toma {@code tranca}, faz {@code pedido} noutra ligação até ele parar à espera dela, corre {@code ver} e só então o deixa seguir. */
    <T> T enquantoEspera(Runnable tranca, Callable<T> pedido, Runnable ver) throws Exception {
        try (var fio = Executors.newSingleThreadExecutor()) {
            return new TransactionTemplate(gestor).execute(t -> {
                tranca.run();
                var resposta = fio.submit(pedido);
                await().pollInSameThread().until(() -> bd.fetchValue("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid))").equals(1L));
                ver.run();
                assertThat(resposta.isDone()).isFalse();
                return resposta;
            }).get();
        }
    }

    /** Uma coluna, em texto. */
    List<String> colunas(String sql, Object... valores) {
        return bd.fetch(sql, valores).getValues(0, String.class);
    }

    /** Tudo o que está na base, tabela a tabela, menos o acesso. */
    Map<String, String> retrato() {
        var r = new TreeMap<String, String>();
        for (var t : DefaultSchema.DEFAULT_SCHEMA.getTables())
            if (!DE_ACESSO.contains(t.getName())) r.put(t.getName(), colunas("SELECT count(*) || ' ' || coalesce(md5(string_agg(t::text, '|' ORDER BY t::text)), '') FROM " + t.getName() + " t").getFirst());
        return r;
    }

    /** Recusa com este código e não deixa rasto: nem documento, nem stock, nem dívida, nem número gasto. */
    R recusa(CodigoErro codigo, Supplier<R> pedido) {
        var antes = retrato();
        var r = pedido.get();
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(codigo);
        assertThat(retrato()).as("%s não deixa rasto", codigo).isEqualTo(antes);
        return r;
    }
}
