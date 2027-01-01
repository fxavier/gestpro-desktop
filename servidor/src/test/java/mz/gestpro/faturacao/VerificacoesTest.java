package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import mz.gestpro.contratos.Ficheiros;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.NoConnectionProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** A verificação de integridade que corre sozinha, e o que fica a saber-se dela. As horas são as de Maputo, duas a mais. */
@TestPropertySource(properties = "teste.contexto=verificacoes") // adultera uma factura e mexe no ficheiro do resultado
class VerificacoesTest extends CenarioDeFaturacao {
    private static final Duration NUNCA = Duration.ofDays(1);

    @Autowired Verificacoes verificacoes;

    /** Diz na resposta que vez é esta, sem olhar para a base. */
    private class DeFaz extends Integridade {
        final AtomicInteger vezes = new AtomicInteger();

        DeFaz() {
            super(bd, null, null, null);
        }

        @Override
        Resultado verificar(int lote) {
            return new Resultado(vezes.incrementAndGet(), List.of(), List.of());
        }
    }

    /** O disco do servidor, que não grava enquanto estiver cheio. */
    private class SemDisco implements Ficheiros {
        private final BooleanSupplier cheio;
        private final boolean apaga;

        SemDisco(BooleanSupplier cheio, boolean apaga) {
            this.cheio = cheio;
            this.apaga = apaga;
        }

        @Override
        public Optional<byte[]> ler(String caminho) {
            return ficheiros.ler(caminho);
        }

        @Override
        public void gravar(String caminho, byte[] conteudo) {
            if (cheio.getAsBoolean()) throw new UncheckedIOException(new IOException("No space left on device"));
            ficheiros.gravar(caminho, conteudo);
        }

        @Override
        public void apagar(String caminho) {
            if (!apaga) throw new UncheckedIOException(new IOException("Read-only file system"));
            ficheiros.apagar(caminho);
        }

        @Override
        public FileChannel temporario() {
            throw new UnsupportedOperationException();
        }
    }

    private Verificacoes outras(Integridade integridade, Ficheiros onde, Duration cada) {
        return new Verificacoes(bd, relogio, integridade, onde, cada);
    }

    @BeforeEach
    void nuncaSeVerificou() {
        ficheiros.apagar(Verificacoes.FICHEIRO);
    }

    private R ultima() {
        var r = pedir("GET", "/faturas/integridade/ultima", admin, null);
        assertThat(r.estado()).isEqualTo(200);
        return r;
    }

    /** Volta-se à hora de antes: os pedidos ao servidor acabavam a sessão e deixavam os outros testes com o relógio recuado. */
    private void passar(String instante) {
        relogio.agora = Instant.parse(instante);
        verificacoes.verSeEAltura();
        relogio.agora = INICIO;
    }

    private String feitaEm() {
        return ultima().texto("feitaEm");
    }

    @Test
    void antesDaPrimeiraDizQueNaoHouveENaoEsperaPelaNoite() {
        assertThat(ultima().corpo().isEmpty()).isTrue();
        emitida(fatura());
        verificacoes.verSeEAltura();
        var u = ultima().corpo();
        assertThat(u.get("feitaEm").asString()).isEqualTo(INICIO.toString());
        assertThat(u.get("automatica").asBoolean()).isTrue();
        assertThat(u.get("resultado").get("verificadas").asInt()).isPositive();
        assertThat(u.get("resultado").get("falhas").isEmpty()).isTrue();
    }

    @Test
    void depoisDissoCorreUmaVezPorNoite() {
        verificacoes.verSeEAltura();
        passar("2027-01-15T19:59:00Z"); // 21:59
        assertThat(feitaEm()).as("ainda se pode estar a vender").isEqualTo(INICIO.toString());
        passar("2027-01-15T20:00:00Z"); // 22:00
        assertThat(feitaEm()).isEqualTo("2027-01-15T20:00:00Z");
        passar("2027-01-16T03:45:00Z"); // 05:45
        assertThat(feitaEm()).as("já correu nesta noite").isEqualTo("2027-01-15T20:00:00Z");
        passar("2027-01-16T12:00:00Z");
        assertThat(feitaEm()).as("de dia não").isEqualTo("2027-01-15T20:00:00Z");
        passar("2027-01-17T01:00:00Z"); // 03:00, da noite que começou no dia 16
        assertThat(feitaEm()).isEqualTo("2027-01-17T01:00:00Z");
    }

    @Test
    void quemVendeDeNoiteNaoALevaEmCima() {
        verificacoes.verSeEAltura();
        var id = emitida(fatura()).texto("id");
        adulterar("UPDATE fatura SET emitida_em = '2027-01-15T21:00:00Z' WHERE id = '" + id + "'"); // 23:00
        try {
            passar("2027-01-15T21:29:00Z");
            assertThat(feitaEm()).as("emitiu-se há menos de meia hora").isEqualTo(INICIO.toString());
            passar("2027-01-15T21:31:00Z");
            assertThat(feitaEm()).isEqualTo("2027-01-15T21:31:00Z");
        } finally {
            adulterar("UPDATE fatura SET emitida_em = '" + INICIO + "' WHERE id = '" + id + "'");
        }
    }

    /** Um computador que se desliga à noite nunca chegava a verificar. */
    @Test
    void aoFimDeTresDiasCorreAQualquerHora() {
        verificacoes.verSeEAltura();
        passar("2027-01-18T08:59:00Z");
        assertThat(feitaEm()).isEqualTo(INICIO.toString());
        passar("2027-01-18T09:00:00Z");
        assertThat(feitaEm()).isEqualTo("2027-01-18T09:00:00Z");
    }

    @Test
    void comUmaDataNoFuturoNaoSeEsperaQueLaChegue() {
        passar("2027-03-01T09:00:00Z");
        passar("2027-01-15T10:00:00Z");
        assertThat(feitaEm()).isEqualTo("2027-01-15T10:00:00Z");
    }

    @Test
    void oQueNaoBateCertoFicaASaberSeEAVerificacaoAMaoActualizaO() {
        var id = emitida(fatura()).texto("id");
        adulterar("UPDATE fatura SET cliente_nome = 'Outro' WHERE id = '" + id + "'");
        try {
            verificacoes.verSeEAltura();
            assertThat(ultima().corpo().get("resultado").get("falhas")).singleElement().satisfies(f -> assertThat(f.get("motivo").asString()).isEqualTo("HASH_NAO_BATE"));
        } finally {
            adulterar("UPDATE fatura SET cliente_nome = 'Mercearia Central' WHERE id = '" + id + "'");
        }
        relogio.agora = INICIO.plusSeconds(60);
        assertThat(pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas").isEmpty()).isTrue();
        var u = ultima().corpo();
        assertThat(u.get("resultado").get("falhas").isEmpty()).isTrue();
        assertThat(u.get("automatica").asBoolean()).isFalse();
        assertThat(u.get("feitaEm").asString()).isEqualTo("2027-01-15T09:01:00Z");
    }

    /** Calar uma verificação que rebentou era dizer que estava tudo bem. */
    @Test
    void seNaoAcabarDizOEmVezDeFicarComOResultadoAnterior() {
        verificacoes.verSeEAltura();
        bd.execute("ALTER TABLE nota_debito_cancelamento RENAME TO fora_do_sitio");
        try {
            passar("2027-01-15T21:00:00Z");
        } finally {
            bd.execute("ALTER TABLE fora_do_sitio RENAME TO nota_debito_cancelamento");
        }
        var u = ultima().corpo();
        assertThat(u.get("feitaEm").asString()).isEqualTo("2027-01-15T21:00:00Z");
        assertThat(u.has("resultado")).isFalse();
    }

    /** Depois de repor uma cópia, a base é outra: o que se sabia era da que lá estava. */
    @Test
    void oResultadoDeOutraBaseNaoVale() {
        verificacoes.verSeEAltura();
        var guardado = new String(ficheiros.ler(Verificacoes.FICHEIRO).orElseThrow(), java.nio.charset.StandardCharsets.UTF_8);
        ficheiros.gravar(Verificacoes.FICHEIRO, guardado.replaceFirst("\"base\":\\d+", "\"base\":1").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(ultima().corpo().isEmpty()).isTrue();
        ficheiros.gravar(Verificacoes.FICHEIRO, new byte[] {'{'});
        assertThat(ultima().corpo().isEmpty()).as("um ficheiro estragado também não").isTrue();
    }

    @Test
    void oServidorAgendaASozinhoAoArrancar() throws Exception {
        assertThat(verificacoes.isRunning()).as("arrancou com o servidor").isTrue();
        var agendada = outras(new DeFaz(), ficheiros, Duration.ofMillis(60));
        agendada.start();
        try {
            for (int i = 0; ficheiros.ler(Verificacoes.FICHEIRO).isEmpty(); i++) {
                assertThat(i).as("ninguém a fez").isLessThan(500);
                Thread.sleep(20);
            }
        } finally {
            agendada.stop();
        }
        assertThat(ultima().corpo().get("automatica").asBoolean()).isTrue();
    }

    @Test
    void dasQueSeCruzamFicaAQueComecouDepois() throws Exception {
        var comecou = new CountDownLatch(1);
        var podeAcabar = new CountDownLatch(1);
        var cruzadas = outras(new DeFaz() {
            @Override
            Resultado verificar(int lote) {
                var r = super.verificar(lote);
                if (r.verificadas() > 1) return r;
                comecou.countDown();
                try {
                    assertThat(podeAcabar.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return r;
            }
        }, ficheiros, NUNCA);
        cruzadas.start();
        try (var fio = Executors.newSingleThreadExecutor()) {
            var primeira = fio.submit(() -> cruzadas.verificar());
            assertThat(comecou.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(cruzadas.verificar().verificadas()).isEqualTo(2);
            podeAcabar.countDown();
            assertThat(primeira.get(10, TimeUnit.SECONDS).verificadas()).isEqualTo(1);
            assertThat(cruzadas.ultima().resultado().verificadas()).isEqualTo(2);
        } finally {
            podeAcabar.countDown();
            cruzadas.stop();
        }
    }

    /** Parar o servidor corta a ligação à base: dizer depois que a verificação não chegou ao fim era um falso alarme. */
    @Test
    void aQueOFimDoServicoCortaNaoSeGuarda() {
        var cortada = outras(new DeFaz(), ficheiros, NUNCA);
        cortada.start();
        cortada.verificar();
        cortada.stop();
        cortada.verificar();
        assertThat(cortada.ultima().resultado().verificadas()).isEqualTo(1);
    }

    /** Com o disco cheio lia-se o resultado de antes, e a verificação inteira repetia-se de quarto em quarto de hora. */
    @Test
    void seOResultadoNaoSeConsegueGravarValeNaMesmaENaoSeRepete() {
        verificacoes.verSeEAltura();
        var cheio = new AtomicInteger(1);
        var integridade = new DeFaz();
        var semDisco = outras(integridade, new SemDisco(() -> cheio.get() == 1, false), NUNCA);
        semDisco.start();
        try {
            relogio.agora = Instant.parse("2027-01-19T09:00:00Z"); // quatro dias depois
            semDisco.verSeEAltura();
            semDisco.verSeEAltura();
            assertThat(integridade.vezes).hasValue(1);
            assertThat(semDisco.ultima().feitaEm()).isEqualTo(relogio.agora);
            cheio.set(0);
            relogio.agora = Instant.parse("2027-01-23T09:00:00Z");
            semDisco.verSeEAltura();
            assertThat(feitaEmNoDisco()).as("com espaço volta a ficar no disco").isEqualTo("2027-01-23T09:00:00Z");
        } finally {
            relogio.agora = INICIO;
            semDisco.stop();
        }
    }

    /** O servidor que arranca a seguir só tem o disco: mais vale não saber, e verificar outra vez, do que dar por boa a da véspera. */
    @Test
    void oResultadoDaVesperaNaoVoltaSeODeHojeNaoSeGravou() {
        verificacoes.verSeEAltura();
        var semDisco = outras(new DeFaz(), new SemDisco(() -> true, true), NUNCA);
        semDisco.start();
        semDisco.verificar();
        assertThat(semDisco.ultima().resultado().verificadas()).as("até parar, sabe-se").isEqualTo(1);
        semDisco.stop();
        assertThat(outras(new DeFaz(), ficheiros, NUNCA).ultima()).isEqualTo(Verificacoes.Ultima.NENHUMA);
    }

    /** Num disco que também não deixa apagar não há nada a fazer, mas quem pediu a verificação tem a resposta. */
    @Test
    void seTambemNaoSeConsegueApagarQuemPediuTemAResposta() {
        verificacoes.verSeEAltura();
        var semDisco = outras(new DeFaz(), new SemDisco(() -> true, false), NUNCA);
        semDisco.start();
        try {
            assertThat(semDisco.verificar().verificadas()).isEqualTo(1);
            assertThat(semDisco.ultima().resultado().verificadas()).isEqualTo(1);
        } finally {
            semDisco.stop();
        }
    }

    /** O disco aceitava-o: o que se sabia ontem continua a ser verdade. */
    @Test
    void umaFalhaDaBaseNaoApagaOResultadoAnterior() {
        verificacoes.verSeEAltura();
        var semBase = new Verificacoes(DSL.using(new NoConnectionProvider(), SQLDialect.POSTGRES), relogio, new DeFaz(), ficheiros, NUNCA);
        semBase.start();
        try {
            semBase.verificar();
        } finally {
            semBase.stop();
        }
        assertThat(feitaEmNoDisco()).isEqualTo(INICIO.toString());
    }

    /** Parar o servidor interrompe a gravação. Não é o disco a recusá-la. */
    @Test
    void pararAMeioDaGravacaoNaoApagaOResultadoAnterior() throws Exception {
        verificacoes.verSeEAltura();
        relogio.agora = Instant.parse("2027-01-19T09:00:00Z"); // quatro dias depois
        var parada = new CountDownLatch(1);
        var qual = new AtomicReference<Verificacoes>();
        var cortada = outras(new DeFaz(), new SemDisco(() -> {
            qual.get().stop();
            parada.countDown();
            return false;
        }, true), Duration.ofMillis(60));
        qual.set(cortada);
        try {
            cortada.start();
            assertThat(parada.await(10, TimeUnit.SECONDS)).isTrue();
            synchronized (cortada) { // só se entra depois de acabar de guardar
                assertThat(feitaEmNoDisco()).isEqualTo(INICIO.toString());
            }
        } finally {
            relogio.agora = INICIO;
        }
    }

    private String feitaEmNoDisco() {
        return tools.jackson.databind.json.JsonMapper.shared().readTree(ficheiros.ler(Verificacoes.FICHEIRO).orElseThrow()).get("ultima").get("feitaEm").asString();
    }

    @Test
    void enquantoVerificaEmiteSe() throws Exception {
        verificacoes.verSeEAltura();
        try (var fio = Executors.newFixedThreadPool(2)) {
            bd.transaction(t -> {
                t.dsl().execute("LOCK TABLE nota_debito_cancelamento"); // só a verificação lá vai, e fica a meio
                var aMeio = fio.submit(() -> pedir("GET", "/faturas/integridade", admin, null).estado());
                for (int i = 0; t.dsl().fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND relation = 'nota_debito_cancelamento'::regclass")) == 0; i++) {
                    assertThat(i).as("a verificação não chegou lá").isLessThan(500);
                    Thread.sleep(20);
                }
                assertThat(fio.submit(() -> emitir(fatura()).estado()).get(10, TimeUnit.SECONDS)).isEqualTo(201);
                assertThat(aMeio.isDone()).isFalse();
            });
        }
    }

    private void adulterar(String sql) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            assertThat(t.dsl().execute(sql)).isPositive();
        });
    }
}
