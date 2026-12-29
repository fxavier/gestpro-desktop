package mz.gestpro;

import static java.util.stream.Collectors.toMap;
import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.PERMISSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;

/** As migrações deixam na base os mesmos papéis e permissões do gespro no commit 4362766. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BaseDadosTeste.class)
class PapeisEPermissoesParidadeTest {
    @Autowired DSLContext bd;

    @Test
    void asPermissoesSaoAsMesmas() {
        var esperadas = ContratosTest.recurso("/paridade/rbac-4362766.json").get("permissoes").valueStream()
            .map(p -> p.get("codigo").asString()).toList();
        assertThat(esperadas).hasSize(316);
        assertThat(bd.select(PERMISSAO.CODIGO).from(PERMISSAO).fetchInto(String.class)).containsExactlyInAnyOrderElementsOf(esperadas);
    }

    @Test
    void cadaPapelTemAsMesmasPermissoes() {
        var esperado = ContratosTest.recurso("/paridade/rbac-4362766.json").get("papeis").propertyStream()
            .collect(toMap(java.util.Map.Entry::getKey, e -> ContratosTest.textos(e.getValue())));
        var obtido = bd.selectFrom(PAPEL_PERMISSAO).fetchGroups(PAPEL_PERMISSAO.PAPEL, PAPEL_PERMISSAO.PERMISSAO)
            .entrySet().stream().collect(toMap(java.util.Map.Entry::getKey, e -> new HashSet<>(e.getValue())));
        assertThat(obtido).hasSize(5).isEqualTo(esperado);
    }
}
