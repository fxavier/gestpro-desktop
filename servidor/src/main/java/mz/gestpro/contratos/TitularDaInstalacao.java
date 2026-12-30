package mz.gestpro.contratos;

import java.util.Optional;

/** A empresa a quem a Instalação pertence. Desktop: Licença, mesmo expirada. SaaS: subscrição. Ninguém a edita na aplicação. */
public interface TitularDaInstalacao {
    Optional<Titular> titular();

    record Titular(String nome, String nuit) {}
}
