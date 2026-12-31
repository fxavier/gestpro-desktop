package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.COPIA_EM_CURSO;
import static mz.gestpro.contratos.CodigoErro.DESTINO_DAS_COPIAS_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import mz.gestpro.nucleo.RegistoParaCopiar;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Um disco que não dá erro: não responde, e quem lhe pediu alguma coisa fica à espera para sempre. */
class DestinoPenduradoTest extends CenarioDeCopias {
    private volatile CountDownLatch solta = new CountDownLatch(0);

    @BeforeEach
    void comCopias() {
        activarCopias();
        emitir(1);
        ate(() -> ultimo() == 1);
    }

    @AfterEach
    void soltar() {
        pen.aoLer = () -> {};
        pen.aoAbrir = () -> {};
        solta.countDown();
    }

    /** Como uma chamada ao sistema: interromper não adianta. */
    private void prender() {
        boolean interrompido = false;
        while (true) {
            try {
                solta.await();
                break;
            } catch (InterruptedException e) {
                interrompido = true;
            }
        }
        if (interrompido) Thread.currentThread().interrupt();
    }

    private void pendurar() {
        solta = new CountDownLatch(1);
        pen.aoLer = this::prender;
    }

    private int ultimo() {
        var ficheiro = destino.resolve(Destino.REGISTO);
        if (Files.notExists(ficheiro)) return 0;
        return JsonMapper.shared().readTree(ler(ficheiro)).get("registo").get("series").get("FAT/2027").get("ultimo").asInt();
    }

    @Test
    void asConsultasNaoPrendemAsLigacoesDeQueUmaVendaPrecisa() throws Exception {
        pendurar();
        try (var fios = Executors.newFixedThreadPool(24)) {
            var consultas = new ArrayList<Future<R>>();
            for (int i = 0; i < 12; i++) {
                consultas.add(fios.submit(() -> pedir("GET", "/copias", admin, null)));
                consultas.add(fios.submit(() -> pedir("GET", "/series/registo", admin, null)));
            }
            Thread.sleep(500); // já lá estão todas
            ate(() -> peca(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections() == 0);
            assertThat(consultas).as("à espera do disco, e sem ligações").noneMatch(Future::isDone);
            assertThat(emitir(fatura()).estado()).isEqualTo(201);
            for (var c : consultas) assertThat(c.get(30, TimeUnit.SECONDS).estado()).isEqualTo(200);
        }
        assertThat(estado().get("destino").get("erro").asString()).isEqualTo("DESTINO_INACESSIVEL");
        soltar();
        ate(() -> ultimo() == 2);
        assertThat(estado().get("destino").has("erro")).isFalse();
    }

    /** A base e o registo voltaram atrás, e o disco que o desmentia não responde ao arrancar. Quando responder, tem de se dar por isso. */
    @Test
    void arrancaVendeEQuandoODestinoRespondeDescobreSeQueEstavaAFrente() throws Exception {
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 4);
        parar();
        escrever(ficheiroDoRegisto(), antigo);
        pendurar();
        var antes = System.nanoTime();
        reporAMao(copia);
        assertThat(Duration.ofNanos(System.nanoTime() - antes)).isLessThan(Duration.ofSeconds(40));
        assertThat(numero(fatura())).as("sem resposta, nada aqui o podia saber").isEqualTo("FAT/2027/000002");
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");

        soltar(); // e a Vigia não corre neste teste
        ate(() -> situacao().get("situacao").asString().equals("POR_CONFIRMAR"));
        assertThat(ultimo()).as("não se escreveu por cima do que ele sabia").isEqualTo(4);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
    }

    /** O destino já desmentiu o registo local. Tirar a pen, ou ela deixar de responder, não pode devolver-lhe a prova. */
    @Test
    void esconderODestinoNaoDaAProvaQueEleTirava() throws Exception {
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 4);
        parar();
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");

        pendurar();
        semPoderContinuar();
        soltar();
        ate(() -> !estado().get("destino").has("erro"));
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        semPoderContinuar();
        Files.move(fora, destino);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }

    private void semPoderContinuar() {
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(DESTINO_DAS_COPIAS_INDISPONIVEL);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
    }

    /** Depois de repor, ainda ninguém viu o destino: não se continua sem o ouvir. Quando responder, continua-se. */
    @Test
    void depoisDeReporEsperaSePelaRespostaDoDestino() {
        var copia = copia();
        parar();
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
        pendurar();
        arrancar();
        admin = entrar("admin");
        semPoderContinuar();
        soltar();
        ate(() -> situacao().get("podeContinuar").asBoolean());
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");
    }

    /** Uma escrita que nunca volta: ao fim de quatro horas, a cópia seguinte faz-se, e a presa conta como falhada. */
    @Test
    void umaCopiaPresaNaoAcabaComAsSeguintes() throws Exception {
        var preso = new CountDownLatch(1);
        var primeira = new AtomicBoolean(true);
        solta = new CountDownLatch(1);
        pen.aoAbrir = () -> {
            if (!Thread.currentThread().getName().equals("copias") || !primeira.getAndSet(false)) return;
            preso.countDown();
            prender();
        };
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
        assertThat(pedir("POST", "/copias", admin, null).estado()).isEqualTo(202);
        assertThat(preso.await(30, TimeUnit.SECONDS)).isTrue();
        relogio.agora = relogio.agora.plus(Duration.ofHours(3));
        admin = entrar("admin");
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(COPIA_EM_CURSO);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");

        relogio.agora = relogio.agora.plus(Duration.ofHours(1));
        admin = entrar("admin");
        var boa = copia();
        assertThat(tentativas()).containsExactly("DESTINO_INACESSIVEL", "boa");
        solta.countDown();
        ate(() -> Thread.getAllStackTraces().keySet().stream().noneMatch(f -> f.getName().equals("copias")));
        assertThat(tentativas()).as("a abandonada já não conta").hasSize(2);
        assertThat(boa).exists();
    }

    private java.util.List<String> tentativas() {
        return naBase(b -> b.fetch("SELECT coalesce(erro, 'boa') FROM copia WHERE tipo = 'COPIA' ORDER BY ordem").map(l -> l.get(0, String.class)));
    }

    @Test
    void umaEscritaPresaDoRegistoSubstituiSe() throws Exception {
        peca(CopiadorDoRegisto.class).stop();
        var preso = new CountDownLatch(1);
        var primeira = new AtomicBoolean(true);
        solta = new CountDownLatch(1);
        var copiador = new CopiadorDoRegisto(peca(DestinoDasCopias.class), peca(RegistoParaCopiar.class), pen, Duration.ofMillis(200));
        copiador.start();
        try {
            pen.aoAbrir = () -> {
                if (!primeira.getAndSet(false)) return;
                preso.countDown();
                prender();
            };
            emitir(1);
            assertThat(preso.await(30, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(250);
            assertThat(ultimo()).isEqualTo(1);
            copiador.acordar();
            ate(() -> ultimo() == 2);
        } finally {
            copiador.stop();
        }
    }
}
