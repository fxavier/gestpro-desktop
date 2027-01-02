package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.PERIODO_FECHADO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Nada daqui é fiscal para o apuramento: com o IVA do mês apurado e o mês por fechar, as dívidas continuam a entrar nele. Hoje é 15 de Janeiro.
 * Os apuramentos inserem-se por SQL só porque ainda não há quem apure: troca-se pela operação quando ela existir.
 */
@TestPropertySource(properties = "teste.contexto=dividas-iva-apurado") // um apuramento não se apaga
class DividasComIvaApuradoTest extends CenarioDeDividas {
    private void apurar(String mes) {
        bd.execute("INSERT INTO apuramento_iva VALUES (gen_random_uuid(), ?, 1, NULL, 0, 0, 0, 0, 0, true, gen_random_uuid(), now())", mes);
    }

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
        var antiga = registada(facturaDe("2026-11-20T10:00:00Z")).texto("id");
        apurar("2026-12");
        var dezembro = "2026-12-20T10:00:00Z";
        var conta = registada(facturaDe(dezembro));
        assertThat(conta.texto("lancadaEm")).isEqualTo(dezembro);
        var pagamento = pago(conta.texto("id"), com(porBanco("116", "CHEQUE", banco), "pagoEm", dezembro)).corpo().get("pagamento");
        assertThat(periodo("?::uuid", pagamento.get("lancamento").asString())).isEqualTo("2026-12");

        // Novembro foi saltado: conta como fechado, mesmo para isto.
        var saltada = registada(facturaDe("2026-11-20T10:00:00Z"));
        assertThat(saltada.texto("lancadaEm")).isEqualTo(INICIO.toString());
        recusa(PERIODO_FECHADO, () -> pagar(antiga, com(porBanco("1", "CHEQUE", banco), "pagoEm", "2026-11-25T10:00:00Z")));

        // O cancelamento e a factura atrasada lançam hoje: é o mês de hoje que tem de os aceitar.
        apurar("2027-01");
        assertThat(registada(facturaDe("2026-11-20T10:00:00Z")).texto("lancadaEm")).isEqualTo(INICIO.toString());
        for (var id : List.of(antiga, saltada.texto("id"))) {
            feito(200, cancelar(id, "Engano"));
            assertThat(periodo("SELECT lancamento FROM conta_pagar_cancelamento WHERE conta = ?::uuid", id)).isEqualTo("2027-01");
        }
    }
}
