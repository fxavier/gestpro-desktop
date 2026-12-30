package mz.gestpro.contratos;

import java.util.UUID;

/** Para quem guarda o id de um Posto sem ler a tabela dele. A Identidade implementa-a; o Caixa usa-a ao ligar um Terminal POS. */
public interface PostosActivos {
    boolean activo(UUID posto);
}
