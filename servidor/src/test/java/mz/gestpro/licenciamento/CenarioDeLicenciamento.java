package mz.gestpro.licenciamento;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.UsoDoModulo;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * O servidor com uma Instalação, um relógio e um emissor de teste. Cada teste recebe uma Instalação nova, e o
 * último instante visto recua por um desbloqueio assinado: nunca se escreve nas tabelas para montar o estado.
 */
@TesteDoServidor
@Import(CenarioDeLicenciamento.Pecas.class)
abstract class CenarioDeLicenciamento {
    static final Instant INICIO = Instant.parse("2027-01-15T09:00:00Z");
    static final Instant FIM = Instant.parse("2027-07-15T21:59:59Z");
    static final Duration DIA = Duration.ofDays(1);
    static final UUID AUTOR = UUID.fromString("0193f2c4-7a10-7c3e-9b1d-5f0a2e8c4d33");

    @Autowired LicencaDaInstalacao licenca;
    @Autowired ModulosDaInstalacao modulos;
    @Autowired RelogioDaInstalacao relogio;
    @Autowired Ficheiros ficheiros;
    @Autowired RelogioDeTeste agora;
    @Autowired InstalacaoMutavel instalacao;
    @Autowired Emissor emissor;
    @Autowired Set<Modulo> usados;
    private TransactionTemplate transaccao;

    @Autowired
    void transaccoes(PlatformTransactionManager gestor) {
        transaccao = new TransactionTemplate(gestor);
    }

    @BeforeEach
    void instalacaoNova() {
        instalacao.actual = instalacaoQualquer();
        ficheiros.apagar(LicencaDaInstalacao.FICHEIRO);
        usados.clear();
        agora.instante = INICIO;
        relogio.desbloquear(emissor.desbloqueio(instalacao, INICIO));
    }

    static InstalacaoDeTeste instalacaoQualquer() {
        return new InstalacaoDeTeste("GP-" + UUID.randomUUID(), Emissor.parDeChaves().getPublic().getEncoded());
    }

    String emitir(int revisao, Consumer<Map<String, Object>> alteracao) {
        return emissor.licenca(instalacao, revisao, INICIO, FIM, alteracao);
    }

    String emitir(int revisao) {
        return emitir(revisao, c -> {});
    }

    String emitirCom(int revisao, Collection<Modulo> lista) {
        return emitir(revisao, c -> c.put("modulos", lista.stream().map(Enum::name).toList()));
    }

    /** O serviço corre bem mas o COMMIT não chega a acontecer. */
    void semCommit(Runnable accao) {
        transaccao.executeWithoutResult(t -> {
            accao.run();
            t.setRollbackOnly();
        });
    }

    void emTransaccao(Runnable accao) {
        transaccao.executeWithoutResult(t -> accao.run());
    }

    static class RelogioDeTeste extends Clock {
        volatile Instant instante = INICIO;

        @Override
        public Instant instant() {
            return instante;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            throw new UnsupportedOperationException();
        }
    }

    static class InstalacaoMutavel implements IdentidadeDaInstalacao {
        volatile InstalacaoDeTeste actual = instalacaoQualquer();

        @Override
        public String id() {
            return actual.id();
        }

        @Override
        public byte[] chavePublica() {
            return actual.chavePublica();
        }
    }

    @TestConfiguration
    static class Pecas {
        @Bean
        @Primary
        RelogioDeTeste relogioDeTeste() {
            return new RelogioDeTeste();
        }

        @Bean
        @Primary
        InstalacaoMutavel instalacaoMutavel() {
            return new InstalacaoMutavel();
        }

        @Bean
        Emissor emissor() {
            return new Emissor();
        }

        @Bean
        @Primary
        ChavesDeLicenca chavesDeTeste(Emissor emissor) {
            return emissor.chaves();
        }

        @Bean
        Set<Modulo> usados() {
            return java.util.Collections.synchronizedSet(EnumSet.noneOf(Modulo.class));
        }

        @Bean
        UsoDoModulo usoDasVendas(Set<Modulo> usados) {
            return uso(Modulo.VENDAS_POS, usados);
        }

        @Bean
        UsoDoModulo usoDoRh(Set<Modulo> usados) {
            return uso(Modulo.RH, usados);
        }

        private static UsoDoModulo uso(Modulo modulo, Set<Modulo> usados) {
            return new UsoDoModulo() {
                @Override
                public Modulo modulo() {
                    return modulo;
                }

                @Override
                public boolean jaUsado() {
                    return usados.contains(modulo);
                }
            };
        }
    }
}
