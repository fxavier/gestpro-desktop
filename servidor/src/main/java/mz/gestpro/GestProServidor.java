package mz.gestpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

// Sem o utilizador por omissão do Spring: as contas são as da Instalação.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class GestProServidor {
    public static void main(String[] args) {
        if (args.length > 0 && Ferramenta.COMANDOS.contains(args[0])) System.exit(Ferramenta.correr(args));
        SpringApplication.run(GestProServidor.class, args);
    }
}
