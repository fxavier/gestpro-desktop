package mz.gestpro.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.FonteDeAvisos;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;

/** Uma fonte que não responde não prende as outras, nem as ligações à base. */
class FontesDeAvisosTest extends CenarioDeReposicao {
    /** Espera-se mesmo: o prazo é do sistema, e não do relógio da Instalação. */
    private static final Duration PRAZO = Duration.ofSeconds(2);

    private final CountDownLatch solta = new CountDownLatch(1);
    private final AtomicInteger pedida = new AtomicInteger();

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
                try {
                    solta.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return List.of();
            }
        });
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
    void umaFonteLentaNaoAtrasaAsOutrasNemSePedeOutraVezEnquantoNaoAcabar() {
        var primeira = avisos();
        assertThat(primeira.avisos()).containsExactlyInAnyOrder("COPIAS_POR_CONFIGURAR", "AVISO_INDISPONIVEL ARRANQUE");
        assertThat(primeira.demorou()).isBetween(PRAZO, PRAZO.multipliedBy(2));
        assertThat(avisos().avisos()).contains("AVISO_INDISPONIVEL ARRANQUE");
        assertThat(pedida).as("a segunda não prende mais um fio").hasValue(1);
        solta.countDown();
        for (int i = 0; pedida.get() < 2; i++) {
            assertThat(i).as("volta a pedir-se quando acabar").isLessThan(50);
            avisos();
        }
        assertThat(avisos().avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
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
