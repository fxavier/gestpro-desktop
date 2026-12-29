package mz.gestpro.arranque;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** O único relógio do servidor. Ninguém chama Instant.now() sem ele, para os testes poderem andar no tempo. */
@Configuration
class Relogio {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
