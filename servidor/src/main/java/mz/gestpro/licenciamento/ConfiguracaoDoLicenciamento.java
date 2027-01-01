package mz.gestpro.licenciamento;

import org.slf4j.LoggerFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ConfiguracaoDoLicenciamento {
    @Bean
    ChavesDeLicenca chavesDeLicenca(BuildProperties build) {
        var deTeste = "true".equals(build.get("teste"));
        if (deTeste) LoggerFactory.getLogger(ConfiguracaoDoLicenciamento.class).warn("PACOTE DE TESTE: aceita Licenças de teste, e o que emite não tem valor fiscal");
        return ChavesDeLicenca.embebidas(deTeste);
    }
}
