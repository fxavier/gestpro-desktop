package mz.gestpro.copias;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;
import java.util.SortedMap;

/**
 * O que vai numa cópia, às claras. Não é assinado: nada do que diz chega para confiar na cópia.
 *
 * @param esquema             a última migração da base
 * @param documentos          a pasta, dentro de {@code documentos/}, com os PDF desta cópia. Nulo se não os leva
 * @param documentosEmFalta   quantos a base refere e o servidor já não tinha, ou tinha alterados. Só o número: a lista podia não caber
 * @param tamanho             o da base, em octetos, quando se copiou
 * @param contagens           linhas por tabela, no mesmo retrato da base. Nulo numa salvaguarda
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record Manifesto(int versao, String instalacao, Instant feitaEm, String programa, int esquema, String documentos, int documentosEmFalta, long tamanho,
        SortedMap<String, Ficheiro> ficheiros, Map<String, Long> contagens) {
    static final int VERSAO = 1;
    static final String NOME = "manifesto.json";

    record Ficheiro(String sha256, long tamanho) {}
}
