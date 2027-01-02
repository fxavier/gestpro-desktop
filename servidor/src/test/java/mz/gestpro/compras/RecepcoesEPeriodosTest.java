package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.PERIODO_FECHADO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Maputo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** O mês fechado e o mês a fechar-se. Neste ramo ainda não há operação que feche um: {@link MesFechado} faz de conta. */
@TestPropertySource(properties = "teste.contexto=compras-periodos")
@DirtiesContext
@Import(RecepcoesEPeriodosTest.MesFechado.class)
class RecepcoesEPeriodosTest extends CenarioDeRecepcoes {
    static volatile YearMonth fechado;

    /** A contabilidade verdadeira, com as trancas de verdade, mais um mês que se dá por fechado. */
    @TestConfiguration
    static class MesFechado {
        @Bean
        @Primary
        Lancamentos lancamentosComMesFechado(@Qualifier("lancamentosNaBase") Lancamentos verdadeiros) {
            return (Lancamentos) Proxy.newProxyInstance(Lancamentos.class.getClassLoader(), new Class<?>[] {Lancamentos.class}, (p, metodo, a) -> {
                try {
                    var r = metodo.invoke(verdadeiros, a);
                    if (metodo.getName().equals("exigirPeriodoAberto") && fechado != null && !YearMonth.from(Maputo.dia((Instant) a[0])).isAfter(fechado))
                        throw new Recusa(PERIODO_FECHADO, Map.of("mes", YearMonth.from(Maputo.dia((Instant) a[0])).toString()));
                    return r;
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        }
    }

    @Autowired PlatformTransactionManager gestor;

    @Test
    void numMesFechadoNaoEntraNadaNemSequerORejeitado() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10"), doProduto(produto, "5", "10", "desconto", "50")), "data", "2026-12-20T10:00:00Z");
        var dezembro = "2026-12-31T21:59:59Z";
        var gravada = com(recepcao(chegou(1, "1")), "data", dezembro);
        recebido(p, gravada);
        fechado = YearMonth.of(2026, 12);
        try {
            for (var linha : List.of(chegou(1, "1"), chegou(1, "1", "0", "1"), chegou(2, "1")))
                assertThat(recusa(PERIODO_FECHADO, () -> receber(p, com(recepcao(linha), "data", dezembro))).corpo().get("detalhes").get("mes").asString()).isEqualTo("2026-12");
            assertThat(feito(201, receber(p, gravada)).corpo()).as("repetir não lança nada").isEqualTo(lido(p));
            recebido(p, com(recepcao(chegou(1, "1")), "data", "2026-12-31T22:00:00Z"));
        } finally {
            fechado = null;
        }
        assertThat(saldo(produto)).isEqualTo("2.0000");
    }

    /** O pedido espera pelo mês com a linha dele presa, e mais nada. */
    @Test
    void esperaPeloMesSemPrenderOStockNemASerie() throws Exception {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10")));
        recebido(p, recepcao(chegou(1, "1")));
        var r = recepcao(chegou(1, "1"));
        try (var fio = Executors.newSingleThreadExecutor()) {
            var resposta = new TransactionTemplate(gestor).execute(t -> {
                bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('periodo:2027-01', 0))");
                var emEspera = fio.submit(() -> receber(p, r));
                await().pollInSameThread().until(() -> bd.fetchValue("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid))").equals(1L));
                assertThat(bd.fetch("SELECT produto FROM saldo_stock WHERE produto = ?::uuid FOR UPDATE NOWAIT", produto)).as("o stock está livre").hasSize(1);
                assertThat(bd.fetch("SELECT id FROM serie_documento WHERE tipo = 'CONTA_PAGAR' FOR UPDATE NOWAIT")).as("a série está livre").isNotEmpty();
                assertThat(emEspera.isDone()).isFalse();
                return emEspera;
            });
            feito(201, resposta.get());
        }
        assertThat(saldo(produto)).isEqualTo("2.0000");
    }
}
