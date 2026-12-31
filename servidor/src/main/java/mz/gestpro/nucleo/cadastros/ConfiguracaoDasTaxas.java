package mz.gestpro.nucleo.cadastros;

import mz.gestpro.nucleo.ChavesDeTaxas;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ConfiguracaoDasTaxas {
    @Bean
    ChavesDeTaxas chavesDeTaxas() {
        return ChavesDeTaxas.embebidas();
    }
}
