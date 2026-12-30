package mz.gestpro.identidade;

import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestprobd.Tables.SESSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Os serviços dentro da transacção do ponto único, e ao lado dela. */
@TesteDeIdentidade
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ConcorrenciaTest {
    @Autowired Acesso acesso;
    @Autowired Utilizadores utilizadores;
    @Autowired PlatformTransactionManager transaccoes;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;
    TransactionTemplate pontoUnico;
    UUID admin;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
        pontoUnico = new TransactionTemplate(transaccoes);
        admin = acesso.entrar(instalacao.novoPosto(), "administrador", PALAVRA_PASSE).utilizador().id();
    }

    private UUID criar(String nome) {
        return utilizadores.criar(admin, nome, "Conta", PALAVRA_PASSE, Set.of("OPERADOR")).id();
    }

    private String entrar(String nome) {
        try {
            acesso.entrar(instalacao.novoPosto(), nome, PALAVRA_PASSE);
            return "OK";
        } catch (Recusa r) {
            return r.codigo().name();
        }
    }

    private void trancaAlheia() {
        bd.execute("SELECT pg_advisory_xact_lock(4242)");
    }

    /** A palavra-passe já foi comparada com a conta activa quando a desactivação se confirma. */
    @Test
    void entrarDuranteUmaDesactivacaoNaoDeixaSessao() {
        var id = criar("fausto");
        CompletableFuture<String> entrada = pontoUnico.execute(t -> {
            utilizadores.desactivar(admin, id);
            var aEntrar = CompletableFuture.supplyAsync(() -> entrar("fausto"));
            esperarQueAlguemFiqueATrancar();
            return aEntrar;
        });
        assertThat(entrada.orTimeout(20, TimeUnit.SECONDS).join()).isEqualTo(CodigoErro.CREDENCIAIS_INVALIDAS.name());
        assertThat(bd.fetchCount(SESSAO, SESSAO.UTILIZADOR.eq(id))).isZero();
    }

    @Test
    void qualquerQueSejaAOrdemNaoSobraSessaoDeUmaContaDesactivada() throws Exception {
        for (var volta = 0; volta < 5; volta++) {
            var atraso = Duration.ofMillis(volta * 80L); // de antes a depois do Argon2id dos outros
            var nome = "corrida" + volta;
            var id = criar(nome);
            var vez = new AtomicInteger();
            aoMesmoTempo(4, () -> {
                if (vez.getAndIncrement() == 0) {
                    Thread.sleep(atraso);
                    utilizadores.desactivar(admin, id);
                } else acesso.entrar(instalacao.novoPosto(), nome, PALAVRA_PASSE);
                return null;
            });
            assertThat(bd.fetchCount(SESSAO, SESSAO.UTILIZADOR.eq(id))).isZero();
        }
    }

    /** O ponto único tranca o limite de utilizadores antes de chamar estes serviços. */
    @Test
    void osServicosJuntamSeATransaccaoDeQuemJaTemOutraTranca() throws Exception {
        var antes = utilizadores.contar();
        var numero = new AtomicInteger();
        var resultados = aoMesmoTempo(4, () -> pontoUnico.execute(t -> {
            trancaAlheia();
            var id = criar("junta" + numero.incrementAndGet());
            utilizadores.desactivar(admin, id);
            utilizadores.activar(admin, id);
            return id;
        }));
        assertThat(resultados).isEqualTo(List.of("OK", "OK", "OK", "OK"));
        assertThat(utilizadores.contar()).isEqualTo(antes + 4);

        // O que quem chama desfaz, desfaz-se por inteiro.
        pontoUnico.executeWithoutResult(t -> {
            trancaAlheia();
            criar("desfeita");
            t.setRollbackOnly();
        });
        assertThat(utilizadores.listar()).extracting(Utilizador::nomeUtilizador).doesNotContain("desfeita");
    }

    /** Gerir contas não pode parar quem está a entrar. */
    @Test
    void entrarNaoEsperaPelaTransaccaoDeQuemGereContas() {
        criar("gloria");
        pontoUnico.executeWithoutResult(t -> {
            trancaAlheia();
            criar("helena");
            assertThat(CompletableFuture.supplyAsync(() -> entrar("gloria")).orTimeout(20, TimeUnit.SECONDS).join()).isEqualTo("OK");
        });
    }

    private void esperarQueAlguemFiqueATrancar() {
        while (!bd.fetchExists(bd.selectOne().from("pg_stat_activity").where("datname = current_database() AND wait_event_type = 'Lock'"))) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
