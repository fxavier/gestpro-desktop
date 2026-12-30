package mz.gestpro.contratos;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * As permissões são as dos papéis, antes de cruzadas com o estado dos módulos.
 *
 * @param posto     o Posto emparelhado de onde vem o pedido, que é o da sessão
 * @param aprovador quem aprovou este pedido com o seu PIN; só numa operação aprovável
 */
public record UtilizadorAutenticado(UUID id, String nomeUtilizador, String nome, Set<String> papeis, Set<String> permissoes,
        UUID posto, Origem origem, Optional<Aprovador> aprovador) {
    /** Atributo do pedido em que o ponto único deixa quem o fez, para os controladores de todos os módulos. */
    public static final String ATRIBUTO = "gestpro.utilizador";

    /** Como se abriu a sessão. Por PIN, só passa nas operações com {@link Operacao#porPin}. */
    public enum Origem { PALAVRA_PASSE, PIN }

    public record Aprovador(UUID id, Set<String> permissoes) {
        public Aprovador {
            permissoes = Set.copyOf(permissoes);
        }
    }

    public UtilizadorAutenticado {
        papeis = Set.copyOf(papeis);
        permissoes = Set.copyOf(permissoes);
    }

    public UtilizadorAutenticado aprovadoPor(Aprovador supervisor) {
        return new UtilizadorAutenticado(id, nomeUtilizador, nome, papeis, permissoes, posto, origem, Optional.of(supervisor));
    }

    /**
     * Uma permissão que depende do pedido: basta tê-la quem o faz ou quem o aprovou. Senão, recusa com
     * APROVACAO_NECESSARIA. Só para operações aprováveis; a permissão da operação verifica-a o ponto único.
     *
     * @return quem aprovou, que o serviço grava na transacção da operação; vazio se não foi preciso
     */
    public Optional<UUID> exigir(String permissao) {
        if (permissoes.contains(permissao)) return Optional.empty();
        return Optional.of(aprovador.filter(a -> a.permissoes().contains(permissao)).map(Aprovador::id)
            .orElseThrow(() -> new Recusa(CodigoErro.APROVACAO_NECESSARIA)));
    }
}
