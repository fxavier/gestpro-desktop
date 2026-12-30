package mz.gestpro.contratos;

import java.util.Optional;
import java.util.UUID;

/** Quem está por trás de um testemunho de sessão. Desktop: contas locais. SaaS: Keycloak. */
public interface Autenticacao {
    /** Vazio se a sessão não existe, expirou, é de outro Posto ou o utilizador foi desactivado. */
    Optional<UtilizadorAutenticado> porTestemunho(String testemunho, UUID posto);
}
