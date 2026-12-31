package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=faturas-em-leitura") // gasta a licença e atrasa o relógio
class FaturasEmLeituraTest extends CenarioDeFaturacao {
    @Test
    void ficaVencidaSozinhaEComORelogioRecuadoOuSemLicencaNaoSeEmiteMasOsDocumentosFicamAoAlcance() {
        var vencida = emitida(fatura("dataVencimento", em("2027-01-15T10:00:00Z"))).texto("id");
        relogio.agora = em("2027-01-15T21:59:00Z");
        admin = entrar("admin");
        assertThat(pedir("GET", "/faturas/" + vencida, admin, null).corpo().get("vencida").asBoolean()).isFalse();
        relogio.agora = em("2027-01-15T22:00:00Z"); // meia-noite em Maputo
        assertThat(pedir("GET", "/faturas/" + vencida, admin, null).corpo().get("vencida").asBoolean()).isTrue();

        var id = emitida(fatura()).texto("id");
        var semPdf = emitida(fatura()).texto("id");

        relogio.agora = INICIO.minus(Duration.ofDays(2));
        assertThat(emitir(fatura()).codigo()).isEqualTo(RELOGIO_RECUADO);
        assertThat(pedir("GET", "/faturas/" + id, admin, null).estado()).isEqualTo(200);
        assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200);

        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        assertThat(emitir(fatura()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        for (var caminho : new String[] {"/faturas", "/faturas/" + id, "/faturas/integridade"}) assertThat(pedir("GET", caminho, admin, null).estado()).as(caminho).isEqualTo(200);
        assertThat(pedirBytes("/faturas/" + semPdf + "/pdf", admin).estado()).as("um PDF que ainda não existia").isEqualTo(200);
        // Em Leitura, o cliente imprime os seus documentos: o talão, o resultado e a lista.
        var impressao = java.util.UUID.randomUUID();
        assertThat(pedir("POST", "/faturas/" + vencida + "/impressoes", admin, java.util.Map.of("id", impressao, "colunas", 42, "paginaDeCodigo", java.util.Map.of("nome", "IBM860", "numero", 3))).estado()).isEqualTo(201);
        assertThat(pedir("PUT", "/impressoes/" + impressao + "/resultado", admin, java.util.Map.of("resultado", "IMPRESSA")).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/faturas/" + vencida + "/impressoes", admin, null).corpo().get("total").asInt()).isEqualTo(1);
    }
}
