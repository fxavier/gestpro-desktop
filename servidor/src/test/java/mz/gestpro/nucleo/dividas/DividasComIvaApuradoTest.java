package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.PERIODO_FECHADO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Nada daqui é fiscal para o apuramento: com o IVA do mês apurado e o mês por fechar, as dívidas continuam a entrar nele. Hoje é 15 de Janeiro.
 */
@TestPropertySource(properties = "teste.contexto=dividas-iva-apurado") // um apuramento não se apaga
class DividasComIvaApuradoTest extends CenarioDeDividas {
    private Map<String, Object> facturaDe(String dia) {
        var numero = "FT " + unico();
        return factura(numero, List.of("0.16 100 16"), "emitidaEm", dia, "documento", Map.of("numero", numero, "data", dia));
    }

    private String periodo(String sql, Object id) {
        return ler("SELECT l.periodo FROM lancamento l WHERE l.id = (" + sql + ")", id.toString()).getFirst();
    }

    @Test
    void numMesApuradoEPorFecharRegistaSePagaSeECancelaSe() {
        var banco = contaBancaria("BANCO", "121");
        apurarOMes("2026-12");
        var dezembro = "2026-12-20T10:00:00Z";
        var conta = registada(facturaDe(dezembro));
        assertThat(conta.texto("lancadaEm")).isEqualTo(dezembro);
        var pagamento = pago(conta.texto("id"), com(porBanco("116", "CHEQUE", banco), "pagoEm", dezembro)).corpo().get("pagamento");
        assertThat(periodo("?::uuid", pagamento.get("lancamento").asString())).isEqualTo("2026-12");

        // Novembro não tinha nada e foi saltado: conta como fechado, mesmo para isto.
        var saltada = registada(facturaDe("2026-11-20T10:00:00Z"));
        assertThat(saltada.texto("lancadaEm")).isEqualTo(INICIO.toString());
        recusa(PERIODO_FECHADO, () -> pagar(saltada.texto("id"), com(porBanco("1", "CHEQUE", banco), "pagoEm", "2026-11-25T10:00:00Z")));

        // O cancelamento e a factura atrasada lançam hoje, e é o mês de hoje que tem de os aceitar. Apurou-se Janeiro à meia-noite e
        // acertou-se o relógio três minutos: hoje volta a ser Janeiro, já apurado.
        irPara("2027-01-31T22:01:00Z");
        apurarOMes("2027-01");
        irPara("2027-01-31T21:58:00Z");
        var atrasada = registada(facturaDe("2026-11-20T10:00:00Z"));
        assertThat(atrasada.texto("lancadaEm")).isEqualTo("2027-01-31T21:58:00Z");
        for (var id : List.of(atrasada.texto("id"), saltada.texto("id"))) {
            feito(200, cancelar(id, "Engano"));
            assertThat(periodo("SELECT lancamento FROM conta_pagar_cancelamento WHERE conta = ?::uuid", id)).isEqualTo("2027-01");
        }
    }
}
