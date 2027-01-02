package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.TAXA_IVA_SEM_VIGENCIA;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Um pacote de taxas não se desfaz, por isso cada teste tem o seu servidor. Hoje é 15 de Janeiro. */
@TestPropertySource(properties = "teste.contexto=compras-taxas")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class TaxasDosPedidosTest extends CenarioDeRecepcoes {
    private static final String NO_DIA_14 = "2027-01-14T21:59:59Z", JA_NO_DIA_15 = "2027-01-14T22:00:00Z";

    @Autowired EmissorDeTaxas emissorDeTaxas;

    /** A NORMAL a 16% acaba a 14 de Janeiro, e a 17% começa neste dia. */
    private void dezasseteDesde(String dia) {
        feito(200, pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(1, EmissorDeTaxas.tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", dia, null))))));
    }

    private static List<List<String>> taxas(JsonNode pedido) {
        return lista(pedido, "linhas", "taxaIva");
    }

    private R converter(Map<String, Object> linha) {
        var fornecedor = criarFornecedor();
        var r = requisicao();
        criado("/compras/requisicoes", r);
        mudar(r, "submissao", null);
        var c = enviada(List.of(fornecedor), "linhas", List.of(linha));
        feito(200, responder(c, fornecedor, resposta(preco(1, "10"))));
        feito(200, adjudicar(c, fornecedor));
        var conversao = Map.of("id", UUID.randomUUID(), "requisicao", id(r), "cotacao", id(c));
        var antes = retrato();
        var feita = pedir("POST", "/compras/pedidos/conversao", admin, conversao);
        if (feita.estado() != 201) assertThat(retrato()).as("a recusa não deixa rasto").isEqualTo(antes);
        return feita;
    }

    @Test
    void aTaxaEADoDiaDoPedidoMesmoQueSeRecebaDepois() {
        var produto = criarProduto();
        dezasseteDesde("2027-01-15");
        var antigo = aCaminho(List.of(doProduto(produto, "1", "100")), "data", NO_DIA_14);
        assertThat(taxas(lido(antigo))).containsExactly(List.of("0.16"));
        assertThat(taxas(encomendado(pedido(List.of(doProduto(produto, "1", "100")), "data", JA_NO_DIA_15)))).containsExactly(List.of("0.17"));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> encomendar(pedidoDe(antigo, livre("1", "1", "taxaIva", "0.17"))));

        var r = recepcao(chegou(1, "1"));
        recebido(antigo, r);
        assertThat(porTaxa(r)).as("recebido já com a taxa nova em vigor").containsExactly("0.16 100.00 16.00");
        for (var linha : List.of(pedida(), com(pedida(), "produto", produto))) assertThat(taxas(feito(201, converter(linha)).corpo())).containsExactly(List.of("0.17"));
    }

    private static Map<String, Object> pedidoDe(Map<String, Object> outro, Map<String, Object> linha) {
        return com(outro, "id", UUID.randomUUID().toString(), "linhas", List.of(linha));
    }

    @Test
    void semTaxaNesseDiaNaoSeEncomendaNemSeConverte() {
        var produto = criarProduto();
        var livro = criado("/produtos", Map.of("sku", "P" + unico(), "nome", "Livro", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "ISENTA")).texto("id");
        dezasseteDesde("2027-02-01");
        var antigo = pedido(List.of(doProduto(produto, "1", "100")), "data", NO_DIA_14);
        assertThat(taxas(encomendado(antigo))).containsExactly(List.of("0.16"));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> encomendar(com(pedidoDe(antigo, doProduto(produto, "1", "100")), "data", JA_NO_DIA_15)));

        for (var linha : List.of(pedida(), com(pedida(), "produto", produto))) assertThat(converter(linha).codigo()).isEqualTo(TAXA_IVA_SEM_VIGENCIA);
        assertThat(taxas(feito(201, converter(com(pedida(), "produto", livro))).corpo())).as("o isento não precisa da NORMAL").containsExactly(List.of("0"));
    }
}
