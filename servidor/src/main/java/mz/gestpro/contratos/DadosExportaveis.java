package mz.gestpro.contratos;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * O que um módulo entrega na exportação integral: só as suas tabelas, e cada uma delas exportada ou de fora com uma razão.
 * Nunca leva palavras-passe, PIN, testemunhos, chaves, códigos nem o conteúdo da Licença, nem sequer os resumos deles.
 */
public interface DadosExportaveis {
    List<Ficheiro> ficheiros();

    /** As tabelas que não vão, com a razão que o cliente lê. */
    default Map<Table<?>, String> deFora() {
        return Map.of();
    }

    /** Os PDF guardados, lidos da mesma fotografia da base. Um de cada vez: podem ser muitos. */
    default void pdfs(DSLContext bd, Consumer<Pdf> cada) {}

    /**
     * Uma tabela inteira, com as colunas da base, menos as que dizem porque ficam de fora.
     *
     * @param nome  do ficheiro, sem extensão
     * @param aMais colunas que não estão na tabela, no início da linha
     */
    record Ficheiro(String nome, Table<?> tabela, String descricao, List<Field<?>> aMais, Map<Field<?>, String> semColunas) {
        public Ficheiro(String nome, Table<?> tabela, String descricao) {
            this(nome, tabela, descricao, List.of(), Map.of());
        }

        public Ficheiro sem(Map<Field<?>, String> colunas) {
            return new Ficheiro(nome, tabela, descricao, aMais, colunas);
        }
    }

    /**
     * @param nome    no pacote, com pasta e extensão
     * @param caminho em {@link Ficheiros}
     */
    record Pdf(String nome, String caminho, byte[] sha256) {}
}
