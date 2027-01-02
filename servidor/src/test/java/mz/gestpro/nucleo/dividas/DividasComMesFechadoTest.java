package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Hoje é 15 de Janeiro, e cada teste fecha Dezembro pela API, como quem usa. Também é aqui que a taxa muda, para não a mudar aos outros testes. */
@TestPropertySource(properties = "teste.contexto=dividas-mes-fechado")
@TestMethodOrder(MethodOrderer.MethodName.class) // o que passa a Fevereiro corre no fim: o servidor não aceita voltar a 15 de Janeiro
class DividasComMesFechadoTest extends CenarioDeDividas {
    private static final String DEZEMBRO = "2026-12-28T10:00:00Z";

    @Autowired EmissorDeTaxas emissorDeTaxas;

    @BeforeEach
    void comDezembroAberto() {
        var estado = feito(200, doMes("GET", "2026-12", null)).texto("estado");
        if (estado.equals("FECHADO")) reabrirOMes("2026-12");
        if (!estado.equals("ABERTO")) estornarOMes("2026-12");
    }

    private void fecharDezembro() {
        apurarOMes("2026-12");
        fecharOMes("2026-12");
    }

    /** O gespro recusa-a, e só entrava com uma data falsa. */
    @Test
    void umaFacturaQueChegaDepoisDoFechoGuardaASuaDataELancaHoje() {
        assertThat(registada(conta("emitidaEm", DEZEMBRO)).texto("lancadaEm")).as("antes do fecho").isEqualTo(DEZEMBRO);
        fecharDezembro();
        var pedido = factura("FT 2026/90", List.of("0.16 100 16"), "emitidaEm", DEZEMBRO, "documento", Map.of("numero", "FT 2026/90", "data", DEZEMBRO));
        var r = registada(pedido);
        assertThat(campos(r, "emitidaEm", "lancadaEm")).containsExactly(DEZEMBRO, INICIO.toString());
        assertThat(r.corpo().get("documento").get("data").asString()).isEqualTo(DEZEMBRO);
        assertThat(r.texto("numero")).as("o número é do ano da emissão").startsWith("CP/2026/");
        assertThat(ler("SELECT periodo FROM lancamento WHERE id = ?::uuid", r.texto("lancamento"))).containsExactly("2027-01");
        assertThat(registada(pedido).corpo()).as("repetir não pergunta outra vez pelo mês").isEqualTo(r.corpo());
        // Sem documento é a data de emissão que conta; com ele, a dele.
        assertThat(registada(conta("emitidaEm", DEZEMBRO)).texto("lancadaEm")).isEqualTo(INICIO.toString());
        assertThat(registada(conta("emitidaEm", DEZEMBRO, "documento", Map.of("numero", "FT 1", "data", "2027-01-02T10:00:00Z"))).texto("lancadaEm")).isEqualTo("2027-01-02T10:00:00Z");
        reabrirOMes("2026-12");
        assertThat(registada(conta("emitidaEm", DEZEMBRO)).texto("lancadaEm")).as("reaberto").isEqualTo(DEZEMBRO);
    }

    /** O estorno leva a data de hoje: o mês da conta pode já ter fechado, o de hoje não. */
    @Test
    void cancelarUmaContaDeUmMesFechadoEstornaHoje() {
        var conta = registada(conta("emitidaEm", DEZEMBRO)).texto("id");
        fecharDezembro();
        feito(200, cancelar(conta, "Engano"));
        assertThat(ler("SELECT l.periodo FROM conta_pagar_cancelamento c JOIN lancamento l ON l.id = c.lancamento WHERE c.conta = ?::uuid", conta)).containsExactly("2027-01");
    }

    /** Não há outra data que sirva: quem paga usa a de hoje. */
    @Test
    void umPagamentoNumMesFechadoRecusaSe() {
        var banco = contaBancaria("BANCO", "121");
        var conta = registada(conta("emitidaEm", DEZEMBRO)).texto("id");
        fecharDezembro();
        recusa(PERIODO_FECHADO, () -> pagar(conta, com(porBanco("100", "TRANSFERENCIA", banco), "pagoEm", DEZEMBRO)));
        pago(conta, porBanco("100", "TRANSFERENCIA", banco));
    }

    /** A taxa normal é a do dia do documento, e não uma constante: 16% até dia 9, 17% desde dia 10. */
    @Test
    void separaSeOIvaDaTaxaNormalDoDiaDoDocumento() {
        feito(200, pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(1, EmissorDeTaxas.tabela("2027-01-09", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-10", null))))));
        var antes = Map.of("numero", "FT " + unico(), "data", "2027-01-09T21:59:59Z");
        var depois = Map.of("numero", "FT " + unico(), "data", "2027-01-09T22:00:00Z");
        assertThat(registada(factura("x", List.of("0.16 100 16"), "documento", antes)).texto("iva")).isEqualTo("16.00");
        assertThat(registada(factura("x", List.of("0.17 100 17"), "documento", depois)).texto("iva")).isEqualTo("17.00");
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> registar(factura("x", List.of("0.16 100 16"), "documento", Map.of("numero", "FT " + unico(), "data", "2027-01-09T22:00:00Z"))));
    }

    /** Fechou-se Janeiro à meia-noite e acertou-se o relógio três minutos: hoje volta a ser Janeiro, e já não há data que sirva. */
    @Test
    void zComOMesDeHojeFechadoNadaEntra() {
        var banco = contaBancaria("BANCO", "121");
        var conta = registada(conta("emitidaEm", DEZEMBRO)).texto("id");
        fecharDezembro();
        irPara("2027-01-31T22:01:00Z");
        apurarOMes("2027-01");
        fecharOMes("2027-01");
        irPara("2027-01-31T21:58:00Z");
        recusa(PERIODO_FECHADO, () -> cancelar(conta, "Engano"));
        recusa(PERIODO_FECHADO, () -> registar(conta("emitidaEm", DEZEMBRO)));
        recusa(PERIODO_FECHADO, () -> registar(conta()));
        recusa(PERIODO_FECHADO, () -> pagar(conta, porBanco("1", "CHEQUE", banco)));
        irPara("2027-01-31T22:01:00Z");
        feito(200, cancelar(conta, "Engano"));
    }
}
