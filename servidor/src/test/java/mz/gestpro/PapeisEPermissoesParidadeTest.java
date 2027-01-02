package mz.gestpro;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;
import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.PERMISSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** As migrações deixam na base os papéis e permissões do gespro no commit 4362766, mais as diferenças de docs/contratos/paridade.md. */
@TesteDoServidor
class PapeisEPermissoesParidadeTest {
    private static final String CONTINGENCIA = "faturacao:contingencia:registar";
    private static final Set<String> NOVAS = Set.of("caixa:fechar_de_outro", "caixa:configurar", "pos:configurar", CONTINGENCIA);
    private static final Map<String, Set<String>> A_MAIS = Map.of(
        "ADMIN", NOVAS, "GESTOR", NOVAS, "OPERADOR", Set.of("produtos:criar", "produtos:editar"), "FINANCEIRO", Set.of(CONTINGENCIA));

    private static final String FOLHAS = "rh:payroll:read";
    private static final Map<String, Set<String>> A_MENOS = Map.of("OPERADOR", Set.of(FOLHAS), "LEITURA", Set.of(FOLHAS));

    @Autowired DSLContext bd;

    @Test
    void asPermissoesSaoAsMesmas() {
        var esperadas = ContratosTest.recurso("/paridade/rbac-4362766.json").get("permissoes").valueStream()
            .map(p -> p.get("codigo").asString()).toList();
        assertThat(esperadas).hasSize(316);
        assertThat(bd.select(PERMISSAO.CODIGO).from(PERMISSAO).fetchInto(String.class))
            .containsExactlyInAnyOrderElementsOf(Stream.concat(esperadas.stream(), NOVAS.stream()).toList());
    }

    @Test
    void cadaPapelTemAsMesmasPermissoes() {
        var esperado = ContratosTest.recurso("/paridade/rbac-4362766.json").get("papeis").propertyStream()
            .collect(toMap(java.util.Map.Entry::getKey, e -> ContratosTest.textos(e.getValue())));
        A_MAIS.forEach((papel, permissoes) -> {
            assertThat(esperado.get(papel)).as("já não é diferença").doesNotContainAnyElementsOf(permissoes);
            esperado.merge(papel, permissoes, (a, b) -> Stream.concat(a.stream(), b.stream()).collect(toSet()));
        });
        A_MENOS.forEach((papel, permissoes) -> {
            assertThat(esperado.get(papel)).as("já não é diferença").containsAll(permissoes);
            esperado.computeIfPresent(papel, (p, todas) -> todas.stream().filter(x -> !permissoes.contains(x)).collect(toSet()));
        });
        var obtido = bd.selectFrom(PAPEL_PERMISSAO).fetchGroups(PAPEL_PERMISSAO.PAPEL, PAPEL_PERMISSAO.PERMISSAO)
            .entrySet().stream().collect(toMap(java.util.Map.Entry::getKey, e -> new HashSet<>(e.getValue())));
        assertThat(obtido).hasSize(5).isEqualTo(esperado);
    }
}
