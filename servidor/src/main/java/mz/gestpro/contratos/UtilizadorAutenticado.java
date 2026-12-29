package mz.gestpro.contratos;

import java.util.Set;
import java.util.UUID;

/** As permissões são as dos papéis, antes de cruzadas com o estado dos módulos. */
public record UtilizadorAutenticado(UUID id, String nomeUtilizador, String nome, Set<String> papeis, Set<String> permissoes) {
    /** Atributo do pedido em que o ponto único deixa quem o fez, para os controladores de todos os módulos. */
    public static final String ATRIBUTO = "gestpro.utilizador";

    public UtilizadorAutenticado {
        papeis = Set.copyOf(papeis);
        permissoes = Set.copyOf(permissoes);
    }
}
