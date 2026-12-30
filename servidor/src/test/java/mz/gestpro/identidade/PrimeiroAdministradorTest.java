package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.ARRANQUE_JA_FEITO;
import static mz.gestpro.contratos.CodigoErro.CODIGO_ARRANQUE_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.identidade.ApoioDeIdentidade.FICHEIRO;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestpro.identidade.ApoioDeIdentidade.codigoDeArranque;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.Ficheiros;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/** Cada teste precisa de uma Instalação sem utilizadores, logo de um servidor e de uma base novos. */
@TesteDeIdentidade
@TestPropertySource(properties = "teste.contexto=instalacao-nova") // senão herdava o contexto de outra classe
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PrimeiroAdministradorTest {
    @Autowired Acesso acesso;
    @Autowired Postos postos;
    @Autowired Ficheiros ficheiros;
    @Autowired DSLContext bd;
    @Autowired ConfigurableApplicationContext contexto;

    /** O instalador espera pelo porto e mostra logo o código: tem de já lá estar. */
    @Test
    void oCodigoJaExisteQuandoOPortoAbre() {
        assertThat(contexto.getBean(AoAbrirOPorto.class).haviaCodigo).isTrue();
    }

    @TestConfiguration
    static class AoAbrirOPorto {
        @Autowired Ficheiros ficheiros;
        boolean haviaCodigo;

        @EventListener
        void aberto(WebServerInitializedEvent e) {
            haviaCodigo = ficheiros.ler(FICHEIRO).isPresent();
        }
    }

    @Test
    void oCodigoDoFicheiroCriaUmSoAdministradorEDepoisDesaparece() {
        var codigo = codigoDeArranque(ficheiros);
        assertThat(codigo).matches("[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){3}");
        assertThat(acesso.faltaAdministrador()).isTrue();

        var recuperacao = acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), " " + codigo.toLowerCase().replace("-", " "), "dona.ana", "Ana", PALAVRA_PASSE);

        assertThat(recuperacao).matches("[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){5}");
        assertThat(acesso.faltaAdministrador()).isFalse();
        assertThat(ficheiros.ler(FICHEIRO)).isEmpty();
        assertThat(accoes(bd)).containsExactly("ADMINISTRADOR_CRIADO");
        recusa(ARRANQUE_JA_FEITO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "outro", "Outro", PALAVRA_PASSE));

        assertThat(bd.fetchValue(UTILIZADOR.PALAVRA_PASSE)).startsWith("$argon2id$v=19$m=19456,t=2,p=1$").doesNotContain(PALAVRA_PASSE);
        assertThat(bd.fetchValue(CODIGO_RECUPERACAO.CODIGO)).startsWith("$argon2id$").doesNotContain(recuperacao);
    }

    /** A resposta perdeu-se depois do COMMIT: repetir não cria nada, e entra-se com a palavra-passe. */
    @Test
    void umaRespostaPerdidaNaoTrancaOAdministradorFora() {
        var codigo = codigoDeArranque(ficheiros);
        var segredo = PostosDeTeste.novoSegredo();
        for (var mau : new String[] {null, "", segredo.substring(1), segredo + "A"})
            recusa(PEDIDO_INVALIDO, () -> acesso.criarPrimeiroAdministrador(mau, codigo, "ana", "Ana", PALAVRA_PASSE));
        acesso.criarPrimeiroAdministrador(segredo, codigo, "ana", "Ana", PALAVRA_PASSE);
        recusa(ARRANQUE_JA_FEITO, () -> acesso.criarPrimeiroAdministrador(segredo, codigo, "ana", "Ana", PALAVRA_PASSE));
        assertThat(postos.contar()).isEqualTo(1);
        assertThat(acesso.entrar(postos.porSegredo(segredo).orElseThrow(), "ana", PALAVRA_PASSE).utilizador().nomeUtilizador()).isEqualTo("ana");
    }

    @Test
    void umCodigoErradoERecusadoEFicaRegistado() {
        for (var errado : new String[] {null, "", "AAAA-AAAA-AAAA-AAAA"})
            recusa(CODIGO_ARRANQUE_INVALIDO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), errado, "ana", "Ana", PALAVRA_PASSE));
        assertThat(accoes(bd)).containsExactly("ARRANQUE_RECUSADO", "ARRANQUE_RECUSADO", "ARRANQUE_RECUSADO");

        var codigo = codigoDeArranque(ficheiros);
        recusa(PEDIDO_INVALIDO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "ana", "Ana", "curta"));
        recusa(PEDIDO_INVALIDO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "Ana Maria", "Ana", PALAVRA_PASSE));
        recusa(PEDIDO_INVALIDO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "ana", " ", PALAVRA_PASSE));
        assertThat(acesso.faltaAdministrador()).isTrue();

        // Um ficheiro vazio não pode tornar-se um código vazio que abre a porta.
        ficheiros.gravar(FICHEIRO, new byte[0]);
        recusa(CODIGO_ARRANQUE_INVALIDO, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), "", "ana", "Ana", PALAVRA_PASSE));
    }

    @Test
    void duasTentativasSimultaneasCriamUmSo() throws Exception {
        var codigo = codigoDeArranque(ficheiros);
        var numero = new java.util.concurrent.atomic.AtomicInteger();
        var resultados = aoMesmoTempo(4, () -> acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "admin" + numero.incrementAndGet(), "Admin", PALAVRA_PASSE));
        assertThat(resultados).containsExactlyInAnyOrder("OK", "ARRANQUE_JA_FEITO", "ARRANQUE_JA_FEITO", "ARRANQUE_JA_FEITO");
        assertThat(bd.fetchCount(UTILIZADOR)).isEqualTo(1);
    }

    @Test
    void reiniciarMantemOCodigoEnquantoFaltaOAdministradorELimpaOQueSobrou() {
        var codigo = codigoDeArranque(ficheiros);
        reiniciar();
        assertThat(codigoDeArranque(ficheiros)).isEqualTo(codigo);

        acesso.criarPrimeiroAdministrador(PostosDeTeste.novoSegredo(), codigo, "ana", "Ana", PALAVRA_PASSE);
        // Como se o servidor tivesse caído entre gravar o administrador e apagar o ficheiro.
        ficheiros.gravar(FICHEIRO, codigo.getBytes(StandardCharsets.UTF_8));
        reiniciar();
        assertThat(ficheiros.ler(FICHEIRO)).isEmpty();
    }

    private void reiniciar() {
        contexto.getBean(CodigoDeArranque.class).afterSingletonsInstantiated();
    }
}
