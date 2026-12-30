package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.contratos.CodigoErro.POSTO_NAO_EMPARELHADO;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static mz.gestprobd.Tables.PERMISSAO;
import static mz.gestprobd.Tables.SESSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@TesteDeIdentidade
class SessoesTest {
    @Autowired Acesso acesso;
    @Autowired Autenticacao autenticacao;
    @Autowired Postos postos;
    @Autowired RelogioDeTeste relogio;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
    }

    private SessaoAberta entrar() {
        return acesso.entrar(instalacao.novoPosto(), "administrador", PALAVRA_PASSE);
    }

    @Test
    void entrarAbreUmaSessaoQueDizQuemE() throws Exception {
        var sessao = acesso.entrar(instalacao.novoPosto(), " Administrador ", PALAVRA_PASSE);

        var quem = autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto()).orElseThrow();
        assertThat(quem).isEqualTo(sessao.utilizador());
        assertThat(quem.nomeUtilizador()).isEqualTo("administrador");
        assertThat(quem.nome()).isEqualTo("Administrador");
        assertThat(quem.papeis()).containsExactly("ADMIN");
        assertThat(quem.permissoes()).hasSize(bd.fetchCount(PERMISSAO));
        assertThat(sessao.expiraEm()).isEqualTo(relogio.instant().plus(Duration.ofHours(12)));
        assertThat(accoes(bd)).endsWith("ENTRADA");
        assertThat(sessao.toString()).doesNotContain(sessao.testemunho());

        var sha = MessageDigest.getInstance("SHA-256").digest(sessao.testemunho().getBytes(StandardCharsets.UTF_8));
        assertThat(bd.fetchValues(SESSAO.TESTEMUNHO_SHA256)).anyMatch(guardado -> Arrays.equals(guardado, sha));
        assertThat(entrar().testemunho()).isNotEqualTo(sessao.testemunho()).hasSizeGreaterThanOrEqualTo(43);
    }

    /** O ponto único já o viu activo; desactivaram-no enquanto se comparava a palavra-passe. */
    @Test
    void numPostoEntretantoDesactivadoNaoSeEntra() {
        var posto = instalacao.novoPosto();
        postos.desactivar(null, instalacao.administrador(), posto);
        recusa(POSTO_NAO_EMPARELHADO, () -> acesso.entrar(posto, "administrador", PALAVRA_PASSE));
        assertThat(bd.fetchCount(SESSAO, SESSAO.POSTO.eq(posto))).isZero();
    }

    @Test
    void credenciaisErradasNaoAbremSessao() {
        recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), "administrador", "outra palavra-passe"));
        assertThat(accoes(bd)).endsWith("ENTRADA_FALHADA");
        for (var nome : new String[] {"ninguem", "", null, "nome inválido", "zero\0"})
            recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), nome, PALAVRA_PASSE));
        for (var vazia : new String[] {"", null})
            recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), "administrador", vazia));
        assertThat(accoes(bd)).endsWith("ENTRADA_FALHADA", "ENTRADA_FALHADA");
        entrar();
    }

    @Test
    void umTestemunhoDesconhecidoNaoEDeNinguem() {
        var posto = instalacao.novoPosto();
        for (var testemunho : new String[] {null, "", "inventado"})
            assertThat(autenticacao.porTestemunho(testemunho, posto)).isEmpty();
    }

    @Test
    void sairTerminaSoEssaSessao() {
        var uma = entrar();
        var outra = entrar();
        acesso.sair(uma.testemunho());
        assertThat(accoes(bd)).endsWith("SAIDA");
        assertThat(autenticacao.porTestemunho(uma.testemunho(), uma.utilizador().posto())).isEmpty();
        assertThat(autenticacao.porTestemunho(outra.testemunho(), outra.utilizador().posto())).isPresent();

        var antes = accoes(bd).size();
        acesso.sair(uma.testemunho());
        assertThat(accoes(bd)).hasSize(antes);
    }

    @Test
    void aSessaoExpiraAoFimDeDozeHorasMesmoEmUso() {
        var sessao = entrar();
        for (var i = 0; i < 2; i++) {
            relogio.avancar(Duration.ofHours(5));
            assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isPresent();
        }
        relogio.avancar(Duration.ofHours(2).minusSeconds(1));
        assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isPresent();
        relogio.avancar(Duration.ofSeconds(1));
        assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isEmpty();
    }

    @Test
    void aSessaoExpiraAoFimDeOitoHorasSemUso() {
        var sessao = entrar();
        relogio.avancar(Duration.ofHours(8).minusSeconds(1));
        assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isPresent();

        var esquecida = entrar();
        relogio.avancar(Duration.ofHours(8));
        assertThat(autenticacao.porTestemunho(esquecida.testemunho(), esquecida.utilizador().posto())).isEmpty();
    }
}
