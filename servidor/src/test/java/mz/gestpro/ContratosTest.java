package mz.gestpro;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O catálogo e os códigos em Java dizem o mesmo que o gespro (commit 4362766) e que o OpenAPI. */
class ContratosTest {
    @Test
    void oCatalogoDeModulosEIgualAoDoGespro() {
        record Definicao(String nome, Set<String> dependeDe, Set<String> prefixos) {}
        var esperado = new java.util.LinkedHashMap<String, Definicao>();
        for (var m : recurso("/paridade/modulos-4362766.json"))
            esperado.put(m.get("codigo").asString(), new Definicao(m.get("nome").asString(), textos(m.get("dependeDe")), textos(m.get("prefixosPermissao"))));

        var obtido = Arrays.stream(Modulo.values()).collect(toMap(Enum::name, m -> new Definicao(m.nome(),
            m.dependeDe().stream().map(Enum::name).collect(toSet()), Set.copyOf(m.prefixosPermissao()))));

        assertThat(obtido).hasSize(15).isEqualTo(esperado);
        assertThat(Arrays.stream(Modulo.values()).map(Enum::name)).containsExactlyElementsOf(esperado.keySet());
    }

    @Test
    void osCodigosDeErroEDeModuloSaoOsDoOpenApi() throws IOException {
        assertThat(Arrays.stream(CodigoErro.values()).map(Enum::name)).containsExactlyElementsOf(enumeracao("CodigoErro"));
        assertThat(Arrays.stream(Modulo.values()).map(Enum::name)).containsExactlyElementsOf(enumeracao("CodigoModulo"));
    }

    @SuppressWarnings("unchecked")
    private static List<String> enumeracao(String schema) throws IOException {
        Map<String, Object> raiz = new Yaml().load(Files.readString(Path.of("../docs/contratos/api-v1.yaml")));
        var componentes = (Map<String, Object>) raiz.get("components");
        var schemas = (Map<String, Map<String, Object>>) componentes.get("schemas");
        return (List<String>) schemas.get(schema).get("enum");
    }

    static JsonNode recurso(String caminho) {
        return JsonMapper.shared().readTree(ContratosTest.class.getResourceAsStream(caminho));
    }

    static Set<String> textos(JsonNode lista) {
        return lista.valueStream().map(JsonNode::asString).collect(toSet());
    }
}
