package mz.gestpro.arranque;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Só os cabeçalhos de protecção e nada de sessões do servlet. Quem decide se um pedido passa é o ponto único, no
 * pacote {@code api}: uma segunda lista de caminhos públicos aqui acabaria por discordar dele.
 */
@Configuration
class SegurancaHttp {
    @Bean
    SecurityFilterChain filtros(HttpSecurity http) {
        return http
            .authorizeHttpRequests(p -> p.anyRequest().permitAll())
            // Sem cookies: a sessão viaja no cabeçalho Authorization, por isso não há CSRF a defender.
            .csrf(c -> c.disable())
            // Senão o Spring Security responde ele próprio a /logout.
            .logout(l -> l.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .build();
    }
}
