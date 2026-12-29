package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.CONTA_BLOQUEADA;
import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@TesteDeIdentidade
class BloqueioTest {
    private static final int LIMITE = 10;

    @Autowired Acesso acesso;
    @Autowired Utilizadores utilizadores;
    @Autowired RelogioDeTeste relogio;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;
    UUID admin;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
        admin = acesso.entrar("administrador", PALAVRA_PASSE).utilizador().id();
    }

    private void criar(String nome) {
        utilizadores.criar(admin, nome, "Conta", PALAVRA_PASSE, Set.of("OPERADOR"));
    }

    private boolean bloqueado(String nome) {
        return utilizadores.listar().stream().filter(u -> u.nomeUtilizador().equals(nome)).findFirst().orElseThrow().bloqueado();
    }

    private void falhar(String nome, int vezes) {
        for (var i = 0; i < vezes; i++) recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(nome, "palavra-passe errada"));
    }

    @Test
    void aoFimDeDezFalhasAContaBloqueiaQuinzeMinutosMesmoComAPalavraPasseCerta() {
        criar("rui");
        falhar("rui", LIMITE - 1);
        assertThat(bloqueado("rui")).isFalse();
        falhar("rui", 1);
        assertThat(bloqueado("rui")).isTrue();
        assertThat(accoes(bd)).endsWith("ENTRADA_FALHADA", "CONTA_BLOQUEADA");
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar("rui", PALAVRA_PASSE));

        relogio.avancar(Duration.ofMinutes(15).minusSeconds(1));
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar("rui", PALAVRA_PASSE));
        relogio.avancar(Duration.ofSeconds(1));
        assertThat(bloqueado("rui")).isFalse();
        // Recomeça do zero: uma falha não volta a bloquear logo.
        falhar("rui", 1);
        acesso.entrar("rui", PALAVRA_PASSE);
    }

    @Test
    void entrarApagaAsFalhasAnteriores() {
        criar("sara");
        falhar("sara", LIMITE - 1);
        acesso.entrar("sara", PALAVRA_PASSE);
        falhar("sara", LIMITE - 1);
        acesso.entrar("sara", PALAVRA_PASSE);
    }

    @Test
    void tentativasSimultaneasNaoPassamOLimite() throws Exception {
        criar("tiago");
        var resultados = aoMesmoTempo(30, () -> acesso.entrar("tiago", "palavra-passe errada"));
        assertThat(Collections.frequency(resultados, "CREDENCIAIS_INVALIDAS")).isEqualTo(LIMITE);
        assertThat(Collections.frequency(resultados, "CONTA_BLOQUEADA")).isEqualTo(30 - LIMITE);
        assertThat(accoes(bd).stream().filter("CONTA_BLOQUEADA"::equals)).isNotEmpty();
    }

    /** Se só as contas verdadeiras bloqueassem, bastava insistir num nome para saber se existe. */
    @Test
    void umNomeQueNaoExisteBloqueiaDaMesmaManeira() throws Exception {
        falhar("fantasma", LIMITE);
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar("fantasma", PALAVRA_PASSE));
        relogio.avancar(Duration.ofMinutes(15));
        falhar("fantasma", 1);
        assertThat(aoMesmoTempo(30, () -> acesso.entrar("espectro", PALAVRA_PASSE)).stream().filter("CREDENCIAIS_INVALIDAS"::equals)).hasSize(LIMITE);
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
