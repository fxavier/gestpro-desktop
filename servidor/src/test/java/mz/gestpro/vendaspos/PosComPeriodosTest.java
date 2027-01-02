package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** O POS lança sempre hoje: 15 de Janeiro. O fecho insere-se por SQL, porque a API não fecha o mês em que se está. */
@TestPropertySource(properties = "teste.contexto=pos-periodos")
@DirtiesContext
class PosComPeriodosTest extends CenarioDoPos {
    @Autowired TransactionTemplate transaccao;

    @Test
    void vendeEDevolveEnquantoSeFechaOMesPassadoEEsperaSemPrenderOCaixa() throws Exception {
        var b = balcao("GESTOR", "1000");
        var p = comStock("10");
        var venda = vendida(b, venda(b, p)).texto("id");
        transaccao.executeWithoutResult(t -> {
            prender("periodos:passados");
            prender("periodo:2026-12");
            vendida(b, venda(b, p));
        });
        for (var pedido : List.<Supplier<R>>of(() -> vender(b, venda(b, p)), () -> devolver(b.quem(), venda, parte(0, "1", por("DINHEIRO", "116"))))) {
            var emEspera = new CompletableFuture<?>[1];
            transaccao.executeWithoutResult(t -> {
                prender("periodo:2027-01");
                emEspera[0] = CompletableFuture.supplyAsync(pedido);
                // Noutra ligação: dentro desta transacção, pg_stat_activity não muda.
                assertThat(CompletableFuture.supplyAsync(() -> esperarPorTranca(emEspera[0])).orTimeout(20, TimeUnit.SECONDS).join()).as("espera pelo mês").isTrue();
                assertThat(bd.fetch("SELECT id FROM sessao_caixa WHERE id = '" + b.caixa() + "' FOR UPDATE NOWAIT")).as("o caixa está livre").hasSize(1);
                assertThat(bd.fetch("SELECT produto FROM saldo_stock WHERE produto = '" + p + "' FOR UPDATE NOWAIT")).as("o stock está livre").hasSize(1);
            });
            feito(201, (R) emEspera[0].get(20, TimeUnit.SECONDS));
        }

        var outra = vendida(b, venda(b, p)).texto("id");
        bd.execute("INSERT INTO apuramento_iva VALUES (gen_random_uuid(), '2027-01', 1, NULL, 0, 0, 0, 0, 0, true, gen_random_uuid(), now())");
        recusa(CodigoErro.PERIODO_IVA_APURADO, () -> vender(b, venda(b, p)));
        recusa(CodigoErro.PERIODO_IVA_APURADO, () -> devolver(b.quem(), outra, parte(0, "1", por("DINHEIRO", "116"))));
        bd.execute("INSERT INTO fecho_periodo SELECT gen_random_uuid(), periodo, 1, id, '{}', true, NULL, por, em FROM apuramento_iva");
        recusa(CodigoErro.PERIODO_FECHADO, () -> vender(b, venda(b, p)));
        recusa(CodigoErro.PERIODO_FECHADO, () -> devolver(b.quem(), outra, parte(0, "1", por("DINHEIRO", "116"))));
    }

    private void prender(String chave) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('" + chave + "', 0))");
    }
}
