package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** O histórico do cliente (Q-10): sai dos documentos e da auditoria, sem tabela própria. */
class HistoricoDoClienteTest extends CenarioDoPos {
    @Test
    void juntaOsDocumentosAsVendasEAsMudancasDeSituacaoDoMaisRecenteParaOMaisAntigo() {
        var cliente = cliente();
        feito(204, pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, Map.of("motivo", "Mudou de morada")));
        passa();
        feito(204, pedir("PUT", "/clientes/" + cliente + "/activacao", admin, null));
        passa();
        var fatura = feito(201, pedir("POST", "/faturas", admin, fatura(cliente))).corpo();
        passa();
        var b = balcao();
        var venda = venda(b, List.of(linha(comStock("5"), "1")), por("DINHEIRO", "116"));
        var vendida = vendida(b, com(venda, "cliente", cliente)).corpo();
        passa();
        var banco = feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121"))).texto("id");
        var recebimento = feito(201, pedir("POST", "/faturas/" + fatura.get("id").asString() + "/recebimentos", admin,
            Map.of("id", UUID.randomUUID(), "valor", "50", "recebidoEm", relogio.agora, "meio", "TRANSFERENCIA", "contaBancaria", banco))).corpo();
        passa();
        feito(200, pedir("POST", "/recebimentos/" + recebimento.get("id").asString() + "/anulacao", admin, Map.of("motivo", "Cheque devolvido")));
        passa();
        var credito = feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura.get("id").asString(), "motivo", "Artigo com defeito",
            "dataEmissao", relogio.agora, "linhas", List.of(Map.of("ordem", 0, "quantidade", "1"))))).corpo();
        passa();
        var debito = feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias",
            "dataEmissao", relogio.agora, "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16"))))).corpo();
        passa();
        feito(200, pedir("POST", "/notas-debito/" + debito.get("id").asString() + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")));

        var historico = historico(cliente, 0);
        assertThat(historico.get("total").asInt()).isEqualTo(9);
        var numeroDoRecibo = vendida.get("faturaNumero").asString();
        assertThat(historico.get("itens").valueStream().map(f -> linhaDoFacto(f, "tipo", "numero", "debito", "credito", "venda", "motivo"))).containsExactly(
            "CANCELAMENTO " + debito.get("numero").asString() + " 0.00 116.00 - -",
            "NOTA_DEBITO " + debito.get("numero").asString() + " 116.00 0.00 - -",
            "NOTA_CREDITO " + credito.get("numero").asString() + " 0.00 116.00 - -",
            "ANULACAO " + fatura.get("numero").asString() + " 50.00 0.00 - -",
            "RECEBIMENTO " + fatura.get("numero").asString() + " 0.00 50.00 - -",
            "FATURA_RECIBO " + numeroDoRecibo + " 116.00 116.00 " + vendida.get("numero").asString() + " -",
            "FATURA " + fatura.get("numero").asString() + " 232.00 0.00 - -",
            "ACTIVACAO - - - - -",
            "DESACTIVACAO - - - - Mudou de morada");
        assertThat(historico.get("itens").get(8).get("autor").asString()).isEqualTo(idDe(admin));
    }

    @Test
    void aDevolucaoNoPosApareceComAVendaMesmoComOPosDesligado() {
        var cliente = cliente();
        var b = balcao("GESTOR", "0");
        var v = vendida(b, com(venda(b, comStock("5")), "cliente", cliente)).corpo();
        passa();
        feito(201, devolver(b.quem(), v.get("id").asString(), devolucao(por("DINHEIRO", "116"))));

        var antes = historico(cliente, 0);
        assertThat(antes.get("itens").valueStream().map(f -> linhaDoFacto(f, "tipo", "venda"))).contains("NOTA_CREDITO " + v.get("numero").asString(),
            "DEVOLUCAO " + v.get("numero").asString(), "FATURA_RECIBO " + v.get("numero").asString());
        feito(204, pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null));
        try {
            assertThat(historico(cliente, 0)).isEqualTo(antes);
        } finally {
            feito(204, pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null));
        }
    }

    /** Documentos no mesmo instante: a ordem não muda entre pedidos nem perde nada entre páginas. */
    @Test
    void asPaginasNaoRepetemNemPerdemNada() {
        var cliente = cliente();
        for (int i = 0; i < 26; i++) {
            feito(204, pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null));
            feito(204, pedir("PUT", "/clientes/" + cliente + "/activacao", admin, null));
        }
        var primeira = historico(cliente, 0);
        var segunda = historico(cliente, 1);
        assertThat(primeira.get("total").asInt()).isEqualTo(52);
        assertThat(primeira.get("itens")).hasSize(50);
        assertThat(segunda.get("itens")).hasSize(2);
        assertThat(Stream.concat(primeira.get("itens").valueStream(), segunda.get("itens").valueStream()).map(f -> f.get("id").asString())).doesNotHaveDuplicates();
        assertThat(historico(cliente, 0)).isEqualTo(primeira);
    }

    @Test
    void oDeUmClienteQueNaoExisteERecusado() {
        assertThat(pedir("GET", "/clientes/" + UUID.randomUUID() + "/historico", admin, null).codigo()).isEqualTo(CodigoErro.NAO_ENCONTRADO);
    }

    private Map<String, Object> fatura(String cliente) {
        return Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", relogio.agora, "dataVencimento", relogio.agora.plus(Duration.ofDays(30)),
            "linhas", List.of(Map.of("descricao", "Serviço", "quantidade", "2", "precoUnitario", "100", "taxaIva", "0.16")));
    }

    /** Só um segundo: a base é partilhada, e mais de cinco minutos adiante as classes seguintes viam o relógio recuado. */
    private void passa() {
        relogio.agora = relogio.agora.plusSeconds(1);
    }

    private JsonNode historico(String cliente, int pagina) {
        return feito(200, pedir("GET", "/clientes/" + cliente + "/historico?pagina=" + pagina, admin, null)).corpo();
    }

    private static String linhaDoFacto(JsonNode n, String... campos) {
        return String.join(" ", Stream.of(campos).map(c -> n.has(c) ? n.get(c).asString() : "-").toArray(String[]::new));
    }
}
