package mz.gestpro.identidade;

import static mz.gestprobd.Tables.REGISTO_ACESSO;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.DireitoAosModulos.Direito;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Modulo;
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

    /** Sem limites: cada teste emparelha os Postos de que precisa. Os da Licença provam-se em PostosTest. */
    @Bean
    @Primary
    DireitoAosModulos direitoSemLimites() {
        return () -> new Direito(Situacao.VALIDA, EnumSet.allOf(Modulo.class), OptionalInt.empty(), OptionalInt.empty(), OptionalInt.empty());
    }

    /** A Instalação já com o seu primeiro administrador, criado como em produção. */
    static class Instalacao {
        private volatile String codigoRecuperacao;

        private final Postos postos;
        private final UUID administrador;

        Instalacao(Acesso acesso, Postos postos, Ficheiros ficheiros) {
            this.postos = postos;
            var segredo = PostosDeTeste.novoSegredo();
            codigoRecuperacao = acesso.criarPrimeiroAdministrador(segredo, codigoDeArranque(ficheiros), "administrador", "Administrador", PALAVRA_PASSE);
            administrador = acesso.entrar(postos.porSegredo(segredo).orElseThrow(), "administrador", PALAVRA_PASSE).utilizador().id();
        }

        /** Emparelhado com um código, como em produção. Um de cada vez: um código novo anula o anterior. */
        synchronized UUID novoPosto() {
            return postos.emparelhar(PostosDeTeste.novoSegredo(), postos.gerarCodigo(administrador).codigo(), "Balcão " + UUID.randomUUID()).id();
        }

        // Por métodos: a injecção preguiçosa dá um proxy, que não tem os campos.
        String codigoRecuperacao() {
            return codigoRecuperacao;
        }

        UUID administrador() {
            return administrador;
        }

        void trocarCodigo(String novo) {
            codigoRecuperacao = novo;
        }
    }

    /** Preguiçoso: só depois de o servidor ficar pronto é que há código de arranque. */
    @Bean
    @Lazy
    Instalacao instalacaoComAdministrador(Acesso acesso, Postos postos, Ficheiros ficheiros) {
        return new Instalacao(acesso, postos, ficheiros);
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
