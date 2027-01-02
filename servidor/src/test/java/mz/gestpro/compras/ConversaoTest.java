package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Uma requisição aprovada e a cotação adjudicada dão um pedido, aos preços do vencedor. */
class ConversaoTest extends CenarioDePedidos {
    private Map<String, Object> aprovada() {
        var r = requisicao();
        criado("/compras/requisicoes", r);
        mudar(r, "submissao", null);
        return r;
    }

    private Map<String, Object> adjudicada(String fornecedor, Map<String, Object> resposta, Object... mudancas) {
        var c = enviada(List.of(fornecedor), mudancas);
        feito(200, responder(c, fornecedor, resposta));
        feito(200, adjudicar(c, fornecedor));
        return c;
    }

    private Map<String, Object> simples(String fornecedor, Object... mudancas) {
        return adjudicada(fornecedor, resposta(preco(1, "10"), preco(2, "20")), mudancas);
    }

    private static Map<String, Object> conversao(Map<String, Object> requisicao, Map<String, Object> cotacao) {
        return com(Map.of(), "id", UUID.randomUUID().toString(), "requisicao", id(requisicao), "cotacao", id(cotacao));
    }

    private R converter(Map<String, Object> conversao) {
        return pedir("POST", "/compras/pedidos/conversao", admin, conversao);
    }

    /** O cenário de paridade: 10 a 95,00 e uma linha sem produto a 50,00 dão 1000,00 e 160,00 de IVA. */
    @Test
    void asLinhasSaoDaCotacaoAosPrecosDoVencedor() {
        var produto = criarProduto();
        String vence = criarFornecedor(), perde = criarFornecedor();
        var r = aprovada();
        var c = enviada(List.of(vence, perde), "requisicao", id(r), "linhas", List.of(pedida("produto", produto, "descricao", "Cimento", "quantidade", "10"), pedida("descricao", "Descarga", "unidadeMedida", "un", "quantidade", "1")));
        feito(200, responder(c, perde, resposta(preco(1, "1"), preco(2, "1"))));
        feito(200, responder(c, vence, com(resposta(preco(2, "50"), preco(1, "95")), "condicoesPagamento", "45 dias")));
        feito(200, adjudicar(c, vence));
        assertThat(ler(r).has("pedido") || cotada(c).has("pedido")).isFalse();

        var pedido = conversao(r, c);
        var p = feito(201, converter(pedido)).corpo();
        assertThat(p).isEqualTo(lido(pedido));
        assertThat(campos(p, "fornecedor", "data", "subtotal", "desconto", "iva", "total", "condicoesPagamento", "prazoEntregaDias", "entregaPrevista", "enderecoEntrega", "observacoes", "estado"))
            .containsExactly(vence, INICIO.toString(), "1000.00", "0.00", "160.00", "1160.00", "45 dias", "7", "2027-01-22", "A definir", null, "RASCUNHO");
        assertThat(lista(p, "linhas", "produto", "descricao", "unidadeMedida", "quantidade", "precoUnitario", "desconto", "taxaIva", "total")).containsExactly(
            List.of(produto, "Cimento", "resma", "10.0000", "95.00", "0.00", "0.16", "1102.00"), Arrays.asList(null, "Descarga", "un", "1.0000", "50.00", "0.00", "0.16", "58.00"));
        assertThat(campos(p.get("requisicao"), "id", "numero")).containsExactly(id(r), ler(r).get("numero").asString());
        assertThat(campos(p.get("cotacao"), "id", "numero")).containsExactly(id(c), cotada(c).get("numero").asString());

        // Os dois documentos passam a dizer que pedido deram.
        var referencia = List.of(id(pedido), p.get("numero").asString());
        assertThat(campos(ler(r).get("pedido"), "id", "numero")).isEqualTo(referencia);
        assertThat(campos(cotada(c).get("pedido"), "id", "numero")).isEqualTo(referencia);
        assertThat(List.of(estado(ler(r)), estado(cotada(c)))).containsExactly("CONVERTIDA", "ADJUDICADA");
        assertThat(auditoria(id(r))).containsExactlyInAnyOrder("SUBMETER", "CONVERTER");

        passou(pedido, "cancelamento", Map.of("motivo", "Obra suspensa"));
        assertThat(estado(ler(r))).as("cancelar o pedido não devolve a requisição").isEqualTo("CONVERTIDA");
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> converter(conversao(r, c)));
    }

    @Test
    void semCondicoesSaoTrintaDiasEACotacaoPodeNaoTerRequisicao() {
        var r = aprovada();
        var c = simples(criarFornecedor());
        var pedido = conversao(r, c);
        assertThat(campos(feito(201, converter(pedido)).corpo(), "condicoesPagamento", "total")).containsExactly("30 dias", "58.00");
        assertThat(campos(ler(r).get("pedido"), "id")).containsExactly(id(pedido));
        var outra = aprovada();
        recusa(COTACAO_JA_CONVERTIDA, () -> converter(conversao(outra, c)));
        assertThat(estado(ler(outra))).isEqualTo("APROVADA");
    }

    @Test
    void repetirDevolveOMesmoPedido() throws Exception {
        var r = aprovada();
        var c = simples(criarFornecedor());
        var pedido = conversao(r, c);
        var iguais = aoMesmoTempo(4, i -> converter(pedido));
        assertThat(iguais).extracting(R::estado).containsOnly(201);
        assertThat(iguais).extracting(R::corpo).containsOnly(lido(pedido));

        var antes = retrato();
        assertThat(feito(201, converter(pedido)).corpo()).isEqualTo(lido(pedido));
        assertThat(retrato()).isEqualTo(antes);
        var outra = aprovada();
        var outraCotacao = simples(criarFornecedor());
        for (var mudada : List.of(com(pedido, "requisicao", id(outra)), com(pedido, "cotacao", id(outraCotacao)))) recusa(OPERACAO_JA_REGISTADA, () -> converter(mudada));
        var aMao = pedido(List.of(livre("1", "1")), "id", id(pedido));
        recusa(OPERACAO_JA_REGISTADA, () -> encomendar(aMao));
        var feitoAMao = pedido(List.of(livre("1", "1")));
        encomendado(feitoAMao);
        recusa(OPERACAO_JA_REGISTADA, () -> converter(com(conversao(outra, outraCotacao), "id", id(feitoAMao))));
    }

    /** Ids diferentes: a tranca da requisição, e a da cotação se não houver requisição em comum, deixam passar um só. */
    @Test
    void duasConversoesAoMesmoTempoDaoUmPedido() throws Exception {
        for (int vez = 0; vez < 3; vez++) {
            var r = aprovada();
            var c = simples(criarFornecedor());
            var d = simples(criarFornecedor());
            assertThat(aoMesmoTempo(2, i -> converter(conversao(r, i == 0 ? c : d)))).extracting(R::codigo).containsExactlyInAnyOrder(null, DOCUMENTO_NOUTRO_ESTADO);
            var e = simples(criarFornecedor());
            var varias = List.of(aprovada(), aprovada());
            assertThat(aoMesmoTempo(2, i -> converter(conversao(varias.get(i), e)))).extracting(R::codigo).containsExactlyInAnyOrder(null, COTACAO_JA_CONVERTIDA);
        }
    }

    @Test
    void asRecusasNaoDeixamNada() {
        var fornecedor = criarFornecedor();
        var r = aprovada();
        var c = simples(fornecedor, "requisicao", id(r));
        var outra = aprovada();
        recusa(COTACAO_DE_OUTRA_REQUISICAO, () -> converter(conversao(outra, c)));
        var rascunho = requisicao();
        criado("/compras/requisicoes", rascunho);
        recusaPeloEstado(recusa(DOCUMENTO_NOUTRO_ESTADO, () -> converter(conversao(rascunho, c))), rascunho, "RASCUNHO");
        var aberta = enviada(List.of(fornecedor));
        noutroEstado(recusa(DOCUMENTO_NOUTRO_ESTADO, () -> converter(conversao(r, aberta))), aberta, "ENVIADA");
        recusa(NAO_ENCONTRADO, () -> converter(com(conversao(r, c), "requisicao", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> converter(com(conversao(r, c), "cotacao", UUID.randomUUID())));
        for (var falta : List.of("id", "requisicao", "cotacao")) recusa(PEDIDO_INVALIDO, () -> converter(com(conversao(r, c), falta, null)));
        recusa(PEDIDO_INVALIDO, () -> converter(com(conversao(r, c), "total", "1")));
        for (var quem : List.of(entrarComo("LEITURA"), entrarComo("FINANCEIRO"))) recusa(SEM_PERMISSAO, () -> pedir("POST", "/compras/pedidos/conversao", quem, conversao(r, c)));

        feito(204, pedir("DELETE", "/fornecedores/" + fornecedor + "/activacao", admin, null));
        recusa(FORNECEDOR_INACTIVO, () -> converter(conversao(r, c)));

        // 8 999 999 999 100,00 cabe na cotação, mas já não com o IVA.
        var cara = adjudicada(criarFornecedor(), resposta(preco(1, "9999999999")), "linhas", List.of(pedida("quantidade", "900")));
        recusa(VALOR_DEMASIADO_GRANDE, () -> converter(conversao(r, cara)));
    }
}
