package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.CONTA_BLOQUEADA;
import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static mz.gestprobd.Tables.FALHA_ENTRADA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Lazy;

@TesteDeIdentidade
class BloqueioTest {
    private static final int LIMITE = 10;

    @Autowired ApplicationContext contexto;
    @Autowired Acesso acesso;
    @Autowired PalavrasPasse palavrasPasse;
    @Autowired Utilizadores utilizadores;
    @Autowired RelogioDeTeste relogio;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;
    UUID admin;
    /** Sempre o mesmo: emparelhar um a cada tentativa estragava a comparação dos tempos. */
    UUID posto;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
        posto = instalacao.novoPosto();
        admin = acesso.entrar(posto, "administrador", PALAVRA_PASSE).utilizador().id();
    }

    private void criar(String nome) {
        utilizadores.criar(admin, nome, "Conta", PALAVRA_PASSE, Set.of("OPERADOR"));
    }

    private boolean bloqueado(String nome) {
        return utilizadores.listar().stream().filter(u -> u.nomeUtilizador().equals(nome)).findFirst().orElseThrow().bloqueado();
    }

    private void falhar(String nome, int vezes) {
        for (var i = 0; i < vezes; i++) recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(posto, nome, "palavra-passe errada"));
    }

    @Test
    void aoFimDeDezFalhasAContaBloqueiaQuinzeMinutosMesmoComAPalavraPasseCerta() {
        criar("rui");
        falhar("rui", LIMITE - 1);
        assertThat(bloqueado("rui")).isFalse();
        falhar("rui", 1);
        assertThat(bloqueado("rui")).isTrue();
        assertThat(accoes(bd)).endsWith("ENTRADA_FALHADA", "CONTA_BLOQUEADA");
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar(posto, "rui", PALAVRA_PASSE));

        relogio.avancar(Duration.ofMinutes(15).minusSeconds(1));
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar(posto, "rui", PALAVRA_PASSE));
        relogio.avancar(Duration.ofSeconds(1));
        assertThat(bloqueado("rui")).isFalse();
        // Recomeça do zero: uma falha não volta a bloquear logo.
        falhar("rui", 1);
        acesso.entrar(posto, "rui", PALAVRA_PASSE);
    }

    @Test
    void entrarApagaAsFalhasAnteriores() {
        criar("sara");
        falhar("sara", LIMITE - 1);
        acesso.entrar(posto, "sara", PALAVRA_PASSE);
        falhar("sara", LIMITE - 1);
        acesso.entrar(posto, "sara", PALAVRA_PASSE);
    }

    @Test
    void tentativasSimultaneasNaoPassamOLimite() throws Exception {
        criar("tiago");
        var resultados = aoMesmoTempo(30, () -> acesso.entrar(posto, "tiago", "palavra-passe errada"));
        assertThat(Collections.frequency(resultados, "CREDENCIAIS_INVALIDAS")).isEqualTo(LIMITE);
        assertThat(Collections.frequency(resultados, "CONTA_BLOQUEADA")).isEqualTo(30 - LIMITE);
        assertThat(accoes(bd).stream().filter("CONTA_BLOQUEADA"::equals)).isNotEmpty();
    }

    /** Reiniciar ou inundar o servidor não pode separar as contas verdadeiras das outras. */
    @Test
    void depoisDeReiniciarContasENomesInexistentesRespondemOMesmo() {
        criar("ulisses");
        for (var nome : List.of("ulisses", "miragem", "Nome Inválido")) {
            falhar(nome, LIMITE - 1);
            var reiniciado = contexto.getAutowireCapableBeanFactory().createBean(Acesso.class);
            recusa(CREDENCIAIS_INVALIDAS, () -> reiniciado.entrar(posto, nome, "palavra-passe errada"));
            recusa(CONTA_BLOQUEADA, () -> reiniciado.entrar(posto, nome, "palavra-passe errada"));
        }
    }

    @Test
    void asFalhasEsquecemSeQuinzeMinutosDepoisDaUltima() {
        criar("xenia");
        for (var nome : List.of("xenia", "sombra")) {
            falhar(nome, 1);
            relogio.avancar(Duration.ofMinutes(10));
            falhar(nome, LIMITE - 2);
            relogio.avancar(Duration.ofMinutes(15));
            falhar(nome, LIMITE - 1);
            relogio.avancar(Duration.ofMinutes(15).minusSeconds(1));
            falhar(nome, 1);
            recusa(CONTA_BLOQUEADA, () -> acesso.entrar(posto, nome, PALAVRA_PASSE));
        }
    }

    @Test
    void asFalhasEsquecidasApagamSeEONomeEscritoNaoSeGuarda() {
        for (var i = 0; i < 5; i++) falhar("passageiro" + i, 1);
        relogio.avancar(Duration.ofMinutes(15));
        falhar("ultimo", 1);
        assertThat(bd.fetchCount(FALHA_ENTRADA)).isEqualTo(1);
        assertThat(bd.fetchValue(FALHA_ENTRADA.NOME_SHA256)).hasSize(32);
    }

    /** Com os lugares do Argon2id todos ocupados recusa-se depressa, sem gastar tentativas de ninguém. */
    @Test
    void semLugarParaCompararRecusaSemContarATentativa() throws Exception {
        criar("zulmira");
        var fim = new CountDownLatch(1);
        var ocupados = new CountDownLatch(4);
        try (var executor = Executors.newFixedThreadPool(4)) {
            try {
                for (var i = 0; i < 4; i++) executor.submit(() -> palavrasPasse.comLugar(() -> {
                    ocupados.countDown();
                    try {
                        return fim.await(60, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }));
                assertThat(ocupados.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(aoMesmoTempo(LIMITE, () -> acesso.entrar(posto, "zulmira", PALAVRA_PASSE))).containsOnly("ERRO_INTERNO");
            } finally {
                fim.countDown();
            }
        }
        falhar("zulmira", LIMITE - 1);
        acesso.entrar(posto, "zulmira", PALAVRA_PASSE);
    }

    /** Se só as contas verdadeiras bloqueassem, bastava insistir num nome para saber se existe. */
    @Test
    void umNomeQueNaoExisteBloqueiaDaMesmaManeira() throws Exception {
        falhar("fantasma", LIMITE);
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar(posto, "fantasma", PALAVRA_PASSE));
        relogio.avancar(Duration.ofMinutes(15));
        falhar("fantasma", 1);
        assertThat(aoMesmoTempo(30, () -> acesso.entrar(posto, "espectro", PALAVRA_PASSE)).stream().filter("CREDENCIAIS_INVALIDAS"::equals)).hasSize(LIMITE);
    }

    @Test
    void entrarDemoraOMesmoQuerOUtilizadorExistaQuerNao() {
        criar("vera");
        falhar("vera", 2);
        falhar("inexistente", 2);
        var existe = mediana("vera");
        var naoExiste = mediana("inexistente");
        // Sem o resumo de substituição a diferença é de mais de dez vezes; a folga é para máquinas ocupadas.
        assertThat((double) naoExiste / existe).isBetween(1 / 3.0, 3.0);
    }

    private long mediana(String nome) {
        List<Long> tempos = LongStream.range(0, 7).map(i -> {
            var inicio = System.nanoTime();
            falhar(nome, 1);
            return System.nanoTime() - inicio;
        }).sorted().boxed().toList();
        return tempos.get(3);
    }
}
