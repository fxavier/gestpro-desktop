package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.CODIGO_RECUPERACAO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.CONTA_BLOQUEADA;
import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.SESSAO_INVALIDA;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@TesteDeIdentidade
class PalavraPasseERecuperacaoTest {
    private static final String NOVA = "uma palavra-passe nova";

    @Autowired Acesso acesso;
    @Autowired Utilizadores utilizadores;
    @Autowired Autenticacao autenticacao;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;
    UUID admin;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
        admin = acesso.entrar(instalacao.novoPosto(), "administrador", PALAVRA_PASSE).utilizador().id();
    }

    private UUID criar(String nome, String papel) {
        return utilizadores.criar(admin, nome, "Conta", PALAVRA_PASSE, Set.of(papel)).id();
    }

    private boolean aberta(SessaoAberta sessao) {
        return autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto()).isPresent();
    }

    @Test
    void mudarAPalavraPasseTerminaAsOutrasSessoes() {
        criar("alda", "OPERADOR");
        var esta = acesso.entrar(instalacao.novoPosto(), "alda", PALAVRA_PASSE);
        var outra = acesso.entrar(instalacao.novoPosto(), "alda", PALAVRA_PASSE);

        acesso.mudarPalavraPasse(esta.utilizador().posto(), esta.testemunho(), PALAVRA_PASSE, NOVA);

        assertThat(accoes(bd)).endsWith("PALAVRA_PASSE_MUDADA");
        assertThat(aberta(esta)).isTrue();
        assertThat(aberta(outra)).isFalse();
        recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), "alda", PALAVRA_PASSE));
        acesso.entrar(instalacao.novoPosto(), "alda", NOVA);
    }

    @Test
    void errarAPalavraPasseActualContaParaOBloqueio() throws Exception {
        criar("berta", "OPERADOR");
        var sessao = acesso.entrar(instalacao.novoPosto(), "berta", PALAVRA_PASSE);
        recusa(SESSAO_INVALIDA, () -> acesso.mudarPalavraPasse(sessao.utilizador().posto(), "inventado", PALAVRA_PASSE, NOVA));
        // Uma palavra-passe nova inválida não gasta tentativas.
        for (var i = 0; i < 12; i++) recusa(PEDIDO_INVALIDO, () -> acesso.mudarPalavraPasse(sessao.utilizador().posto(), sessao.testemunho(), PALAVRA_PASSE, "curta"));

        var resultados = aoMesmoTempo(20, () -> {
            acesso.mudarPalavraPasse(sessao.utilizador().posto(), sessao.testemunho(), "palavra-passe errada", NOVA);
            return null;
        });
        assertThat(Collections.frequency(resultados, "CREDENCIAIS_INVALIDAS")).isEqualTo(10);
        assertThat(accoes(bd)).contains("MUDANCA_FALHADA", "CONTA_BLOQUEADA");
        recusa(CONTA_BLOQUEADA, () -> acesso.mudarPalavraPasse(sessao.utilizador().posto(), sessao.testemunho(), PALAVRA_PASSE, NOVA));
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar(instalacao.novoPosto(), "berta", PALAVRA_PASSE));
        assertThat(aberta(sessao)).isTrue();
    }

    @Test
    void oCodigoDeRecuperacaoRepoeOAdministradorETrocaDeCodigo() {
        criar("carlos", "ADMIN");
        var sessao = acesso.entrar(instalacao.novoPosto(), "carlos", PALAVRA_PASSE);
        for (var i = 0; i < 10; i++) recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), "carlos", "palavra-passe errada"));
        recusa(CONTA_BLOQUEADA, () -> acesso.entrar(instalacao.novoPosto(), "carlos", PALAVRA_PASSE));

        var usado = instalacao.codigoRecuperacao();
        instalacao.trocarCodigo(acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), usado.toLowerCase().replace("-", " "), "carlos", NOVA).codigoRecuperacao());

        assertThat(instalacao.codigoRecuperacao()).matches("[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){5}").isNotEqualTo(usado);
        assertThat(accoes(bd)).endsWith("ACESSO_RECUPERADO");
        assertThat(aberta(sessao)).isFalse();
        acesso.entrar(instalacao.novoPosto(), "carlos", NOVA);
        recusa(CODIGO_RECUPERACAO_INVALIDO, () -> acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), usado, "carlos", PALAVRA_PASSE));
        instalacao.trocarCodigo(acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), instalacao.codigoRecuperacao(), "carlos", PALAVRA_PASSE).codigoRecuperacao());
    }

    @Test
    void oCodigoSoServeParaAdministradoresActivos() {
        criar("dina", "GESTOR");
        var inactivo = criar("elsa", "ADMIN");
        utilizadores.desactivar(admin, inactivo);
        for (var nome : new String[] {"dina", "elsa", "ninguem", null}) {
            recusa(NAO_ENCONTRADO, () -> acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), instalacao.codigoRecuperacao(), nome, NOVA));
            assertThat(accoes(bd)).endsWith("RECUPERACAO_FALHADA");
        }
        acesso.entrar(instalacao.novoPosto(), "dina", PALAVRA_PASSE);
        for (var errado : new String[] {null, "", "AAAA-AAAA-AAAA-AAAA-AAAA-AAAA"}) {
            recusa(CODIGO_RECUPERACAO_INVALIDO, () -> acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), errado, "administrador", NOVA));
            assertThat(accoes(bd)).endsWith("RECUPERACAO_FALHADA");
        }
        recusa(PEDIDO_INVALIDO, () -> acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), instalacao.codigoRecuperacao(), "administrador", "curta"));
        // Nada disto gastou o código.
        instalacao.trocarCodigo(acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), instalacao.codigoRecuperacao(), "administrador", PALAVRA_PASSE).codigoRecuperacao());
    }

    @Test
    void oMesmoCodigoSoServeUmaVezMesmoEmSimultaneo() throws Exception {
        var codigo = instalacao.codigoRecuperacao();
        var resultados = aoMesmoTempo(4, () -> {
            instalacao.trocarCodigo(acesso.recuperarAdministrador(PostosDeTeste.novoSegredo(), codigo, "administrador", PALAVRA_PASSE).codigoRecuperacao());
            return null;
        });
        assertThat(Collections.frequency(resultados, "OK")).isEqualTo(1);
        assertThat(Collections.frequency(resultados, "CODIGO_RECUPERACAO_INVALIDO")).isEqualTo(3);
    }
}
