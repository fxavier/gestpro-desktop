package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** O que muda quando o relógio muda: a meia-noite de Maputo a meio de uma venda, um relógio recuado e uma taxa que acabou. */
@TestPropertySource(properties = {"teste.contexto=pos-no-tempo", "teste.inicio=2027-12-31T21:58:00Z"})
class PosNoTempoTest extends CenarioDoPos {
    @Autowired TransactionTemplate transaccao;
    @Autowired EmissorDeTaxas emissorDeTaxas;

    /** O relógio pode ter ficado adiantado por outro teste: corrige-se como em produção. */
    @Override
    void loja() {
        feito(204, pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, relogio.agora))));
        super.loja();
    }

    @Test
    void aMeiaNoiteNaoParteUmaVendaEmDoisDias() {
        var a = balcao();
        var b = balcao();
        var p = comStock("9");
        var q = comStock("9");
        relogio.agora = Instant.parse("2027-12-31T21:59:59Z");
        var pedido = venda(a, p);
        // Parada antes de ler a data: os dois números e as duas datas são do ano novo.
        var v = feito(201, paradaEm("SELECT pg_advisory_xact_lock(hashtextextended('fatura:" + pedido.get("id") + "', 0))", a, pedido, () -> relogio.agora = Instant.parse("2027-12-31T22:00:01Z")));
        assertThat(v.texto("numero")).startsWith("VND/2028/");
        assertThat(v.texto("faturaNumero")).startsWith("FR/2028/");
        assertThat(v.texto("vendidaEm")).isEqualTo("2027-12-31T22:00:01Z").isEqualTo(feito(200, pedir("GET", "/faturas/" + v.texto("id"), admin, null)).texto("dataEmissao"));

        // Parada depois de a ler, enquanto outro Posto vende já no dia seguinte: a série não anda para trás, e repetir resolve.
        relogio.agora = Instant.parse("2028-01-01T21:59:59Z");
        admin = entrar("admin");
        var c = balcao();
        var d = balcao();
        var presa = venda(c, p);
        var r = paradaEm("SELECT * FROM saldo_stock WHERE produto = '" + p + "' FOR UPDATE", c, presa, () -> {
            relogio.agora = Instant.parse("2028-01-01T22:00:01Z");
            feito(201, CompletableFuture.supplyAsync(() -> vender(d, venda(d, q))).orTimeout(15, TimeUnit.SECONDS).join());
        });
        assertThat(r.codigo()).isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
        assertThat(saldo(p)).isEqualTo("8.0000");
        assertThat(vendida(c, presa).texto("vendidaEm")).isEqualTo("2028-01-01T22:00:01Z");
        assertThat(saldo(p)).isEqualTo("7.0000");
        assertThat(List.of(esperado(a.caixa()), esperado(b.caixa()), esperado(c.caixa()))).containsExactly("1116.00", "1000.00", "1116.00");
    }

    /** Vende com esta tranca tomada por outra ligação, e só a solta depois de {@code entretanto}. */
    private R paradaEm(String tranca, Balcao b, Map<String, Object> pedido, Runnable entretanto) {
        var venda = new CompletableFuture<R>();
        transaccao.executeWithoutResult(t -> {
            bd.fetch(tranca);
            CompletableFuture.supplyAsync(() -> vender(b, pedido)).thenAccept(venda::complete);
            assertThat(esperarPorTranca(venda)).isTrue();
            entretanto.run();
        });
        return venda.orTimeout(20, TimeUnit.SECONDS).join();
    }

    @Test
    void comORelogioRecuadoConsultaSeMasNaoSeVendeNemSeDevolve() {
        var b = balcao("GESTOR", "500");
        var p = comStock("9");
        var v = vendida(b, venda(b, p)).texto("id");
        relogio.agora = relogio.agora.minus(Duration.ofDays(1));
        recusa(RELOGIO_RECUADO, () -> vender(b, venda(b, p)));
        recusa(RELOGIO_RECUADO, () -> devolver(b.quem(), v, devolucao(por("DINHEIRO", "116"))));
        recusa(RELOGIO_RECUADO, () -> devolver(b.quem(), v, parte(0, "0.5", por("DINHEIRO", "58"))));
        feito(200, pedir("GET", "/pos/vendas/" + v, b.quem(), null));
        feito(200, pedir("GET", "/pos/produtos?terminal=" + b.terminal(), b.quem(), null));
        relogio.agora = relogio.agora.plus(Duration.ofDays(1));
        feito(201, devolver(b.quem(), v, devolucao(por("DINHEIRO", "116"))));
    }

    @Test
    void umProdutoSemTaxaHojeApareceSemElaENaoSeVende() {
        var tabela = EmissorDeTaxas.tabela(null);
        tabela.set(1, EmissorDeTaxas.linha("REDUZIDA", "0.05", "2023-01-01", "2027-12-30"));
        feito(200, pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(1, tabela))));
        var b = balcao();
        var p = comStock("9", "nome", "Consulta", "categoriaIva", "REDUZIDA");
        var lido = feito(200, pedir("GET", "/pos/produtos?terminal=" + b.terminal() + "&pesquisa=Consulta", b.quem(), null));
        assertThat(lista(lido, "itens", "id", "precoVenda", "taxaIva")).containsExactly(java.util.Arrays.asList(p, "100.00", null));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> vender(b, venda(b, List.of(linha(p, "1")), por("DINHEIRO", "105"))));
    }
}
