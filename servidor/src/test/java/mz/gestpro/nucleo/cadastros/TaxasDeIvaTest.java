package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.SESSAO_INVALIDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.EmissorDeTaxas;
import mz.gestpro.nucleo.TaxasDeIva;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=taxas") // muda as taxas em vigor
class TaxasDeIvaTest extends CenarioDaApi {
    @Autowired TaxasDeIva taxas;
    @Autowired EmissorDeTaxas emissorDeTaxas;

    @Test
    void numaMudancaDeTaxaAAntigaValeAteAoFimDoUltimoDiaEANovaDesdeOSeguinte() {
        var pacote = emissorDeTaxas.pacote(1, EmissorDeTaxas.tabela("2030-06-30", EmissorDeTaxas.linha("NORMAL", "0.17", "2030-07-01", null)));
        assertThat(pedir("PUT", "/taxas", admin, Map.of("ficheiro", pacote)).estado()).isEqualTo(200);
        var antiga = Set.of(new BigDecimal("0.16"));
        var nova = Set.of(new BigDecimal("0.17"));
        var ultimo = Instant.parse("2030-06-30T21:59:59Z");
        var seguinte = Instant.parse("2030-06-30T22:00:00Z");
        taxas.exigirVigentes(antiga, ultimo);
        taxas.exigirVigentes(nova, seguinte);
        assertThatThrownBy(() -> taxas.exigirVigentes(nova, ultimo)).hasMessage("TAXA_IVA_SEM_VIGENCIA");
        assertThatThrownBy(() -> taxas.exigirVigentes(antiga, seguinte)).hasMessage("TAXA_IVA_SEM_VIGENCIA");
    }

    /** Aqui e não em ImportarTaxasTest: neste contexto ninguém importa. */
    @Test
    void comOProgramaVemOPacoteZero() {
        var lidas = pedir("GET", "/taxas", admin, null).corpo();
        assertThat(lidas.get("numero").asInt()).isZero();
        assertThat(lidas.get("iva").toString()).isEqualTo("[{\"categoria\":\"ISENTA\",\"taxa\":\"0\",\"desde\":\"2023-01-01\"},"
            + "{\"categoria\":\"NORMAL\",\"taxa\":\"0.16\",\"desde\":\"2023-01-01\"},{\"categoria\":\"REDUZIDA\",\"taxa\":\"0.05\",\"desde\":\"2023-01-01\"}]");
    }

    @Test
    void listaAsQueVigoramHojeDaMaiorParaAMenorSoComASessao() {
        assertThat(pedir("GET", "/taxas-iva", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        var operador = entrarComo("OPERADOR");
        assertThat(pedir("GET", "/taxas-iva", operador, null).corpo().toString()).isEqualTo("[\"0.16\",\"0.05\",\"0\"]");

        relogio.agora = Instant.parse("2022-12-31T21:59:59Z");
        assertThat(pedir("GET", "/taxas-iva", entrar("admin"), null).corpo().toString()).isEqualTo("[]");
        relogio.agora = Instant.parse("2022-12-31T22:00:00Z");
        assertThat(pedir("GET", "/taxas-iva", entrar("admin"), null).corpo().toString()).isEqualTo("[\"0.16\",\"0.05\",\"0\"]");
    }

    @Test
    void aVigenciaContaONoDiaDeMaputoDaDataEAEscalaNaoConta() {
        var hoje = Instant.parse("2027-01-15T09:00:00Z");
        taxas.exigirVigentes(Set.of(new BigDecimal("0.160000"), new BigDecimal("0.00")), hoje);
        taxas.exigirVigentes(Set.of(), hoje);
        taxas.exigirVigentes(Set.of(new BigDecimal("0.16")), Instant.parse("2022-12-31T22:00:00Z"));
        assertThatThrownBy(() -> taxas.exigirVigentes(Set.of(new BigDecimal("0.16")), Instant.parse("2022-12-31T21:59:59.999Z")))
            .hasMessage("TAXA_IVA_SEM_VIGENCIA");
        assertThatThrownBy(() -> taxas.exigirVigentes(Set.of(new BigDecimal("0.16"), new BigDecimal("0.17")), hoje)).hasMessage("TAXA_IVA_SEM_VIGENCIA");
    }
}
