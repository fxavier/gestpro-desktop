package mz.gestpro.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.FonteDeAvisos;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Uma fonte que não responde não prende as outras, nem as ligações à base. */
class FontesDeAvisosTest extends CenarioDeReposicao {
    /** Espera-se mesmo: o prazo é do sistema, e não do relógio da Instalação. */
    private static final Duration PRAZO = Duration.ofSeconds(2);

    private static final StackWalker PILHA = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final CountDownLatch solta = new CountDownLatch(1);
    private final AtomicInteger pedida = new AtomicInteger();
    private volatile boolean teimosa;
    private volatile Consumer<String> aoPerguntar = sql -> {};

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        servidor.registerBean("fonteLenta", FonteDeAvisos.class, () -> new FonteDeAvisos() {
            @Override
            public String nome() {
                return "ARRANQUE";
            }

            @Override
            public List<Aviso> avisos() {
                pedida.incrementAndGet();
                if (teimosa) esperarSemDesistir();
                else try {
                    solta.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return List.of();
            }
        });
        servidor.registerBean("escutaDaBase", DefaultExecuteListenerProvider.class, () -> new DefaultExecuteListenerProvider(new ExecuteListener() {
            @Override
            public void executeStart(ExecuteContext c) {
                aoPerguntar.accept(c.sql());
            }
        }));
    }

    /** Como uma leitura de disco que o sistema não deixa interromper. */
    private void esperarSemDesistir() {
        for (boolean acabou = false; !acabou; ) {
            try {
                solta.await();
                acabou = true;
            } catch (InterruptedException e) {
                // Continua presa.
            }
        }
    }

    /** Se quem está a correr é uma fonte de avisos, e não um pedido. */
    private static boolean naFonte() {
        return PILHA.walk(p -> p.anyMatch(q -> FonteDeAvisos.class.isAssignableFrom(q.getDeclaringClass())));
    }

    private int ligacoes() {
        return peca(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
    }

    private static void ate(String oQue, BooleanSupplier feito) throws InterruptedException {
        for (int i = 0; !feito.getAsBoolean(); i++) {
            assertThat(i).as(oQue).isLessThan(250);
            Thread.sleep(20);
        }
    }

    private record Resposta(List<String> avisos, Duration demorou) {}

    private Resposta avisos() {
        var antes = System.nanoTime();
        var r = pedir("GET", "/avisos", admin, null);
        var demorou = Duration.ofNanos(System.nanoTime() - antes);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return new Resposta(r.corpo().get("itens").valueStream().map(a -> a.get("codigo").asString() + (a.get("dados").has("fonte") ? " " + a.get("dados").get("fonte").asString() : "")).toList(), demorou);
    }

    @Test
    void passadoOPrazoOCalculoInterrompeSeEOPedidoSeguinteCalculaOutraVez() {
        var primeira = avisos();
        assertThat(primeira.avisos()).containsExactlyInAnyOrder("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL ARRANQUE");
        assertThat(primeira.demorou()).isBetween(PRAZO.minusMillis(100), PRAZO.multipliedBy(2));
        // Sem ninguém a soltar. O pedido que chegue mesmo antes de ela acabar ainda é desse cálculo.
        for (int i = 0; pedida.get() < 2; i++) {
            assertThat(i).as("volta a calcular-se").isLessThan(50);
            avisos();
        }
        solta.countDown();
        assertThat(avisos().avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
    }

    @Test
    void osPostosTodosPartilhamUmSoCalculoEUmaFonteTeimosaNaoSeLancaPorCima() throws Exception {
        teimosa = true;
        for (var r : aoMesmoTempo(12, i -> avisos())) assertThat(r.avisos()).containsExactlyInAnyOrder("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL ARRANQUE");
        var atrasado = avisos();
        assertThat(atrasado.avisos()).contains("AVISO_INDISPONIVEL ARRANQUE");
        assertThat(atrasado.demorou()).as("o prazo conta-se do início do cálculo").isLessThan(PRAZO.dividedBy(2));
        assertThat(pedida).hasValue(1);
        solta.countDown();
        for (int i = 0; pedida.get() < 2; i++) {
            assertThat(i).as("volta a calcular-se quando acabar").isLessThan(50);
            avisos();
        }
        assertThat(avisos().avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
    }

    /** Uma leitura presa custa um fio, e nenhuma ligação à base. */
    @Test
    void comODiscoPresoEmTodasAsFontesNenhumaLigacaoFicaOcupada() throws Exception {
        var leituras = new ConcurrentLinkedQueue<String>();
        disco.aoLer = caminho -> {
            if (!naFonte()) return;
            leituras.add(caminho);
            esperarSemDesistir();
        };
        teimosa = true;
        var presas = List.of("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL ARRANQUE", "AVISO_INDISPONIVEL FATURACAO", "AVISO_INDISPONIVEL LICENCIAMENTO", "AVISO_INDISPONIVEL NUCLEO");
        for (int i = 0; i < 3; i++) assertThat(avisos().avisos()).containsExactlyInAnyOrderElementsOf(presas);
        assertThat(leituras).as("nenhuma se lança por cima").containsExactlyInAnyOrder("", "licenca/licenca.lic", REGISTO, "integridade/ultima.json");
        ate("ligações ocupadas com o disco preso", () -> ligacoes() == 0);
        solta.countDown();
        ate("voltam a calcular-se", () -> avisos().avisos().equals(List.of("COPIAS_POR_CONFIGURAR")));
    }

    @Test
    void nenhumaFonteLeODiscoComUmaLigacaoNemABaseSemTransaccao() {
        solta.countDown();
        var lidos = new ConcurrentSkipListSet<String>();
        var faltas = new ConcurrentLinkedQueue<String>();
        disco.aoLer = caminho -> {
            if (!naFonte()) return;
            lidos.add(caminho);
            if (TransactionSynchronizationManager.isActualTransactionActive()) faltas.add("disco com ligação: " + caminho);
        };
        aoPerguntar = sql -> {
            if (naFonte() && !TransactionSynchronizationManager.isActualTransactionActive()) faltas.add("base sem transacção: " + sql);
        };
        avisos();
        ficheiros.gravar("licenca/licenca.lic", "estragado".getBytes(StandardCharsets.US_ASCII)); // lê-se então também o da cópia
        assertThat(avisos().avisos()).contains("INSTALACAO_EM_LEITURA");
        assertThat(faltas).isEmpty();
        assertThat(lidos).contains("", "licenca/licenca.lic", "licenca/anterior.lic", REGISTO, "integridade/ultima.json");
    }

    @Test
    void umaFonteParadaNaBaseLargaALigacao() {
        solta.countDown();
        naBase(b -> {
            b.transaction(t -> {
                t.dsl().execute("LOCK TABLE fecho_periodo IN ACCESS EXCLUSIVE MODE");
                assertThat(avisos().avisos()).containsExactlyInAnyOrder("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL NUCLEO");
                // Com a tabela ainda presa: quem larga é o prazo na base.
                for (int i = 0; t.dsl().fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND relation = 'fecho_periodo'::regclass")) > 0; i++) {
                    assertThat(i).as("continua à espera da tabela").isLessThan(200);
                    Thread.sleep(20);
                }
            });
            return null;
        });
        // A transacção desfaz-se logo a seguir, noutro fio.
        for (int i = 0; avisos().avisos().size() > 1; i++) assertThat(i).as("volta a pedir-se").isLessThan(50);
        assertThat(avisos().avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
    }
}
