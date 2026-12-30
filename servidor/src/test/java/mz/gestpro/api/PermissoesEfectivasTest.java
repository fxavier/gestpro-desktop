package mz.gestpro.api;

import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.licenciamento.EstadoDoModulo;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Cada uma das 316 permissões do gespro (commit 4362766) pertence ao mesmo módulo e conta como leitura nos mesmos casos. */
class PermissoesEfectivasTest {
    private final List<JsonNode> permissoes = JsonMapper.shared()
        .readTree(getClass().getResourceAsStream("/paridade/rbac-4362766.json")).get("permissoes").valueStream().toList();

    @Test
    void cadaPermissaoPertenceAoMesmoModuloQueNoGespro() {
        var esperado = new TreeMap<String, String>();
        var obtido = new TreeMap<String, String>();
        for (var p : permissoes) {
            var codigo = p.get("codigo").asString();
            esperado.put(codigo, p.get("modulo").asString());
            obtido.put(codigo, PermissoesEfectivas.modulo(codigo).map(Enum::name).orElse("nenhum"));
        }
        assertThat(obtido).hasSize(316).isEqualTo(esperado);
    }

    @Test
    void umaPermissaoDesconhecidaNaoPertenceANenhumModulo() {
        assertThat(PermissoesEfectivas.modulo("nao:existe")).isEmpty();
        // Só contam segmentos inteiros.
        assertThat(PermissoesEfectivas.modulo("faturacaox:fatura:ver")).isEmpty();
    }

    @Test
    void emLeituraSoFicamAsPermissoesDeLeitura() {
        var emLeitura = Arrays.stream(Modulo.values()).collect(toMap(m -> m, m -> EstadoDoModulo.LEITURA));
        var esperadas = permissoes.stream().filter(p -> p.get("leitura").asBoolean()).map(p -> p.get("codigo").asString()).sorted().toList();
        assertThat(PermissoesEfectivas.calcular(permissoes.stream().map(p -> p.get("codigo").asString()).toList(), emLeitura)).isEqualTo(esperadas);
    }
}
