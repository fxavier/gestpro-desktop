package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LeituraLimitadaTest {
    private static final Duration PRAZO = Duration.ofMillis(200);
    private final CountDownLatch solta = new CountDownLatch(1);
    private final AtomicInteger leituras = new AtomicInteger();
    private final CountDownLatch voltou = new CountDownLatch(1);
    private volatile int presas = Integer.MAX_VALUE;

    @AfterEach
    void soltar() {
        solta.countDown();
    }

    private LeituraLimitada<String> leitura(Duration abandono) {
        return new LeituraLimitada<>(() -> {
            int esta = leituras.incrementAndGet();
            // Como uma chamada ao sistema que não volta: interromper não adianta.
            while (esta <= presas && solta.getCount() > 0) Thread.onSpinWait();
            return "lido";
        }, "sem resposta", PRAZO, abandono, voltou::countDown);
    }

    @Test
    void soAPrimeiraEsperaESoHaUmaPresa() throws Exception {
        var l = leitura(Duration.ofHours(1));
        assertThat(l.ler()).isEqualTo("sem resposta");
        var antes = System.nanoTime();
        for (int i = 0; i < 100; i++) assertThat(l.ler()).isEqualTo("sem resposta");
        assertThat(Duration.ofNanos(System.nanoTime() - antes)).isLessThan(PRAZO);
        assertThat(leituras).hasValue(1);
        assertThat(voltou.getCount()).isEqualTo(1);
        solta.countDown();
        voltou.await(); // quem decidiu sem ela fica a saber que já há resposta
        assertThat(l.ler()).isEqualTo("lido");
    }

    /** Quem pode esperar volta a perguntar: avisá-lo punha um disco lento a ser lido sem parar. */
    @Test
    void quemEsperaNaoPedeAviso() throws Exception {
        var l = leitura(Duration.ofHours(1));
        assertThat(l.esperar(PRAZO.multipliedBy(2))).isEqualTo("sem resposta");
        solta.countDown();
        assertThat(l.esperar(Duration.ofMinutes(1))).isEqualTo("lido");
        assertThat(voltou.await(300, java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse();
    }

    @Test
    void umaQueNuncaVoltaAbandonaSeCadaVezMaisDevagar() throws Exception {
        var l = leitura(Duration.ofMillis(300));
        for (var fim = System.nanoTime() + Duration.ofMillis(1500).toNanos(); System.nanoTime() < fim; Thread.sleep(10)) l.ler();
        assertThat(leituras.get()).isBetween(2, 3); // aos 300 e aos 900 ms
    }

    @Test
    void outraPenNoMesmoSitioVoltaAVerSe() throws Exception {
        presas = 1; // a primeira leitura fica presa para sempre
        var l = leitura(Duration.ofMillis(300));
        assertThat(l.ler()).isEqualTo("sem resposta");
        Thread.sleep(150);
        assertThat(l.ler()).isEqualTo("lido");
        assertThat(solta.getCount()).isEqualTo(1);
    }
}
