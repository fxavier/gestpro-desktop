package mz.gestpro.licenciamento;

import mz.gestpro.nucleo.Pacote;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ConfiguracaoDoLicenciamento {
    @Bean
    ChavesDeLicenca chavesDeLicenca(Pacote pacote) {
        if (pacote.deTeste()) LoggerFactory.getLogger(ConfiguracaoDoLicenciamento.class).warn("PACOTE DE TESTE: aceita Licenças de teste, e o que emite não tem valor fiscal");
        return ChavesDeLicenca.embebidas(pacote.deTeste());
    }
}
