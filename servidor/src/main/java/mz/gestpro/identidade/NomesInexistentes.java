package mz.gestpro.identidade;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Aplica o mesmo bloqueio aos nomes que não têm conta; de outro modo, insistir num nome diria se ele existe.
 * Fica em memória e com tamanho limitado: é um disfarce, não protege conta nenhuma.
 */
class NomesInexistentes {
    private static final int MAXIMO = 10_000;

    private final Map<String, Falhas> porNome = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Falhas> maisAntigo) {
            return size() > MAXIMO;
        }
    };

    /** Falso se o nome está bloqueado. */
    synchronized boolean contarTentativa(String nome, Instant agora) {
        var falhas = porNome.getOrDefault(nome, Falhas.NENHUMA);
        if (falhas.bloqueiam(agora)) return false;
        porNome.put(nome, falhas.comMaisUma(agora));
        return true;
    }
}
