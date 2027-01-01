package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** A verificação de integridade que corre sozinha, e o que fica a saber-se dela. As horas são as de Maputo, duas a mais. */
@TestPropertySource(properties = "teste.contexto=verificacoes") // adultera uma factura e mexe no ficheiro do resultado
class VerificacoesTest extends CenarioDeFaturacao {
    @Autowired Verificacoes verificacoes;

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
