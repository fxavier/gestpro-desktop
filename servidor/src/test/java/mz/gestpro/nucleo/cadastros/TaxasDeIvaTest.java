package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.SESSAO_INVALIDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import mz.gestpro.CenarioDaApi; import mz.gestpro.nucleo.TaxasDeIva;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=taxas") // muda as taxas em vigor
class TaxasDeIvaTest extends CenarioDaApi {
    @Autowired TaxasDeIva taxas;
    @Autowired DSLContext bd;

    /** O que fará a migração que um dia mudar a taxa: fecha uma e abre outra. */
    @Test
    void numaMudancaDeTaxaAAntigaValeAteAoFimDoUltimoDiaEANovaDesdeOSeguinte() {
        bd.execute("UPDATE taxa_iva SET vigente_ate = '2030-06-30' WHERE taxa = 0.16");
        bd.execute("INSERT INTO taxa_iva (taxa, vigente_desde) VALUES (0.17, '2030-07-01')");
        var antiga = Set.of(new BigDecimal("0.16"));
        var nova = Set.of(new BigDecimal("0.17"));
        var ultimo = Instant.parse("2030-06-30T21:59:59Z");
        var seguinte = Instant.parse("2030-06-30T22:00:00Z");
        taxas.exigirVigentes(antiga, ultimo);
        taxas.exigirVigentes(nova, seguinte);
        assertThatThrownBy(() -> taxas.exigirVigentes(nova, ultimo)).hasMessage("TAXA_IVA_SEM_VIGENCIA");
        assertThatThrownBy(() -> taxas.exigirVigentes(antiga, seguinte)).hasMessage("TAXA_IVA_SEM_VIGENCIA");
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
