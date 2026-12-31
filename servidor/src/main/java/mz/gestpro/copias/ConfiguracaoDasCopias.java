package mz.gestpro.copias;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ConfiguracaoDasCopias {
    @Bean
    ChavesDeRecuperacao chavesDeRecuperacao() {
        return ChavesDeRecuperacao.embebidas();
    }

    @Bean
    ProgramasDoPostgres programasDoPostgres(@Value("${gestpro.postgres.bin:}") String pasta) {
        return new ProgramasDoPostgres(pasta);
    }

    /** Fora das ligações do servidor: um retrato dura o tempo da cópia, e as dez que há são para os Postos. */
    @Bean
    Ligacao ligacaoDasCopias(@Value("${spring.datasource.url}") String url, @Value("${spring.datasource.username}") String utilizador,
            @Value("${spring.datasource.password}") String palavraPasse) {
        return new Ligacao(url, utilizador, palavraPasse);
    }
}
