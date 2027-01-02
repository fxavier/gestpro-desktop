package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.PERIODO_FECHADO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** O mês fechado, pela API, e o mês a fechar-se. */
@TestPropertySource(properties = "teste.contexto=compras-periodos")
@DirtiesContext
class RecepcoesEPeriodosTest extends CenarioDeRecepcoes {
    @Test
    void numMesFechadoNaoEntraNadaNemSequerORejeitado() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10"), doProduto(produto, "5", "10", "desconto", "50")), "data", "2026-12-20T10:00:00Z");
        var dezembro = "2026-12-31T21:59:59Z";
        var gravada = com(recepcao(chegou(1, "1")), "data", dezembro);
        recebido(p, gravada);
        apurarOMes("2026-12");
        fecharOMes("2026-12");
        for (var linha : List.of(chegou(1, "1"), chegou(1, "1", "0", "1"), chegou(2, "1")))
            assertThat(recusa(PERIODO_FECHADO, () -> receber(p, com(recepcao(linha), "data", dezembro))).corpo().get("detalhes").get("mes").asString()).isEqualTo("2026-12");
        assertThat(feito(201, receber(p, gravada)).corpo()).as("repetir não lança nada").isEqualTo(lido(p));
        recebido(p, com(recepcao(chegou(1, "1")), "data", "2026-12-31T22:00:00Z"));
        assertThat(saldo(produto)).isEqualTo("2.0000");
    }

    /** O pedido espera pelo mês com a linha dele presa, e mais nada. */
    @Test
    void esperaPeloMesSemPrenderOStockNemASerie() throws Exception {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10")));
        recebido(p, recepcao(chegou(1, "1")));
        var r = recepcao(chegou(1, "1"));
        feito(201, enquantoEspera(() -> bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('periodo:2027-01', 0))"), () -> receber(p, r), () -> {
            assertThat(bd.fetch("SELECT produto FROM saldo_stock WHERE produto = ?::uuid FOR UPDATE NOWAIT", produto)).as("o stock está livre").hasSize(1);
            assertThat(bd.fetch("SELECT id FROM serie_documento WHERE tipo = 'CONTA_PAGAR' FOR UPDATE NOWAIT")).as("a série está livre").isNotEmpty();
        }));
        assertThat(saldo(produto)).isEqualTo("2.0000");
    }
}
