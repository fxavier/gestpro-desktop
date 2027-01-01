package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.context.TestPropertySource;

/** Quem pode, e quando: pela API, em todas as operações novas. */
@TestPropertySource(properties = "teste.contexto=notas-em-leitura") // gasta a licença e atrasa o relógio
@TestMethodOrder(MethodOrderer.MethodName.class) // o que gasta a licença corre no fim
class NotasEmLeituraTest extends CenarioComDinheiro {
    private Map<String, Object> escritas() {
        var fatura = faturaDe116();
        var credito = creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.1")))).texto("id");
        var debito = debitada(debito()).texto("id");
        var recebido = recebido(fatura, recebimento("1")).texto("id");
        var pedidos = new LinkedHashMap<String, Object>();
        pedidos.put("/notas-credito", nota(fatura, "linhas", List.of(aCreditar(0, "0.1"))));
        pedidos.put("/notas-debito", debito());
        pedidos.put("/faturas/" + fatura + "/recebimentos", recebimento("1"));
        pedidos.put("/recebimentos/" + recebido + "/anulacao", Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa));
        pedidos.put("/notas-credito/" + credito + "/liquidacao", Map.of());
        pedidos.put("/notas-credito/" + credito + "/cancelamento", Map.of("motivo", "Emitida por engano"));
        pedidos.put("/notas-debito/" + debito + "/recebimentos", recebimento("116"));
        pedidos.put("/notas-debito/" + debito + "/cancelamento", Map.of("motivo", "Emitida por engano"));
        return pedidos;
    }

    private List<String> consultas() {
        var fatura = faturaDe116();
        return List.of("/faturas/" + fatura + "/recebimentos", "/notas-credito", "/notas-credito/" + creditada(nota(fatura)).texto("id"), "/notas-debito", "/notas-debito/" + debitada(debito()).texto("id"),
            "/faturacao/documentos-do-mes?mes=2027-01", "/clientes/" + cliente + "/conta-corrente");
    }

    @Test
    void aQuemSoLeRecusaAsEscritasEDeixaConsultar() {
        var leitor = entrarComo("LEITURA");
        var pedidos = escritas();
        var antes = retrato();
        pedidos.forEach((caminho, corpo) -> {
            assertThat(pedir("POST", caminho, leitor, corpo).codigo()).as(caminho).isEqualTo(SEM_PERMISSAO);
            assertThat(pedir("POST", caminho, null, corpo).codigo()).as(caminho).isEqualTo(SESSAO_INVALIDA);
        });
        assertThat(retrato()).isEqualTo(antes);
        for (var c : consultas()) {
            assertThat(pedir("GET", c, leitor, null).estado()).as(c).isEqualTo(200);
            assertThat(pedir("GET", c, null, null).codigo()).as(c).isEqualTo(SESSAO_INVALIDA);
        }
    }

    @Test
    void comOModuloDesligadoNadaResponde() {
        var pedidos = escritas();
        var consultas = consultas();
        assertThat(pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("DELETE", "/modulos/FATURACAO/ligacao", admin, null).estado()).isEqualTo(204);
        try {
            pedidos.forEach((caminho, corpo) -> assertThat(pedir("POST", caminho, admin, corpo).codigo()).as(caminho).isEqualTo(MODULO_DESLIGADO));
            for (var c : consultas) assertThat(pedir("GET", c, admin, null).codigo()).as(c).isEqualTo(MODULO_DESLIGADO);
        } finally {
            assertThat(pedir("PUT", "/modulos/FATURACAO/ligacao", admin, null).estado()).isEqualTo(204);
            assertThat(pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null).estado()).isEqualTo(204);
        }
    }

    @Test
    void emLeituraConsultaSeMasNadaSeRegista() {
        var pedidos = escritas();
        var consultas = consultas();
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        var antes = retrato();
        pedidos.forEach((caminho, corpo) -> assertThat(pedir("POST", caminho, admin, corpo).codigo()).as(caminho).isEqualTo(INSTALACAO_EM_LEITURA));
        assertThat(retrato()).isEqualTo(antes);
        for (var c : consultas) assertThat(pedir("GET", c, admin, null).estado()).as(c).isEqualTo(200);
        for (var nota : List.of(consultas.get(2), consultas.get(4))) {
            assertThat(pedirBytes(nota + "/pdf", admin).estado()).isEqualTo(200);
            var talao = pedir("POST", nota + "/impressoes", admin, Map.of("id", UUID.randomUUID(), "colunas", 42, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 3)));
            assertThat(talao.estado()).as("%s", talao.corpo()).isEqualTo(201);
            assertThat(talao.corpo().get("segundaVia").asBoolean()).as("o PDF já saiu").isTrue();
        }
    }
}
