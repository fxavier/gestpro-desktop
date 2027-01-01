package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "teste.contexto=conta-corrente") // atrasa o relógio
class ContaCorrenteTest extends CenarioComDinheiro {
    @Test
    void aContaCorrenteExplicaOQueSeDeve() {
        var vencida = emitida(fatura("dataVencimento", INICIO, "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100")))).texto("id");
        var outra = faturaDe116();
        var engano = recebido(outra, recebimento("16")).texto("id");
        assertThat(pedir("POST", "/recebimentos/" + engano + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        recebido(outra, recebimento("100"));
        var paga = faturaDe116();
        recebido(paga, recebimento("116"));
        var devolvida = creditada(nota(paga)).texto("id");
        liquidar(devolvida, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa));
        debitada(debito());
        pedir("POST", "/notas-debito/" + debitada(debito()).texto("id") + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"));
        creditada(nota(vencida, "linhas", List.of(aCreditar(0, "0.5")))); // 58,00 por liquidar
        pedir("POST", "/notas-credito/" + creditada(nota(vencida, "linhas", List.of(aCreditar(0, "0.25")))).texto("id") + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"));

        var c = conta(cliente);
        assertThat(campos(c, "emAberto", "vencido", "creditoUtilizado", "limiteCredito", "total")).containsExactly("248.00", "0.00", "190.00", null, "15");
        assertThat(c.get("itens").valueStream().map(m -> String.join(" ", campos(m, "tipo", "debito", "credito"))).toList()).containsExactlyInAnyOrder("FATURA 116.00 0.00", "FATURA 116.00 0.00", "FATURA 116.00 0.00",
            "RECEBIMENTO 0.00 16.00", "ANULACAO 16.00 0.00", "RECEBIMENTO 0.00 100.00", "RECEBIMENTO 0.00 116.00", "NOTA_CREDITO 0.00 116.00", "DEVOLUCAO 116.00 0.00",
            "NOTA_DEBITO 116.00 0.00", "NOTA_DEBITO 116.00 0.00", "CANCELAMENTO 0.00 116.00", "NOTA_CREDITO 0.00 58.00", "NOTA_CREDITO 0.00 29.00", "CANCELAMENTO 29.00 0.00");
        var saldo = c.get("itens").valueStream().map(m -> d(m.get("debito").asString()).subtract(d(m.get("credito").asString()))).reduce(BigDecimal::add).orElseThrow();
        assertThat(saldo).as("é o saldo da 411 deste cliente").isEqualByComparingTo("190.00");

        var pagaNoDia = emitida(fatura("cliente", criarCliente(), "dataVencimento", INICIO, "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100")))).texto("id");
        recebido(pagaNoDia, recebimento("116"));
        relogio.agora = em("2027-01-15T22:00:00Z"); // meia-noite em Maputo
        admin = entrar("admin");
        assertThat(campos(conta(cliente), "vencido")).containsExactly("116.00");
        assertThat(pedir("GET", "/faturas/" + vencida, admin, null).corpo().get("vencida").asBoolean()).isTrue();
        assertThat(pedir("GET", "/faturas/" + pagaNoDia, admin, null).corpo().get("vencida").asBoolean()).as("paga nunca vence").isFalse();
        recebido(vencida, recebimento("58"));
        assertThat(pedir("GET", "/faturas/" + vencida, admin, null).corpo().get("vencida").asBoolean()).as("ainda falta a nota").isTrue();
        assertThat(conta(criarCliente()).get("itens")).isEmpty();
        assertThat(pedir("GET", "/clientes/" + UUID.randomUUID() + "/conta-corrente", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    /** A compensação não é um segundo crédito: só o histórico a mostra, e nenhum saldo muda por isso. */
    @Test
    void oHistoricoMostraACompensacaoSemAContarSegundaVez() {
        var anulada = creditada(nota(faturaDe116())).texto("id");
        pedir("POST", "/notas-credito/" + anulada + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"));
        var fatura = faturaDe116();
        var numeroDaFatura = pedir("GET", "/faturas/" + fatura, admin, null).texto("numero");
        recebido(fatura, recebimento("66"));
        var nota = creditada(nota(fatura));
        var numero = nota.texto("numero");
        var antes = conta(cliente);
        assertThat(liquidar(nota.texto("id"), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).corpo().get("estado").asString()).isEqualTo("LIQUIDADA");

        var c = conta(cliente);
        var h = pedir("GET", "/clientes/" + cliente + "/historico", admin, null).corpo();
        var linhas = h.get("itens").valueStream().map(m -> String.join(" ", campos(m, "tipo", "numero", "debito", "credito", "valor", "fatura"))).toList();
        assertThat(linhas).filteredOn(l -> l.startsWith("COMPENSACAO")).containsExactly("COMPENSACAO " + numero + " null null 50.00 " + numeroDaFatura);
        assertThat(linhas).filteredOn(l -> l.startsWith("DEVOLUCAO")).containsExactly("DEVOLUCAO " + numero + " 66.00 0.00 null null");
        assertThat(linhas).filteredOn(l -> l.startsWith("CANCELAMENTO")).hasSize(1);
        assertThat(h.get("total").asInt()).isEqualTo(c.get("total").asInt() + 1);
        assertThat(c.get("itens").valueStream().map(m -> m.get("tipo").asString())).doesNotContain("COMPENSACAO");
        assertThat(campos(c, "creditoUtilizado")).isEqualTo(campos(antes, "creditoUtilizado"));
        assertThat(saldo(h)).isEqualByComparingTo(saldo(c));
    }

    private BigDecimal saldo(JsonNode n) {
        return n.get("itens").valueStream().filter(m -> m.has("debito")).map(m -> d(m.get("debito").asString()).subtract(d(m.get("credito").asString()))).reduce(BigDecimal::add).orElseThrow();
    }

    /** Uma nota por liquidar só abate na sua fatura: o que sobra devolve-se, não paga as outras. */
    @Test
    void oCreditoUtilizadoLimitaCadaNotaASuaFactura() {
        var a = faturaDe116();
        recebido(a, recebimento("66"));
        creditada(nota(a)); // 116,00 por liquidar sobre 50,00 em aberto
        recebido(faturaDe116(), recebimento("16"));
        assertThat(campos(conta(cliente), "emAberto", "creditoUtilizado")).containsExactly("150.00", "100.00");
    }

    private JsonNode conta(String cliente) {
        return pedir("GET", "/clientes/" + cliente + "/conta-corrente", admin, null).corpo();
    }

}
