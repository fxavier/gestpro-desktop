package mz.gestpro.identidade;

import static mz.gestprobd.Tables.REGISTO_ACESSO;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Recusa;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jooq.DSLContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;

@TestConfiguration
class ApoioDeIdentidade {
    static final String FICHEIRO = "arranque/codigo-administrador.txt";
    static final String PALAVRA_PASSE = "palavra-passe boa";

    @Bean
    @Primary
    RelogioDeTeste relogioDeTeste() {
        return new RelogioDeTeste();
    }

    /** A Instalação já com o seu primeiro administrador, criado como em produção. */
    static class Instalacao {
        private volatile String codigoRecuperacao;

        Instalacao(Acesso acesso, Ficheiros ficheiros) {
            codigoRecuperacao = acesso.criarPrimeiroAdministrador(codigoDeArranque(ficheiros), "administrador", "Administrador", PALAVRA_PASSE);
        }

        // Por métodos: a injecção preguiçosa dá um proxy, que não tem os campos.
        String codigoRecuperacao() {
            return codigoRecuperacao;
        }

        void trocarCodigo(String novo) {
            codigoRecuperacao = novo;
        }
    }

    /** Preguiçoso: só depois de o servidor ficar pronto é que há código de arranque. */
    @Bean
    @Lazy
    Instalacao instalacaoComAdministrador(Acesso acesso, Ficheiros ficheiros) {
        return new Instalacao(acesso, ficheiros);
    }

    static String codigoDeArranque(Ficheiros ficheiros) {
        return new String(ficheiros.ler(FICHEIRO).orElseThrow(), StandardCharsets.UTF_8);
    }

    static List<String> accoes(DSLContext bd) {
        return bd.select(REGISTO_ACESSO.ACCAO).from(REGISTO_ACESSO).orderBy(REGISTO_ACESSO.ID).fetch(REGISTO_ACESSO.ACCAO);
    }

    static void recusa(CodigoErro codigo, ThrowingCallable operacao) {
        assertThatThrownBy(operacao).isInstanceOfSatisfying(Recusa.class, r -> org.assertj.core.api.Assertions.assertThat(r.codigo()).isEqualTo(codigo));
    }

    /** Corre a operação em N fios que partem juntos. Devolve o código da recusa, ou «OK». */
    static List<String> aoMesmoTempo(int fios, Callable<?> operacao) throws Exception {
        var partida = new CyclicBarrier(fios);
        try (var executor = Executors.newFixedThreadPool(fios)) {
            var futuros = IntStream.range(0, fios).mapToObj(i -> executor.submit(() -> {
                partida.await();
                try {
                    operacao.call();
                    return "OK";
                } catch (Recusa r) {
                    return r.codigo().name();
                }
            })).toList();
            var resultados = new java.util.ArrayList<String>();
            for (Future<String> f : futuros) resultados.add(f.get());
            return resultados;
        }
    }
}
