package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.FonteDeAvisos;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Os avisos servem a quem vende; não lhe podem tirar as ligações à base. */
@Import(VendaComAvisosPresosTest.PresaNaBase.class)
@TestPropertySource(properties = "teste.contexto=avisos-presos")
class VendaComAvisosPresosTest extends CenarioDoPos {
    private static final int POSTOS = 12; // mais do que as ligações que há

    @TestConfiguration
    static class PresaNaBase implements FonteDeAvisos {
        @Autowired DSLContext bd;
        @Autowired PlatformTransactionManager gestor;
        final AtomicInteger calculos = new AtomicInteger();
        volatile boolean presa;

        @Override
        public String nome() {
            return "ARRANQUE";
        }

        @Override
        public List<Aviso> avisos() {
            if (!presa) return List.of();
            calculos.incrementAndGet();
            new TransactionTemplate(gestor).executeWithoutResult(t -> bd.execute("SELECT pg_sleep(30)"));
            return List.of();
        }
    }

    @Autowired PresaNaBase fonte;
    @Autowired HikariDataSource pool;

    @Test
    void comDozePostosAPedirAvisosEUmaFontePresaNaBaseVendeSe() throws Exception {
        var balcao = balcao();
        var produto = comStock("10");
        var postos = IntStream.range(0, POSTOS).mapToObj(i -> entrarComo("ADMIN")).toList();
        fonte.presa = true;
        try (var fios = Executors.newVirtualThreadPerTaskExecutor()) {
            var pedidos = postos.stream().map(p -> CompletableFuture.supplyAsync(() -> pedir("GET", "/avisos", p, null), fios)).toList();
            for (int i = 0; fonte.calculos.get() == 0; i++) {
                assertThat(i).isLessThan(500);
                Thread.sleep(2);
            }
            Thread.sleep(300); // para os outros chegarem
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).as("só a do cálculo").isEqualTo(1);
            assertThat(fonte.calculos).hasValue(1);
            vendida(balcao, venda(balcao, produto));
            for (var p : pedidos) assertThat(feito(200, p.join()).corpo().get("itens").valueStream().map(a -> a.get("codigo").asString())).contains("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL");
        } finally {
            fonte.presa = false;
        }
        assertThat(saldo(produto)).startsWith("9");
    }
}
