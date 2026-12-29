package mz.gestpro.arranque;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/** Tudo fechado por omissão. Cada excepção está aqui, à vista. */
@Configuration
class SegurancaHttp {
    @Bean
    SecurityFilterChain filtros(HttpSecurity http) {
        return http
            .authorizeHttpRequests(p -> p.requestMatchers("/api/v1/saude").permitAll().anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            // Sem cookies: a sessão viaja no cabeçalho Authorization, por isso não há CSRF a defender.
            .csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .build();
    }
}
