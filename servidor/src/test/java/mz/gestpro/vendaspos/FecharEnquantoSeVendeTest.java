package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** Quem apura, estorna, fecha e reabre espera por quem está a lançar, e um pelo outro. Cada teste pára um a meio da transacção e vê o outro esperar. */
@TestPropertySource(properties = {"teste.contexto=fechar-enquanto-se-vende", "teste.inicio=2026-01-20T08:00:00Z"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class FecharEnquantoSeVendeTest extends CenarioDoPos {
    private static final List<?> LINHAS = List.of(Map.of("descricao", "Cimento 50 kg", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16"));
    private static final String JANEIRO = "2026-01", FEVEREIRO = "2026-02", MARCO = "2026-03";

    private void ir(String instante) {
        relogio.agora = Instant.parse(instante);
        admin = entrar("admin");
    }

    private R periodo(String caminho, Object corpo) {
        return pedir("POST", "/contabilidade/periodos/" + caminho, admin, corpo);
    }

    private R apurar(String mes) {
        return periodo(mes + "/iva", null);
    }

    private R estornar(String mes) {
        return periodo(mes + "/iva/estorno", Map.of("motivo", "Faltava um papel do mês"));
    }

    private R declarar(String mes, String apuramento) {
        return periodo(mes + "/iva/declaracao", Map.of("apuramento", apuramento, "entregueEm", "2026-04-02", "referencia", "AT-" + mes));
    }

    private R fechar(String mes, UUID id) {
        return periodo(mes + "/fecho", Map.of("id", id));
    }

    private R fechar(String mes) {
        return fechar(mes, UUID.randomUUID());
    }

    private R reabrir(String mes) {
        return periodo(mes + "/reabertura", Map.of("motivo", "Faltava um papel do mês"));
    }

    private void verificar() {
        feito(200, pedir("GET", "/faturas/integridade", admin, null));
    }

    /** 100,00 mais 16,00 de IVA. */
    private R emitir(String cliente, String quando) {
        return pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", quando, "dataVencimento", "2026-12-20T10:00:00Z", "linhas", LINHAS));
    }

    private R papel(String cliente, String dia) {
        return pedir("POST", "/faturas/contingencia", admin, Map.of("id", UUID.randomUUID(), "numero", "A/" + unico(), "cliente", cliente, "dataEmissao", dia, "dataVencimento", "2026-12-20",
            "total", "116.00", "linhas", LINHAS));
    }

    private R receber(Balcao b, String fatura, String quando) {
        return pedir("POST", "/faturas/" + fatura + "/recebimentos", b.quem(), Map.of("id", UUID.randomUUID(), "valor", "10", "recebidoEm", quando, "meio", "DINHEIRO", "sessaoCaixa", b.caixa()));
    }

    /** O que ficou gravado no fecho, e o mesmo refeito agora dos lançamentos. */
    private List<String> exigirQueOFechoBata(String mes) {
        var m = java.time.YearMonth.parse(mes);
        var gravado = feito(200, pedir("GET", "/contabilidade/periodos/" + mes, admin, null)).corpo().get("fecho").get("balancete").valueStream()
            .map(c -> String.join(" ", campos(c, "conta", "debitos", "creditos", "saldo"))).toList();
        var refeito = feito(200, pedir("GET", "/contabilidade/balancete?de=" + m.atDay(1) + "&ate=" + m.atEndOfMonth(), admin, null)).corpo().get("contas").valueStream()
            .map(c -> String.join(" ", campos(c, "codigo", "debitos", "creditos", "saldoActual"))).toList();
        assertThat(gravado).isEqualTo(refeito);
        return gravado;
    }

    @Test
    void umaVendaQueAtravessaAMeiaNoiteFicaNoMesEmQueComecou() throws Exception {
        ir("2026-01-31T21:59:00Z");
        var b = balcao("GESTOR", "1000");
        var p = comStock("10");
        for (var quem : List.<Supplier<R>>of(() -> fechar(JANEIRO), () -> apurar(JANEIRO))) {
            relogio.agora = Instant.parse("2026-01-31T21:59:59Z");
            var c = aMeio(() -> vender(b, venda(b, p)), "serie_documento", () -> {
                relogio.agora = Instant.parse("2026-01-31T22:00:01Z");
                return quem.get();
            });
            assertThat(c.esperou()).as("espera pela venda").isTrue();
            feito(201, c.primeiro());
            if (c.segundo().estado() == 201) assertThat(c.segundo().texto("liquidado")).as("as duas vendas").isEqualTo("32.00");
            else assertThat(c.segundo().codigo()).isEqualTo(PERIODO_COM_IMPEDIMENTOS); // por apurar
        }
        feito(201, vender(b, venda(b, p))); // já é de Fevereiro
        feito(200, fecharCaixa(b, "1348"));
        verificar();
        feito(201, fechar(JANEIRO));
        assertThat(exigirQueOFechoBata(JANEIRO)).contains("44331 32.00 32.00 0.00", "711 0.00 200.00 200.00");
        assertThat(bd.fetch("SELECT periodo FROM lancamento WHERE origem <> 'AJUSTE' ORDER BY periodo").getValues(0, String.class)).startsWith(JANEIRO, JANEIRO).endsWith(FEVEREIRO);
    }

    /** Os que já tinham o mês entram; os que chegam depois de alguém o pedir para si são recusados. */
    @Test
    void cadaDocumentoFicaDentroDoFechoOuERecusado() throws Exception {
        ir("2026-02-02T08:00:00Z");
        var b = balcao("GESTOR", "1000");
        var p = comStock("10");
        var clientes = Stream.generate(() -> cliente()).limit(5).toList();
        var antiga = feito(201, emitir(clientes.get(0), "2026-01-25T10:00:00Z")).texto("id");
        var outra = feito(201, emitir(clientes.get(0), "2026-01-25T10:00:00Z")).texto("id");
        verificar();

        var parados = new CountDownLatch(2);
        var continuar = new CountDownLatch(1);
        gravacoes.depoisDeCada(t -> {
            if (!List.of("fatura", "recebimento").contains(t) || parados.getCount() == 0) return;
            parados.countDown();
            esperar(continuar);
        });
        try (var fios = Executors.newCachedThreadPool()) {
            List<Future<R>> antes, tarde;
            Future<R> recebimento, hoje;
            Future<List<R>> fecho;
            try {
                antes = Stream.<Supplier<R>>of(() -> emitir(clientes.get(1), "2026-01-26T10:00:00Z"), () -> papel(clientes.get(2), "2026-01-26"), () -> receber(b, antiga, "2026-01-26T10:00:00Z"))
                    .map(s -> fios.submit(s::get)).toList();
                // O papel e a factura seguem um atrás do outro, mas os três já têm o mês.
                esperar(parados);
                ateHaver(3, true, antes.getFirst());
                fecho = fios.submit(() -> List.of(apurar(JANEIRO), fechar(JANEIRO)));
                ateHaver(1, false, fecho);
                // São oito ao todo: o servidor tem dez ligações à base, e uma é a deste teste.
                tarde = Stream.<Supplier<R>>of(() -> emitir(clientes.get(3), "2026-01-27T10:00:00Z"), () -> papel(clientes.get(4), "2026-01-27")).map(s -> fios.submit(s::get)).toList();
                recebimento = fios.submit(() -> receber(b, outra, "2026-01-27T10:00:00Z"));
                hoje = fios.submit(() -> vender(b, venda(b, p)));
                ateHaver(4, false, fecho);
            } finally {
                continuar.countDown();
            }
            for (var f : antes) feito(201, f.get(30, TimeUnit.SECONDS));
            for (var r : fecho.get(30, TimeUnit.SECONDS)) feito(201, r);
            for (var f : tarde) assertThat(f.get(30, TimeUnit.SECONDS).codigo()).isIn(PERIODO_IVA_APURADO, PERIODO_FECHADO);
            feito(201, hoje.get(30, TimeUnit.SECONDS));
            // Este não é fiscal: pode entrar entre o apuramento e o fecho.
            var r = recebimento.get(30, TimeUnit.SECONDS);
            if (r.estado() != 201) assertThat(r.codigo()).isEqualTo(PERIODO_FECHADO);
        }
        assertThat(exigirQueOFechoBata(JANEIRO)).as("quatro facturas").contains("44331 64.00 64.00 0.00", "711 0.00 400.00 400.00");
    }

    /** Quantos pedidos têm, ou esperam, a tranca dos meses passados. Só essa: à espera de uma série também há quem esteja. */
    private void ateHaver(int quantos, boolean comATranca, Future<?> parado) {
        var limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (valor(int.class, "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND granted = " + comATranca
            + " AND (classid::bigint << 32 | objid::bigint) = hashtextextended('periodos:passados', 0) AND database = (SELECT oid FROM pg_database WHERE datname = current_database())") < quantos) {
            assertThat(parado.isDone()).as("acabou sem esperar").isFalse();
            assertThat(System.nanoTime()).as("faltam pedidos").isLessThan(limite);
            Thread.onSpinWait();
        }
    }

    /** Um recebimento não é fiscal, e por isso só o fecho o pára. */
    @Test
    void oFechoEsperaPorUmRecebimentoDoMes() throws Exception {
        var fatura = vendas();
        ir("2026-04-02T08:00:00Z");
        var b = balcao("GESTOR", "1000");
        verificar();
        feito(201, apurar(JANEIRO));
        var c = aMeio(() -> receber(b, fatura, "2026-01-26T10:00:00Z"), "recebimento", () -> fechar(JANEIRO));
        assertThat(c.esperou()).isTrue();
        feito(201, c.primeiro());
        feito(201, c.segundo());
        assertThat(exigirQueOFechoBata(JANEIRO)).contains("411 116.00 10.00 106.00");
    }

    @Test
    void doisAFecharFechamUmaVez() throws Exception {
        vendas();
        verificar();
        feito(201, apurar(JANEIRO));
        var c = aMeio(() -> fechar(JANEIRO), "fecho_periodo", () -> fechar(JANEIRO));
        assertThat(c.esperou()).isTrue();
        feito(201, c.primeiro());
        assertThat(c.segundo().codigo()).isEqualTo(PERIODO_JA_FECHADO);

        // O mesmo pedido duas vezes ao mesmo tempo: o segundo devolve o do primeiro.
        feito(201, apurar(FEVEREIRO));
        var id = UUID.randomUUID();
        var repetido = aMeio(() -> fechar(FEVEREIRO, id), "fecho_periodo", () -> fechar(FEVEREIRO, id));
        assertThat(repetido.esperou()).isTrue();
        assertThat(feito(201, repetido.segundo()).corpo()).isEqualTo(feito(201, repetido.primeiro()).corpo());
        assertThat(valor(int.class, "SELECT count(*) FROM fecho_periodo")).isEqualTo(2);
    }

    @Test
    void umAApurarEOutroAEstornarVaoUmDepoisDoOutro() throws Exception {
        vendas();
        var c = aMeio(() -> apurar(JANEIRO), "apuramento_iva", () -> estornar(JANEIRO));
        assertThat(c.esperou()).isTrue();
        feito(201, c.primeiro());
        feito(200, c.segundo());
        feito(201, apurar(JANEIRO));
        c = aMeio(() -> estornar(JANEIRO), "apuramento_iva_estorno", () -> apurar(JANEIRO));
        assertThat(c.esperou()).isTrue();
        feito(200, c.primeiro());
        assertThat(feito(201, c.segundo()).corpo().get("versao").asInt()).isEqualTo(3);
        assertThat(valor(String.class, "SELECT sum(CASE lado WHEN 'CREDITO' THEN valor ELSE -valor END)::text FROM partida WHERE conta = '4437'")).as("apurado uma só vez").isEqualTo("16.00");
    }

    /** O que se entrega às Finanças é o apuramento que lá está: nunca um já estornado. */
    @Test
    void umADeclararEOutroAEstornarVaoUmDepoisDoOutro() throws Exception {
        vendas();
        var visto = feito(201, apurar(JANEIRO)).texto("id");
        var c = aMeio(() -> estornar(JANEIRO), "apuramento_iva_estorno", () -> declarar(JANEIRO, visto));
        feito(200, c.primeiro());
        assertThat(c.segundo().codigo()).isEqualTo(PERIODO_NAO_APURADO);
        assertThat(c.esperou()).isTrue();
        var novo = feito(201, apurar(JANEIRO)).texto("id");
        c = aMeio(() -> declarar(JANEIRO, novo), "apuramento_iva_declaracao", () -> estornar(JANEIRO));
        feito(200, c.primeiro());
        assertThat(c.segundo().codigo()).isEqualTo(IVA_JA_DECLARADO);
        assertThat(c.esperou()).isTrue();
        assertThat(bd.fetch("SELECT FROM apuramento_iva_declaracao JOIN apuramento_iva_estorno USING (apuramento)")).as("declarado e estornado").isEmpty();
    }

    /** São meses diferentes: só a tranca dos meses passados os põe em fila. */
    @Test
    void fecharMarcoEReabrirFevereiroNaoPassamUmPeloOutro() throws Exception {
        vendas();
        verificar();
        for (var m : List.of(JANEIRO, FEVEREIRO, MARCO)) feito(201, apurar(m));
        for (var m : List.of(JANEIRO, FEVEREIRO)) feito(201, fechar(m));
        var c = aMeio(() -> reabrir(FEVEREIRO), "reabertura_periodo", () -> fechar(MARCO));
        assertThat(c.esperou()).isTrue();
        feito(200, c.primeiro());
        assertThat(c.segundo().corpo().get("impedimentos")).singleElement().satisfies(i -> assertThat(campos(i, "codigo")).containsExactly("MES_ANTERIOR_ABERTO"));

        feito(201, fechar(FEVEREIRO));
        c = aMeio(() -> fechar(MARCO), "fecho_periodo", () -> reabrir(FEVEREIRO));
        assertThat(c.esperou()).isTrue();
        feito(201, c.primeiro());
        assertThat(c.segundo().codigo()).isEqualTo(PERIODO_SEGUINTE_FECHADO);
        for (var m : List.of(JANEIRO, FEVEREIRO, MARCO)) exigirQueOFechoBata(m);
    }

    /** Uma factura em cada um dos três meses, todos já acabados. Devolve a de Janeiro. */
    private String vendas() {
        ir("2026-04-02T08:00:00Z");
        var c = cliente();
        var primeira = feito(201, emitir(c, "2026-01-25T10:00:00Z")).texto("id");
        feito(201, emitir(c, "2026-02-25T10:00:00Z"));
        feito(201, emitir(c, "2026-03-25T10:00:00Z"));
        return primeira;
    }
}
