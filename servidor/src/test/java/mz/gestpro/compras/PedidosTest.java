package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** O pedido à mão: as contas, a repetição, as recusas, a edição e a lista. */
class PedidosTest extends CenarioDePedidos {
    private String isento() {
        return criado("/produtos", Map.of("sku", "P" + unico(), "nome", "Livro", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "ISENTA")).texto("id");
    }

    /** As contas do pedido P3 do cenário de paridade. */
    @Test
    void oServidorFazAsContasEDaONumero() {
        String cimento = criarProduto(), livro = isento();
        var p = pedido(List.of(doProduto(cimento, "10", "100", "desconto", "50", "observacoes", " Sacos de 50 kg "), doProduto(livro, "3", "33.33"), pedida("1", "500")), "observacoes", " Entregar de manhã ");

        var r = encomendado(p);

        assertThat(r.get("numero").asString()).matches("PC/2027/\\d{6}");
        assertThat(campos(r, "estado", "data", "fornecedor", "subtotal", "desconto", "iva", "total")).containsExactly("RASCUNHO", INICIO.toString(), (String) p.get("fornecedor"), "1599.99", "50.00", "232.00", "1781.99");
        assertThat(campos(r, "condicoesPagamento", "prazoEntregaDias", "entregaPrevista", "enderecoEntrega", "observacoes", "criadoEm"))
            .containsExactly("30 dias", "10", "2027-01-25", "Av. 24 de Julho, 100", "Entregar de manhã", INICIO.toString());
        assertThat(r.get("fornecedorNome").asString()).startsWith("Papelaria ");
        assertThat(lista(r, "linhas", "ordem", "produto", "quantidade", "precoUnitario", "desconto", "taxaIva", "total", "recebida", "emFalta", "observacoes")).containsExactly(
            Arrays.asList("1", cimento, "10.0000", "100.00", "50.00", "0.16", "1102.00", "0.0000", "10.0000", "Sacos de 50 kg"),
            Arrays.asList("2", livro, "3.0000", "33.33", "0.00", "0", "99.99", "0.0000", "3.0000", null),
            Arrays.asList("3", null, "1.0000", "500.00", "0.00", "0.16", "580.00", "0.0000", "1.0000", null));
        assertThat(r.get("niveis")).isEmpty();
        assertThat(r.get("recepcoes")).isEmpty();
        assertThat(r.has("requisicao") || r.has("cotacao") || r.has("motivoFim")).isFalse();
        assertThat(r).isEqualTo(lido(p));
    }

    /** Base e IVA arredondam-se juntos: o total pode não ser a soma das partes. */
    @Test
    void oTotalArredondaSeDeUmaVez() {
        // Quantidade, preço, desconto e taxa → subtotal, desconto, IVA e total.
        for (var caso : List.of("3 33.33 1 0.16 = 99.99 1.00 15.84 114.83", "1.25 10.17 0 0.16 = 12.71 0.00 2.03 14.75", "0.5 0.07 0 0.16 = 0.04 0.00 0.01 0.04", "4 25 100 0.16 = 100.00 100.00 0.00 0.00",
                "1 100 0 0.05 = 100.00 0.00 5.00 105.00", "0.0001 0.01 0 0 = 0.00 0.00 0.00 0.00")) {
            var c = caso.split(" ");
            var r = encomendado(pedido(List.of(pedida(c[0], c[1], "desconto", c[2], "taxaIva", c[3]))));
            assertThat(campos(r, "subtotal", "desconto", "iva", "total")).as(caso).containsExactly(c[5], c[6], c[7], c[8]);
        }
    }

    @Test
    void repetirOPedidoDevolveOMesmoSemGastarNumero() throws Exception {
        var produto = criarProduto();
        var p = pedido(List.of(doProduto(produto, "2", "10"), pedida("1", "5", "desconto", "1")), "observacoes", "Já");
        var primeiro = encomendado(pedido(List.of(pedida("1", "1"))));

        var iguais = aoMesmoTempo(4, i -> encomendar(p));
        assertThat(iguais).extracting(R::estado).containsOnly(201);
        assertThat(iguais).extracting(R::corpo).containsOnly(lido(p));
        assertThat(sequencia(lido(p))).isEqualTo(sequencia(primeiro) + 1);

        for (var outro : List.of(com(p, "fornecedor", criarFornecedor()), com(p, "data", INICIO.minusMillis(1)), com(p, "condicoesPagamento", "60 dias"), com(p, "prazoEntregaDias", 11), com(p, "entregaPrevista", "2027-01-26"),
                com(p, "enderecoEntrega", "Matola"), com(p, "observacoes", "Outra"), com(p, "linhas", List.of(doProduto(produto, "2", "10"))), com(p, "linhas", List.of(doProduto(produto, "2", "10"), pedida("1", "5", "desconto", "1", "taxaIva", "0"))),
                com(p, "linhas", List.of(doProduto(produto, "2", "10.01"), pedida("1", "5", "desconto", "1")))))
            recusa(OPERACAO_JA_REGISTADA, () -> encomendar(outro));
        feito(200, pedir("PUT", doPedido(p), admin, dadosDoPedido(p, "enderecoEntrega", "Matola")));
        recusa(OPERACAO_JA_REGISTADA, () -> encomendar(p));
        assertThat(encomendado(com(p, "enderecoEntrega", "Matola"))).isEqualTo(lido(p));
        assertThat(sequencia(encomendado(pedido(List.of(pedida("1", "1")))))).as("nada disto gastou números").isEqualTo(sequencia(primeiro) + 2);
    }

    private static int sequencia(JsonNode pedido) {
        return Integer.parseInt(pedido.get("numero").asString().substring(8));
    }

    private static Map<String, Object> dadosDoPedido(Map<String, Object> pedido, Object... mudancas) {
        var d = com(pedido);
        for (var fora : List.of("id", "fornecedor", "data", "linhas")) d.remove(fora);
        return com(d, mudancas);
    }

    @Test
    void osPedidosInvalidosNaoDeixamRasto() {
        var produto = criarProduto();
        var f = criarFornecedor();
        encomendado(pedido(List.of(pedida("1", "1")), "fornecedor", f));
        var certo = pedido(List.of(pedida("1", "1")), "fornecedor", f);
        for (var mau : List.of(com(certo, "data", "2027-01-15T22:00:00Z"), com(certo, "data", null), com(certo, "fornecedor", null), com(certo, "condicoesPagamento", " "), com(certo, "condicoesPagamento", "x".repeat(201)),
                com(certo, "prazoEntregaDias", 0), com(certo, "prazoEntregaDias", 366), com(certo, "entregaPrevista", null), com(certo, "entregaPrevista", "+999999-01-01"), com(certo, "enderecoEntrega", "x".repeat(501)),
                com(certo, "linhas", List.of()), com(certo, "linhas", Collections.nCopies(201, pedida("1", "1"))), com(certo, "total", "1"), com(certo, "requisicao", UUID.randomUUID())))
            recusa(PEDIDO_INVALIDO, () -> encomendar(mau));
        for (var ma : List.of(pedida("0", "1"), pedida("1.00001", "1"), pedida("1", "0"), pedida("1", "1.001"), pedida("1", "1", "desconto", "-1"), pedida("1", "1", "desconto", "0.001"), pedida("1", "1", "taxaIva", null),
                pedida("1", "1", "taxaIva", "1"), pedida("1", "1", "taxaIva", "16"), doProduto(produto, "1", "1", "taxaIva", "0.16", "descricao", " "), com(doProduto(produto, "1", "1"), "taxaIva", "0.16"), pedida("1", "1", "total", "1")))
            recusa(PEDIDO_INVALIDO, () -> encomendar(com(certo, "linhas", List.of(ma))));
        recusa(NAO_ENCONTRADO, () -> encomendar(com(certo, "fornecedor", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> encomendar(com(certo, "linhas", List.of(doProduto(UUID.randomUUID().toString(), "1", "1")))));
        recusa(DESCONTO_EXCEDE_A_LINHA, () -> encomendar(com(certo, "linhas", List.of(pedida("0.3333", "0.03", "desconto", "0.01")))));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> encomendar(com(certo, "linhas", List.of(pedida("1", "1", "taxaIva", "0.17")))));
        recusa(VALOR_DEMASIADO_GRANDE, () -> encomendar(com(certo, "linhas", List.of(pedida("9999999999", "999999999999", "taxaIva", "0")))));
        recusa(VALOR_DEMASIADO_GRANDE, () -> encomendar(com(certo, "linhas", List.of(pedida("10", "999999999999", "taxaIva", "0"), pedida("1", "10", "taxaIva", "0")))));
        recusa(SERIE_NAO_ENCONTRADA, () -> encomendar(com(certo, "data", "2025-12-31T12:00:00Z")));
        feito(204, pedir("DELETE", "/fornecedores/" + f + "/activacao", admin, null));
        recusa(FORNECEDOR_INACTIVO, () -> encomendar(certo));

        assertThat(encomendado(pedido(List.of(pedida("1", "1")), "data", "2027-01-15T21:59:59Z")).get("numero").asString()).startsWith("PC/2027/");
        assertThat(encomendado(pedido(List.of(pedida("1", "1")), "data", "2026-12-31T21:59:59Z")).get("numero").asString()).startsWith("PC/2026/");
        assertThat(encomendado(pedido(List.of(pedida("1", "1")), "data", "2026-12-31T22:00:00Z")).get("numero").asString()).as("já é Janeiro em Maputo").startsWith("PC/2027/");
    }

    @Test
    void soOCabecalhoDeUmRascunhoSeEdita() {
        var p = pedido(List.of(pedida("1", "1")), "observacoes", "Urgente");
        encomendado(p);
        var novo = Map.<String, Object>of("condicoesPagamento", "60 dias", "prazoEntregaDias", 365, "entregaPrevista", "2027-03-01", "enderecoEntrega", "Matola");

        var r = feito(200, pedir("PUT", doPedido(p), admin, novo)).corpo();
        assertThat(r).isEqualTo(lido(p));
        assertThat(campos(r, "condicoesPagamento", "prazoEntregaDias", "entregaPrevista", "enderecoEntrega", "observacoes", "total")).containsExactly("60 dias", "365", "2027-03-01", "Matola", null, "1.16");
        feito(200, pedir("PUT", doPedido(p), admin, novo));
        assertThat(auditoria(id(p))).as("gravar o mesmo não é uma mudança").containsExactly("ALTERAR");

        for (var mau : List.of(com(novo, "linhas", List.of(pedida("1", "1"))), com(novo, "data", INICIO), com(novo, "fornecedor", criarFornecedor()), com(novo, "prazoEntregaDias", 0), com(novo, "enderecoEntrega", "")))
            recusa(PEDIDO_INVALIDO, () -> pedir("PUT", doPedido(p), admin, mau));
        recusa(NAO_ENCONTRADO, () -> pedir("PUT", "/compras/pedidos/" + UUID.randomUUID(), admin, novo));
        assertThat(pedir("GET", "/compras/pedidos/" + UUID.randomUUID(), admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void aListaFiltraEOsIndicadoresContamTudo() {
        var antes = pedidos("").get("indicadores");
        var f = criarFornecedor();
        var nome = pedir("GET", "/fornecedores/" + f, admin, null).texto("nome");
        var primeiro = pedido(List.of(pedida("1", "100")), "fornecedor", f);
        var segundo = pedido(List.of(pedida("2", "100")), "fornecedor", f);
        var outro = pedido(List.of(pedida("1", "1")));
        for (var p : List.of(primeiro, segundo, outro)) encomendado(p);

        var lista = pedidos("?fornecedor=" + f);
        assertThat(ids(lista)).as("do mais recente para o mais antigo").containsExactly(id(segundo), id(primeiro));
        assertThat(lista.get("total").asInt()).isEqualTo(2);
        var item = lista.get("itens").get(0);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "numero", "data", "fornecedor", "fornecedorNome", "estado", "total", "entregaPrevista");
        assertThat(campos(item, "fornecedorNome", "total", "estado", "entregaPrevista")).containsExactly(nome, "232.00", "RASCUNHO", "2027-01-25");
        assertThat(ids(pedidos("?pesquisa=" + url(nome.toUpperCase())))).containsExactly(id(segundo), id(primeiro));
        assertThat(ids(pedidos("?pesquisa=" + url(lido(outro).get("numero").asString().toLowerCase())))).containsExactly(id(outro));
        assertThat(ids(pedidos("?pesquisa=" + url("%")))).as("não é um curinga").isEmpty();
        assertThat(ids(pedidos("?fornecedor=" + f + "&estado=RASCUNHO"))).hasSize(2);
        assertThat(ids(pedidos("?fornecedor=" + f + "&estado=ENVIADO"))).isEmpty();
        assertThat(ids(pedidos("?fornecedor=" + f + "&pagina=1"))).isEmpty();

        var depois = lista.get("indicadores");
        assertThat(depois.get("total").asInt()).isEqualTo(antes.get("total").asInt() + 3);
        assertThat(List.of(depois.get("emAndamento"), depois.get("recebidos"))).isEqualTo(List.of(antes.get("emAndamento"), antes.get("recebidos")));
        assertThat(new BigDecimal(depois.get("valor").asString()).subtract(new BigDecimal(antes.get("valor").asString()))).isEqualByComparingTo("349.16");
        for (var mau : List.of("?estado=PARCIAL", "?fornecedor=x", "?pagina=-1", "?pesquisa=" + "a".repeat(101))) assertThat(pedir("GET", "/compras/pedidos" + mau, admin, null).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);
    }

    private JsonNode pedidos(String filtros) {
        return feito(200, pedir("GET", "/compras/pedidos" + filtros, admin, null)).corpo();
    }

    @Test
    void criarEEditarPedemCadaUmASuaPermissao() {
        var p = pedido(List.of(pedida("1", "1")));
        encomendado(p);
        String leitura = entrarComo("LEITURA"), operador = entrarComo("OPERADOR");
        feito(200, pedir("GET", "/compras/pedidos", leitura, null));
        feito(200, pedir("GET", doPedido(p), leitura, null));
        for (var quem : List.of(leitura, operador)) {
            recusa(SEM_PERMISSAO, () -> pedir("POST", "/compras/pedidos", quem, pedido(List.of(pedida("1", "1")), "fornecedor", p.get("fornecedor"))));
            recusa(SEM_PERMISSAO, () -> pedir("PUT", doPedido(p), quem, dadosDoPedido(p)));
        }
    }
}
