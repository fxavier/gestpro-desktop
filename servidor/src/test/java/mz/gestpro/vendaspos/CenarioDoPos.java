package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.CodigoErro;
import mz.gestprobd.DefaultSchema;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Uma loja com armazém. Cada operador trabalha no seu Posto, com o seu Terminal. No fim de cada teste, as contas têm de bater. */
@Import(Gravacoes.class)
@TestPropertySource(properties = "teste.contexto=pos")
abstract class CenarioDoPos extends CenarioDaApi {
    static final String PIN = "739158", MOTIVO = "Artigo com defeito";
    /** O que muda por se entrar, e não por se vender. */
    private static final Set<String> DE_ACESSO = Set.of("sessao", "posto", "relogio", "registo_acesso", "pin", "falha_entrada");

    /** Um operador com o caixa e a sessão POS abertos. */
    record Balcao(String quem, String terminal, String caixa, String sessao) {}

    @Autowired DSLContext bd;
    @Autowired Gravacoes gravacoes;
    String armazem;

    @BeforeEach
    void umaLoja() {
        gravacoes.parar();
        if (comLicenca()) loja();
    }

    void loja() {
        feito(200, pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")));
        armazem = criarArmazem();
    }

    /** Vale para tudo o que o teste fez, e para o que os outros testes da mesma base fizeram antes. */
    @AfterEach
    void asContasBatem() {
        gravacoes.parar();
        assertThat(bd.fetch("""
            SELECT * FROM saldo_stock s FULL JOIN (
                SELECT produto, armazem, sum(CASE WHEN tipo LIKE '%ENTRADA' THEN quantidade ELSE -quantidade END) AS soma FROM movimento_stock GROUP BY produto, armazem
            ) m USING (produto, armazem) WHERE coalesce(s.saldo, -1) <> coalesce(m.soma, 0)""")).as("stock = soma dos movimentos").isEmpty();
        assertThat(bd.fetch("SELECT serie_documento.id FROM serie_documento WHERE tipo = 'VENDA' AND proximo_numero - 1 <> (SELECT count(*) FROM venda WHERE numero LIKE prefixo || '/' || ano || '/%')"))
            .as("vendas sem buracos").isEmpty();
        // Tudo o que aqui mexe na 111 passa por um caixa. A abertura, as sangrias e os reforços não se lançam (ADR-0041 do gespro).
        assertThat(valor(BigDecimal.class, "SELECT coalesce(sum(CASE lado WHEN 'DEBITO' THEN valor ELSE -valor END), 0) FROM partida WHERE conta = '111'")).as("conta 111")
            .isEqualByComparingTo(valor(BigDecimal.class, "SELECT coalesce(sum(CASE tipo WHEN 'VENDA' THEN valor WHEN 'RECEBIMENTO' THEN valor WHEN 'DEVOLUCAO' THEN -valor ELSE 0 END), 0) FROM movimento_caixa"));
        assertThat(bd.fetch("""
            SELECT c.numero FROM sessao_caixa c JOIN movimento_caixa m ON m.sessao = c.id WHERE c.estado = 'FECHADA' GROUP BY c.id
            HAVING c.total_entradas <> coalesce(sum(m.valor) FILTER (WHERE m.tipo IN ('VENDA', 'RECEBIMENTO', 'REFORCO')), 0)
                OR c.total_saidas <> coalesce(sum(m.valor) FILTER (WHERE m.tipo IN ('DEVOLUCAO', 'PAGAMENTO', 'SANGRIA')), 0)""")).as("caixa = soma dos movimentos").isEmpty();
        assertThat(bd.fetch("""
            SELECT l.id FROM lancamento l JOIN partida p ON p.lancamento = l.id GROUP BY l.id
            HAVING coalesce(sum(p.valor) FILTER (WHERE p.lado = 'DEBITO'), 0) <> l.valor_total OR coalesce(sum(p.valor) FILTER (WHERE p.lado = 'CREDITO'), 0) <> l.valor_total""")).as("lançamentos equilibrados").isEmpty();
        assertThat(bd.fetch("SELECT diario, periodo FROM lancamento GROUP BY diario, periodo HAVING max(numero) <> count(*)")).as("diários sem buracos").isEmpty();
        if (integridadePelaApi()) assertThat(feito(200, pedir("GET", "/faturas/integridade", admin, null)).corpo().get("falhas")).isEmpty();
    }

    /** Falso onde o teste deixa a Faturação desligada ou a sessão caducada. */
    boolean integridadePelaApi() {
        return true;
    }

    String criarArmazem() {
        return feito(201, pedir("POST", "/armazens", admin, Map.of("codigo", "A" + unico(), "nome", "Loja"))).texto("id");
    }

    /** A 100,00 mais 16%, salvo se se disser outra coisa. */
    String produto(Object... mudancas) {
        return feito(201, pedir("POST", "/produtos", admin, com(Map.of("sku", "P" + unico(), "nome", "Arroz 5 kg", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL"), mudancas))).texto("id");
    }

    String comStock(String quantidade, Object... mudancas) {
        var p = produto(mudancas);
        entrada(p, quantidade);
        return p;
    }

    void entrada(String produto, String quantidade) {
        feito(201, pedir("POST", "/stock/entradas", admin, Map.of("id", UUID.randomUUID(), "produto", produto, "armazem", armazem, "quantidade", quantidade, "razao", "Manual")));
    }

    String cliente(Object... mudancas) {
        return feito(201, pedir("POST", "/clientes", admin, com(Map.of("nome", "Mercearia " + unico(), "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30), mudancas))).texto("id");
    }

    String terminal() {
        return feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão"))).texto("id");
    }

    void ligar(String quem, String terminal) {
        feito(204, pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(quem))));
    }

    R definirArmazem(String terminal, Object armazem) {
        return pedir("PUT", "/pos/terminais/" + terminal + "/armazem", admin, Map.of("armazem", armazem));
    }

    String abrirCaixa(String quem, String terminal, String fundo) {
        return feito(201, pedir("POST", "/caixa/sessoes", quem, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", fundo))).texto("id");
    }

    R abrirSessao(String quem, String terminal) {
        return pedir("POST", "/pos/sessoes", quem, Map.of("terminal", terminal));
    }

    Balcao balcao() {
        return balcao("OPERADOR", "1000");
    }

    Balcao balcao(String papel, String fundo) {
        return balcaoDe(entrarComo(papel), fundo);
    }

    Balcao balcaoDe(String quem, String fundo) {
        var t = terminal();
        ligar(quem, t);
        feito(204, definirArmazem(t, armazem));
        var c = abrirCaixa(quem, t, fundo);
        return new Balcao(quem, t, c, feito(201, abrirSessao(quem, t)).texto("id"));
    }

    static Map<String, Object> linha(String produto, String quantidade) {
        return Map.of("produto", produto, "quantidade", quantidade);
    }

    static Map<String, Object> por(String meio, String valor) {
        return Map.of("meio", meio, "valor", valor);
    }

    static Map<String, Object> venda(Balcao b, List<?> linhas, Object... pagamentos) {
        return Map.of("id", UUID.randomUUID(), "sessaoPos", b.sessao(), "linhas", linhas, "pagamentos", Arrays.asList(pagamentos));
    }

    /** Uma unidade a 116,00 em dinheiro. */
    static Map<String, Object> venda(Balcao b, String produto) {
        return venda(b, List.of(linha(produto, "1")), por("DINHEIRO", "116"));
    }

    R vender(Balcao b, Map<String, Object> venda) {
        return pedir("POST", "/pos/vendas", b.quem(), venda);
    }

    R vendida(Balcao b, Map<String, Object> venda) {
        return feito(201, vender(b, venda));
    }

    static Map<String, Object> devolucao(Object... pagamentos) {
        return Map.of("id", UUID.randomUUID(), "motivo", MOTIVO, "devolucao", Arrays.asList(pagamentos));
    }

    static Map<String, Object> parte(int ordem, String quantidade, Object... pagamentos) {
        return com(devolucao(pagamentos), "linhas", List.of(Map.of("ordem", ordem, "quantidade", quantidade)));
    }

    R devolver(String quem, String venda, Object pedido) {
        return pedir("POST", "/pos/vendas/" + venda + "/devolucoes", quem, pedido);
    }

    R devolverComAprovacao(String quem, String venda, Object pedido, String supervisor, String pin) {
        return pedirDe(PostosDeTeste.da(quem, dados), "POST", "/pos/vendas/" + venda + "/devolucoes", quem, pedido, "X-GestPro-Aprovador", idDe(supervisor), "X-GestPro-Aprovacao", pin);
    }

    String comPin(String papel) {
        var quem = entrarComo(papel);
        feito(204, pedir("PUT", "/sessao/pin", quem, Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)));
        return quem;
    }

    String idDe(String testemunho) {
        return feito(200, pedir("GET", "/sessao", testemunho, null)).texto("id");
    }

    R fecharCaixa(Balcao b, String contado) {
        return pedir("POST", "/caixa/sessoes/" + b.caixa() + "/fecho", b.quem(), Map.of("contado", contado));
    }

    String esperado(String caixa) {
        return feito(200, pedir("GET", "/caixa/sessoes/" + caixa, admin, null)).texto("esperado");
    }

    /** Sem a abertura nem o fecho: tipo, valor e descrição. */
    List<String> movimentosDeCaixa(String caixa) {
        return feito(200, pedir("GET", "/caixa/sessoes/" + caixa + "/movimentos", admin, null)).corpo().get("itens").valueStream().filter(m -> m.has("documento"))
            .map(m -> String.join(" ", campos(m, "tipo", "valor", "descricao"))).toList();
    }

    String saldo(String produto) {
        return feito(200, pedir("GET", "/stock/saldos?armazem=" + armazem, admin, null)).corpo().get("itens").valueStream().filter(s -> s.get("produto").asString().equals(produto))
            .map(s -> s.get("saldo").asString()).findFirst().orElse(null);
    }

    <T> T valor(Class<T> tipo, String sql) {
        return bd.fetchSingle(sql).get(0, tipo);
    }

    static List<String> campos(JsonNode n, String... campos) {
        return Arrays.stream(campos).map(c -> n.has(c) ? n.get(c).asString() : null).toList();
    }

    static List<List<String>> lista(R r, String lista, String... campos) {
        return r.corpo().get(lista).valueStream().map(n -> campos(n, campos)).toList();
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    /** Tudo o que está na base, tabela a tabela, menos o acesso. */
    Map<String, String> retrato() {
        var r = new TreeMap<String, String>();
        for (var t : DefaultSchema.DEFAULT_SCHEMA.getTables())
            if (!DE_ACESSO.contains(t.getName())) r.put(t.getName(), valor(String.class, "SELECT count(*) || ' ' || coalesce(md5(string_agg(t::text, '|' ORDER BY t::text)), '') FROM " + t.getName() + " t"));
        return r;
    }

    /** Recusa com este código e não deixa rasto. */
    R recusa(CodigoErro codigo, Supplier<R> pedido) {
        var antes = retrato();
        var r = pedido.get();
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(codigo);
        assertThat(retrato()).as("%s não deixa rasto", codigo).isEqualTo(antes);
        return r;
    }

    /**
     * Pára {@code primeiro} logo depois de gravar nesta tabela, ainda sem COMMIT, faz {@code segundo} e só depois o deixa acabar.
     * Devolve as duas respostas, e se o segundo esperou por uma tranca.
     */
    record Cruzados(R primeiro, R segundo, boolean esperou) {}

    Cruzados aMeio(Supplier<R> primeiro, String tabela, Supplier<R> segundo) throws Exception {
        var parado = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        var umaVez = new AtomicBoolean();
        gravacoes.depoisDeCada(t -> {
            if (!t.equals(tabela) || !umaVez.compareAndSet(false, true)) return;
            parado.countDown();
            esperar(continuar);
        });
        var a = CompletableFuture.supplyAsync(primeiro);
        try {
            esperar(parado);
            var b = CompletableFuture.supplyAsync(segundo);
            var esperou = esperarPorTranca(b);
            continuar.countDown();
            return new Cruzados(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS), esperou);
        } finally {
            continuar.countDown();
            gravacoes.parar();
        }
    }

    /** Até haver uma ligação desta base parada numa tranca, ou o pedido acabar sem esperar por nenhuma. */
    boolean esperarPorTranca(CompletableFuture<?> pedido) {
        while (!pedido.isDone()) {
            if (valor(int.class, "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'") > 0) return true;
            Thread.onSpinWait();
        }
        return false;
    }

    private static void esperar(CountDownLatch sinal) {
        try {
            assertThat(sinal.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
