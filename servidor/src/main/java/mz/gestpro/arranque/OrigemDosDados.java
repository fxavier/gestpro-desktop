package mz.gestpro.arranque;

import java.sql.SQLException;
import mz.gestpro.identidade.AcessosRepostos;
import mz.gestpro.nucleo.Origem;
import mz.gestpro.nucleo.Pacote;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Um pacote de teste não abre dados verdadeiros, nem um normal dados de teste: o servidor não chega a arrancar. */
@Configuration
class OrigemDosDados {
    @Bean
    Pacote pacote() {
        return Pacote.doJar();
    }

    @Bean
    FlywayMigrationStrategy migrarOsDadosDesteTipo(Pacote pacote) {
        return flyway -> {
            try {
                Origem.migrar(flyway, pacote, AcessosRepostos::haContas);
            } catch (SQLException e) {
                throw new IllegalStateException("Não se consegue ler a base de dados.", e);
            }
        };
    }

    /**
     * Escreve a razão no fim dos registos, em poucas linhas e sem a pilha: é o que os scripts do serviço mostram quando ele não arranca
     * (docs/contratos/instalacao.md). Declarado em {@code META-INF/spring.factories}.
     */
    static class Explicacao extends AbstractFailureAnalyzer<Origem.Outra> {
        @Override
        protected FailureAnalysis analyze(Throwable falha, Origem.Outra causa) {
            return causa.dadosDeTeste
                ? new FailureAnalysis("Este é o GestPro normal, e os dados deste computador foram criados por um PACOTE DE TESTE. Não têm valor fiscal e não podem continuar como verdadeiros. Nada foi apagado.",
                    "Para continuar a experimentar, volte a instalar o pacote de teste. Para começar a usar o GestPro a sério, remova o GestPro, apague também os dados de teste e instale-o outra vez.", causa)
                : new FailureAnalysis("Este é um PACOTE DE TESTE, e os dados deste computador são verdadeiros. Um pacote de teste não os abre. Nada foi apagado.",
                    "Volte a instalar o GestPro normal: continua tudo como estava. Para experimentar o pacote de teste, use outro computador.", causa);
        }
    }
}
