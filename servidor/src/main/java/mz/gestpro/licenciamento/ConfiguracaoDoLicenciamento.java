package mz.gestpro.licenciamento;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ConfiguracaoDoLicenciamento {
    @Bean
    ChavesDeLicenca chavesDeLicenca() {
        return ChavesDeLicenca.embebidas();
    }
}
