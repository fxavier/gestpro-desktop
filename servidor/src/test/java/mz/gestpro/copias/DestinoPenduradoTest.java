package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.COPIA_EM_CURSO;
import static mz.gestpro.contratos.CodigoErro.DESTINO_DAS_COPIAS_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.NATUREZA_DIFERENTE;
import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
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
    private String tipo = "PRODUCAO";

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("tipo", tipo);
    }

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
        semPoderContinuar(SEM_PROVA);
        soltar();
        ate(() -> !estado().get("destino").has("erro"));
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        semPoderContinuar(SEM_PROVA);
        Files.move(fora, destino);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }

    private void semPoderContinuar(mz.gestpro.contratos.CodigoErro porque) {
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(porque);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
    }

    /** Depois de repor, ainda ninguém viu o destino: não se continua sem o ouvir. Quando responder, continua-se. */
    @Test
    void depoisDeReporEsperaSePelaRespostaDoDestino() {
        reporSemResposta(copia());
        semPoderContinuar(DESTINO_DAS_COPIAS_INDISPONIVEL);
        assertThat(situacao().path("soEncerrar").asString("")).isEqualTo("DESTINO_SEM_RESPOSTA");
        soltar();
        ate(() -> situacao().get("podeContinuar").asBoolean());
        assertThat(situacao().has("soEncerrar")).isFalse();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");
    }

    private void reporSemResposta(java.nio.file.Path copia) {
        parar();
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1)); // cada salvaguarda tem a sua data
        var r = ferramenta("", "repor", copia.toString());
        assertThat(r.codigo()).as(r.texto()).isZero();
        pendurar();
        arrancar();
        admin = entrar("admin");
    }

    /** Ligar o disco não resolvia nada: as séries do registo são da outra natureza, e só se pode encerrar. */
    @Test
    void comSeriesDaOutraNaturezaNaoMandaLigarODisco() {
        tipo = "DEMONSTRACAO";
        destino = pasta.resolve("outro-destino");
        nascer();
        activarCopias();
        var vazia = copia();
        reporSemResposta(vazia);
        soltar();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204); // abre-as de ensaio, sem números
        reporSemResposta(vazia);
        assertThat(situacao().path("soEncerrar").asString("")).as("com a Licença de ensaio, só falta o disco").isEqualTo("DESTINO_SEM_RESPOSTA");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(DESTINO_DAS_COPIAS_INDISPONIVEL);
        tipo = "PRODUCAO";
        acertarRelogio(relogio.agora);
        assertThat(situacao().path("soEncerrar").asString("")).isEqualTo("OUTRA_NATUREZA");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(NATUREZA_DIFERENTE);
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
        relogio.agora = relogio.agora.plus(Duration.ofHours(5));
        admin = entrar("admin");
        assertThat(pedir("POST", "/copias", admin, null).codigo()).as("o relógio saltou; quatro horas não passaram").isEqualTo(COPIA_EM_CURSO);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");

        peca(Vigia.class).abandono = Duration.ZERO;
        var boa = copia();
        assertThat(tentativas()).containsExactly("DESTINO_INACESSIVEL", "boa");
        solta.countDown();
        ate(() -> copiasVivas() == 0);
        assertThat(tentativas()).as("a abandonada já não conta").hasSize(2);
        assertThat(boa).exists();
    }

    private static long copiasVivas() {
        return Thread.getAllStackTraces().keySet().stream().filter(f -> f.getName().equals("copias")).count();
    }

    @Test
    void osAbandonadosTemLimiteENaoFicamComLigacoesABase() throws Exception {
        var presas = new java.util.concurrent.Semaphore(0);
        solta = new CountDownLatch(1);
        pen.aoAbrir = () -> {
            if (!Thread.currentThread().getName().equals("copias")) return;
            presas.release();
            prender();
        };
        peca(Vigia.class).abandono = Duration.ZERO;
        for (int i = 0; i <= Vigia.MAIS_PRESOS; i++) {
            relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
            assertThat(pedir("POST", "/copias", admin, null).estado()).isEqualTo(202);
            assertThat(presas.tryAcquire(30, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(COPIA_EM_CURSO);
        assertThat(copiasVivas()).isEqualTo(Vigia.MAIS_PRESOS + 1);
        ate(() -> naBase(b -> ((Number) b.fetchValue("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND state = 'idle in transaction'")).intValue()) <= 1);
    }

    /** Se acordar, esvaziava a base de prova a meio do teste seguinte. */
    @Test
    void umAbandonadoNaoVoltaAEntrarNaBase() throws Exception {
        var programas = peca(ProgramasDoPostgres.class);
        var anda = new CountDownLatch(1);
        var erro = new java.util.concurrent.atomic.AtomicReference<Exception>();
        var fio = new Thread(() -> {
            try {
                anda.await();
                programas.abrir(peca(Ligacao.class)).close();
            } catch (Exception e) {
                erro.set(e);
            }
        });
        fio.start();
        programas.interromper(fio);
        anda.countDown();
        fio.join();
        assertThat(erro.get()).isInstanceOf(java.sql.SQLException.class).hasMessage("Abandonado.");
        programas.abrir(peca(Ligacao.class)).close();
    }

    /** Um disco externo que adormece e leva quatro segundos a acordar: copia-se na mesma, e não se fica a ler sem parar. */
    @Test
    void umDiscoLentoRecebeCopiasENaoSeLeSemFim() throws Exception {
        var leituras = new java.util.concurrent.atomic.AtomicInteger();
        pen.aoLer = () -> {
            leituras.incrementAndGet();
            try {
                Thread.sleep(4000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        emitir(1);
        ate(() -> ultimo() == 2);
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(15));
        peca(Vigia.class).verificar();
        assertThat(noDestino()).hasSize(1);
        assertThat(estado().get("destino").get("erro").asString()).as("um pedido não espera por ele").isEqualTo("DESTINO_INACESSIVEL");
        Thread.sleep(9000); // a resposta tardia, e a leitura que ela pede
        int agora = leituras.get();
        Thread.sleep(9000);
        assertThat(leituras).hasValue(agora);
        var pedida = pedirCopia();
        assertThat(pedida.has("erro")).as("%s", pedida).isFalse();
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
