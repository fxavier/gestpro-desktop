package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.PERIODO_FECHADO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Um mês com compras apura-se e fecha-se (docs/contratos/periodos.md), também com elas a entrar. Cada teste tem a sua base, porque os meses são de todos. */
@TestPropertySource(properties = "teste.contexto=compras-fechar-mes")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class FecharMesComComprasTest extends CenarioDeRecepcoes {
    private static final String JANEIRO = "2027-01", NO_MES = "2027-01-20T10:00:00Z", EM_FEVEREIRO = "2027-02-02T08:00:00Z";

    private String banco() {
        return criado("/contas-bancarias", Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121")).texto("id");
    }

    /** O IVA em «taxa base iva». */
    private Map<String, Object> factura(String valor, String... iva) {
        var linhas = List.of(iva).stream().map(l -> l.split(" ")).map(l -> Map.of("taxa", l[0], "base", l[1], "iva", l[2])).toList();
        return com(Map.of(), "id", UUID.randomUUID(), "fornecedor", criarFornecedor(), "descricao", "Manutenção da grua", "valor", valor, "contaDebito", "63221", "emitidaEm", NO_MES, "venceEm", "2027-03-20T10:00:00Z",
            "documento", Map.of("numero", "FT " + unico(), "data", NO_MES), "iva", Map.of("tipoAquisicao", "OUTROS_BENS_SERVICOS", "linhas", linhas));
    }

    private R registar(Map<String, Object> conta) {
        return pedir("POST", "/contas-a-pagar", admin, conta);
    }

    private R pagar(Object conta, String valor, String banco) {
        return pedir("POST", "/contas-a-pagar/" + conta + "/pagamentos", admin, Map.of("id", UUID.randomUUID(), "valor", valor, "pagoEm", NO_MES, "meio", "CHEQUE", "contaBancaria", banco));
    }

    /** Uma unidade a 100,00 mais 16%, em dinheiro, hoje. O caixa fica fechado. */
    private void vender(String produto) {
        feito(200, pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")));
        var quem = entrarComo("OPERADOR");
        var terminal = criado("/terminais-pos", Map.of("codigo", "T" + unico(), "nome", "Balcão")).texto("id");
        feito(204, pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(quem))));
        feito(204, pedir("PUT", "/pos/terminais/" + terminal + "/armazem", admin, Map.of("armazem", armazem)));
        var caixa = feito(201, pedir("POST", "/caixa/sessoes", quem, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", "0"))).texto("id");
        var sessao = feito(201, pedir("POST", "/pos/sessoes", quem, Map.of("terminal", terminal))).texto("id");
        feito(201, pedir("POST", "/pos/vendas", quem, Map.of("id", UUID.randomUUID(), "sessaoPos", sessao, "linhas", List.of(Map.of("produto", produto, "quantidade", "1")), "pagamentos", List.of(Map.of("meio", "DINHEIRO", "valor", "116")))));
        feito(200, pedir("POST", "/caixa/sessoes/" + caixa + "/fecho", quem, Map.of("contado", "116")));
    }

    /** O que o fecho gravou, que tem de ser o mesmo que se refaz agora dos lançamentos. */
    private List<String> gravadoNoFecho() {
        var gravado = feito(200, doMes("GET", JANEIRO, null)).corpo().get("fecho").get("balancete").valueStream().map(c -> String.join(" ", campos(c, "conta", "debitos", "creditos", "saldo"))).toList();
        var m = YearMonth.parse(JANEIRO);
        var refeito = feito(200, pedir("GET", "/contabilidade/balancete?de=" + m.atDay(1) + "&ate=" + m.atEndOfMonth(), admin, null)).corpo().get("contas").valueStream()
            .map(c -> String.join(" ", campos(c, "codigo", "debitos", "creditos", "saldoActual"))).toList();
        assertThat(gravado).isEqualTo(refeito);
        return gravado;
    }

    private static List<Object> contas(JsonNode a) {
        return List.of(campos(a, "liquidado", "dedutivel", "regularizacoes", "creditoAnterior", "saldo", "semIvaDasCompras"), a.get("linhas"));
    }

    @Test
    void asComprasNaoMudamOApuramentoNemImpedemOFecho() {
        var produto = criarProduto();
        criado("/stock/entradas", Map.of("id", UUID.randomUUID(), "produto", produto, "armazem", armazem, "quantidade", "1", "razao", "Manual"));
        vender(produto);
        irPara(EM_FEVEREIRO);
        var semCompras = contas(apurarOMes(JANEIRO));
        assertThat(semCompras.getFirst()).isEqualTo(List.of("16.00", "0.00", "0.00", "0.00", "16.00", "true"));
        estornarOMes(JANEIRO);

        var p = aCaminho(List.of(doProduto(produto, "20", "10"))); // fica por receber o resto: também não impede
        recebido(p, com(recepcao(chegou(1, "10")), "data", NO_MES));
        var conta = feito(201, registar(factura("2210", "0.16 1000 160", "0.05 1000 50"))).texto("id");
        feito(201, pagar(conta, "500", banco()));
        feito(200, pedir("GET", "/faturas/integridade", admin, null));
        assertThat(feito(200, doMes("GET", JANEIRO, null)).corpo().get("impedimentos").valueStream().map(i -> i.get("codigo").asString())).containsExactly("IVA_POR_APURAR");
        assertThat(contas(apurarOMes(JANEIRO))).isEqualTo(semCompras);
        assertThat(feito(200, doMes("GET", JANEIRO, null)).corpo().get("impedimentos")).isEmpty();
        fecharOMes(JANEIRO);
        assertThat(gravadoNoFecho()).contains("211 100.00 0.00 100.00", "44311 176.00 0.00 176.00", "44331 32.00 32.00 0.00", "63221 2050.00 0.00 2050.00", "121 0.00 500.00 -500.00", "421 500.00 2326.00 1826.00")
            .noneMatch(l -> l.startsWith("4432"));
    }

    private record Cruzados(R primeiro, R segundo, boolean esperou) {}

    /** Pára {@code primeiro} depois de gravar nesta tabela, ainda sem COMMIT, faz {@code segundo}, e deixa-o acabar quando o outro esperar por ele. */
    private Cruzados aMeio(Supplier<R> primeiro, String tabela, Supplier<R> segundo) throws Exception {
        var parado = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        var umaVez = new AtomicBoolean();
        gravacoes.depoisDeCada(t -> {
            if (!t.equals(tabela) || !umaVez.compareAndSet(false, true)) return;
            parado.countDown();
            try {
                assertThat(continuar.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            var a = CompletableFuture.supplyAsync(primeiro);
            assertThat(parado.await(20, TimeUnit.SECONDS)).as("gravou em " + tabela).isTrue();
            var b = CompletableFuture.supplyAsync(segundo);
            await().until(() -> b.isDone() || contar("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'") > 0);
            var esperou = !b.isDone();
            continuar.countDown();
            return new Cruzados(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS), esperou);
        } finally {
            continuar.countDown();
            gravacoes.parar();
        }
    }

    private R apurar() {
        return doMes("POST", JANEIRO + "/iva", null);
    }

    private R fechar() {
        return doMes("POST", JANEIRO + "/fecho", Map.of("id", UUID.randomUUID()));
    }

    /** Quem chega depois espera. Apurado, entra na mesma; fechado, só a conta à mão entra, e com a data de hoje. */
    @ParameterizedTest
    @ValueSource(strings = {"receber", "registar", "pagar"})
    void lancarEnquantoOMesSeApuraESeFecha(String operacao) throws Exception {
        irPara(EM_FEVEREIRO);
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "20", "10")));
        var conta = feito(201, registar(factura("1160", "0.16 1000 160"))).texto("id");
        var banco = banco();
        Supplier<R> lancar = switch (operacao) {
            case "receber" -> () -> receber(p, com(recepcao(chegou(1, "1")), "data", NO_MES));
            case "registar" -> () -> registar(factura("116", "0.16 100 16"));
            default -> () -> pagar(conta, "10", banco);
        };
        var tabela = operacao.equals("pagar") ? "pagamento_fornecedor" : "conta_pagar";
        feito(200, pedir("GET", "/faturas/integridade", admin, null));

        var c = aMeio(lancar, tabela, this::apurar);
        assertThat(c.esperou()).as("apurar espera por quem lança").isTrue();
        feito(201, c.primeiro());
        feito(201, c.segundo());
        estornarOMes(JANEIRO);
        c = aMeio(this::apurar, "apuramento_iva", lancar);
        assertThat(c.esperou()).as("quem lança espera por quem apura").isTrue();
        feito(201, c.primeiro());
        feito(201, c.segundo());

        c = aMeio(lancar, tabela, this::fechar);
        assertThat(c.esperou()).as("fechar espera por quem lança").isTrue();
        feito(201, c.primeiro());
        feito(201, c.segundo());
        var tres = switch (operacao) {
            case "receber" -> List.of("211 30.00 0.00 30.00", "44311 164.80 0.00 164.80", "421 0.00 1194.80 1194.80");
            case "registar" -> List.of("63221 1300.00 0.00 1300.00", "44311 208.00 0.00 208.00", "421 0.00 1508.00 1508.00");
            default -> List.of("121 0.00 30.00 -30.00", "421 30.00 1160.00 1130.00");
        };
        assertThat(gravadoNoFecho()).as("os três entraram").containsAll(tres);

        reabrirOMes(JANEIRO);
        c = aMeio(this::fechar, "fecho_periodo", lancar);
        assertThat(c.esperou()).as("quem lança espera por quem fecha").isTrue();
        feito(201, c.primeiro());
        if (operacao.equals("registar")) assertThat(feito(201, c.segundo()).texto("lancadaEm")).isEqualTo(EM_FEVEREIRO);
        else assertThat(c.segundo().codigo()).as("%s", c.segundo().corpo()).isEqualTo(PERIODO_FECHADO);
        assertThat(gravadoNoFecho()).as("o quarto não").containsAll(tres);
        if (operacao.equals("receber")) {
            assertThat(saldo(produto)).isEqualTo("3.0000");
            assertThat(lido(p).get("recepcoes")).hasSize(3);
        }
        if (operacao.equals("pagar")) assertThat(feito(200, pedir("GET", "/contas-a-pagar/" + conta, admin, null)).texto("pago")).isEqualTo("30.00");
    }
}
