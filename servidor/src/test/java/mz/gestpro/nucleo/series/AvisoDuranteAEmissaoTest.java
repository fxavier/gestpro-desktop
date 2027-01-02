package mz.gestpro.nucleo.series;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import mz.gestpro.CenarioDeReposicao;
import org.junit.jupiter.api.Test;

/** Quem consulta não tem o monitor de quem numera: o que se emita a meio não pode parecer uma base de outra história. */
class AvisoDuranteAEmissaoTest extends CenarioDeReposicao {
    private List<String> avisos() {
        var r = pedir("GET", "/avisos", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r.corpo().get("itens").valueStream().map(a -> a.get("codigo").asString()).toList();
    }

    private void semFalsoAlarme() {
        assertThat(avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
        assertThat(situacao().get("situacao").asString()).isIn("EM_DIA", "ATRASADO");
    }

    /** Das próximas vezes que alguém leia o registo só para consultar, faz isto antes de lhe dar o que leu. */
    private AtomicInteger entreAsLeituras(int vezes, Runnable fazer) {
        var registo = peca(RegistoDeSeries.class);
        var feitas = new AtomicInteger();
        disco.depoisDeLer = caminho -> {
            if (caminho.equals(REGISTO) && !Thread.holdsLock(registo) && feitas.getAndUpdate(n -> Math.min(n + 1, vezes)) < vezes) fazer.run();
        };
        return feitas;
    }

    @Test
    void emitirEntreAsDuasLeiturasDoAvisoNaoODispara() {
        emitir(1);
        var feitas = entreAsLeituras(2, () -> emitir(2));
        assertThat(avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
        assertThat(feitas).hasValue(2);
    }

    @Test
    void emitirEntreAsDuasLeiturasDaConsultaNaoADeixaPorConfirmar() {
        emitir(1);
        var feitas = entreAsLeituras(2, () -> emitir(2));
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(feitas).hasValue(2);
    }

    @Test
    void comAEmissaoParadaDepoisDeGravarORegistoEAntesDoCommit() throws Exception {
        emitir(1);
        disco.falha = () -> true;
        assertThat(emitir(fatura()).estado()).as("gravada, e o registo ficou atrasado").isGreaterThanOrEqualTo(500);
        disco.falha = () -> false;
        assertThat(noRegisto("FAT/2027")).isEqualTo(1);
        parada(() -> {
            assertThat(noRegisto("FAT/2027")).as("o anterior já lá está, e este ainda não").isEqualTo(2);
            assertThat(contar("fatura")).isEqualTo(2);
            assertThat(avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
        }, true);
        semFalsoAlarme();
    }

    @Test
    void comAEmissaoParadaDepoisDoCommitEAntesDeGravarORegisto() throws Exception {
        emitir(1);
        parada(() -> {
            assertThat(noRegisto("FAT/2027")).isEqualTo(1);
            assertThat(contar("fatura")).isEqualTo(2);
            assertThat(avisos()).containsExactly("COPIAS_POR_CONFIGURAR");
        }, false);
        semFalsoAlarme();
    }

    /** Pára a emissão na primeira gravação do registo, e deixa-a acabar depois de {@code entretanto}. */
    private void parada(Runnable entretanto, boolean depoisDeGravar) throws Exception {
        var chegou = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        Runnable parar = () -> {
            if (chegou.getCount() == 0) return;
            chegou.countDown();
            try {
                assertThat(continuar.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        if (depoisDeGravar) disco.depois = parar;
        else disco.antes = parar;
        var emissao = CompletableFuture.supplyAsync(() -> emitir(fatura()));
        try {
            assertThat(chegou.await(20, TimeUnit.SECONDS)).isTrue();
            entretanto.run();
        } finally {
            continuar.countDown();
        }
        assertThat(emissao.get(20, TimeUnit.SECONDS).estado()).isEqualTo(201);
    }
}
