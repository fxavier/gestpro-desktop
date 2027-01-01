package mz.gestpro;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.yaml.snakeyaml.Yaml;

/** Uma operação tal como o api-v1.yaml a declara, feita ou por construir. */
public record OperacaoDoContrato(String id, String metodo, String caminho, boolean publica, boolean semPosto, boolean porPin, boolean porConstruir, String classe) {
    /** O caminho com um valor bem formado em cada parâmetro. */
    public String exemplo() {
        return caminho.replace("{codigo}", "RH").replaceAll("\\{\\w+}", UUID.randomUUID().toString());
    }

    @SuppressWarnings("unchecked")
    public static List<OperacaoDoContrato> todas() {
        try {
            Map<String, Object> yaml = new Yaml().load(Files.readString(Path.of("../docs/contratos/api-v1.yaml")));
            var todas = new ArrayList<OperacaoDoContrato>();
            ((Map<String, Map<String, Object>>) yaml.get("paths")).forEach((caminho, verbos) -> verbos.forEach((verbo, valor) -> {
                if (!Set.of("get", "post", "put", "delete").contains(verbo)) return;
                var o = (Map<String, Object>) valor;
                todas.add(new OperacaoDoContrato((String) o.get("operationId"), verbo.toUpperCase(), caminho, List.of().equals(o.get("security")),
                    o.containsKey("x-sem-posto"), o.containsKey("x-por-pin"), o.containsKey("x-por-construir"), (String) o.get("x-classe")));
            }));
            return todas;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
