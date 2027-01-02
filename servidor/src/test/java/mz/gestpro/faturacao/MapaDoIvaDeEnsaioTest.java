package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mz.gestpro.nucleo.NaturezaDaBase;
import org.junit.jupiter.api.Test;

class MapaDoIvaDeEnsaioTest extends CenarioDePeriodos {
    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("tipo", "DEMONSTRACAO");
    }

    /** Também os totais e os avisos: uma folha de cálculo ordena-se e filtra-se, e cada linha tem de o dizer. */
    @Test
    void todasAsLinhasLevamAMarca() {
        ir("2025-12-20T10:00:00Z");
        vendido(em("2025-12-20T10:00:00Z"), "1");
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        var texto = new String(pedirBytes("/contabilidade/periodos/" + DEZEMBRO + "/iva/mapa", admin).corpo(), StandardCharsets.UTF_8);
        var linhas = new ArrayList<>(List.of(texto.split("\r\n")));
        assertThat(linhas.removeFirst()).endsWith(";divergencia;marca");
        assertThat(linhas).hasSize(8).allMatch(l -> l.endsWith(";\"" + NaturezaDaBase.MARCA + "\""))
            .anyMatch(l -> l.contains("\"44331\"")).anyMatch(l -> l.contains("Saldo do apuramento")).anyMatch(l -> l.contains("Não há custo das vendas"));
    }
}
