package mz.gestpro.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class ConfiguracaoDaApi implements WebMvcConfigurer {
    private final PontoUnico pontoUnico;

    ConfiguracaoDaApi(PontoUnico pontoUnico) {
        this.pontoUnico = pontoUnico;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registo) {
        registo.addInterceptor(pontoUnico);
    }
}
