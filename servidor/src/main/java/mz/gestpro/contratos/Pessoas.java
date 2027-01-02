package mz.gestpro.contratos;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Quem são os utilizadores, para os outros módulos. Implementa-a a Identidade. */
public interface Pessoas {
    record Pessoa(UUID id, String nome) {}

    Map<UUID, String> nomes(Set<UUID> ids);

    /** Os activos cujo papel tem esta permissão, por nome. */
    List<Pessoa> activasCom(String permissao);
}
