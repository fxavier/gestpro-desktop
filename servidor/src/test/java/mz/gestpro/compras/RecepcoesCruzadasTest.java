package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Duas coisas ao mesmo tempo sobre o mesmo pedido, ou sobre o mesmo stock. */
class RecepcoesCruzadasTest extends CenarioDeRecepcoes {
    @Autowired Recepcoes recepcoes;
    @Autowired Pedidos pedidos;

    private final UtilizadorAutenticado eu = new UtilizadorAutenticado(UUID.randomUUID(), "ana", "Ana", Set.of(), Set.of(), null, null, Optional.empty());

    /** A meio: recebida, mas ainda sem COMMIT. */
    private void receberSemAcabar(Map<String, Object> pedido, int linha, String quantidade) {
        var q = new BigDecimal(quantidade).setScale(4);
        recepcoes.receber(UUID.fromString(id(pedido)), new Recepcoes.Nova(UUID.randomUUID(), INICIO, UUID.fromString(armazem), null, null, List.of(new Recepcoes.Linha(linha, q, q, new BigDecimal("0.0000"), null, null))), eu);
    }

    @Test
    void duasQueJuntasPassamDoPedidoSoUmaEntra() throws Exception {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "10", "10")));
        recusadaPorExcesso(aMeioDe(() -> receberSemAcabar(p, 1, "6"), () -> receber(p, recepcao(chegou(1, "6")))));
        assertThat(saldo(produto)).isEqualTo("6.0000");
        for (int vez = 0; vez < 3; vez++) {
            var q = aCaminho(List.of(doProduto(produto, "10", "10")));
            assertThat(aoMesmoTempo(3, i -> receber(q, recepcao(chegou(1, "6"))))).extracting(R::codigo).containsExactlyInAnyOrder(null, QUANTIDADE_EXCEDIDA, QUANTIDADE_EXCEDIDA);
            assertThat(lido(q).get("recepcoes")).hasSize(1);
        }
        assertThat(saldo(produto)).isEqualTo("24.0000");
    }

    private static void recusadaPorExcesso(R r) {
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(QUANTIDADE_EXCEDIDA);
    }

    /** Cabem as duas, com o mesmo cêntimo em disputa: a segunda conta com o que a primeira já pôs em dívida. */
    @Test
    void duasQueCabemSomamOPedido() throws Exception {
        for (int vez = 0; vez < 3; vez++) {
            var p = aCaminho(List.of(livre("3", "33.33", "desconto", "0.01"), livre("3", "0.01", "taxaIva", "0.05")));
            assertThat(aoMesmoTempo(3, i -> receber(p, recepcao(chegou(1, "1"), chegou(2, "1"))))).extracting(R::estado).containsOnly(201);
            assertThat(estado(lido(p))).isEqualTo("RECEBIDO_TOTAL");
        }
    }

    @Test
    void receberECancelarOuFecharCruzados() throws Exception {
        for (int vez = 0; vez < 3; vez++) {
            var produto = criarProduto();
            var p = pedido(List.of(doProduto(produto, "10", "10")));
            encomendado(p);
            for (var m : List.of("envio", "confirmacao")) passou(p, m, null);
            assertThat(aoMesmoTempo(2, i -> i == 0 ? passar(p, "transito", null) : passar(p, "cancelamento", MOTIVO))).extracting(R::codigo).containsExactlyInAnyOrder(null, DOCUMENTO_NOUTRO_ESTADO);

            var q = aCaminho(List.of(doProduto(produto, "10", "10")));
            var r = aoMesmoTempo(2, i -> i == 0 ? receber(q, recepcao(chegou(1, "4"))) : passar(q, "cancelamento", MOTIVO));
            assertThat(r).extracting(R::codigo).as("já vinha a caminho").containsExactly(null, DOCUMENTO_NOUTRO_ESTADO);
            // Receber o resto ou dá-lo por perdido: uma das duas.
            assertThat(aoMesmoTempo(2, i -> i == 0 ? receber(q, recepcao(chegou(1, "6"))) : passar(q, "fecho-em-falta", MOTIVO))).extracting(R::codigo).containsExactlyInAnyOrder(null, DOCUMENTO_NOUTRO_ESTADO);
            var fim = lido(q);
            assertThat(saldo(produto)).isEqualTo(estado(fim).equals("RECEBIDO_TOTAL") ? "10.0000" : "4.0000");
        }
        var p = aCaminho(List.of(doProduto(criarProduto(), "10", "10")));
        recebido(p, recepcao(chegou(1, "1")));
        pedidoNoutroEstado(aMeioDe(() -> pedidos.fecharEmFalta(UUID.fromString(id(p)), "x", eu.id()), () -> receber(p, recepcao(chegou(1, "1")))), p, "FECHADO_EM_FALTA");
    }

    /** Os mesmos dois produtos, por ordens contrárias, a entrar por pedidos diferentes e a sair pelo POS. */
    @Test
    void receberEVenderOMesmoProdutoSemImpasse() throws Exception {
        String a = criarProduto(), b = criarProduto();
        feito(200, pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")));
        recebido(aCaminho(List.of(doProduto(a, "100", "10"), doProduto(b, "100", "10"))), recepcao(chegou(1, "100"), chegou(2, "100")));
        var quem = entrarComo("OPERADOR");
        var sessao = sessaoPos(quem);
        var ida = aCaminho(List.of(doProduto(a, "50", "10"), doProduto(b, "50", "10")));
        var volta = aCaminho(List.of(doProduto(b, "50", "10"), doProduto(a, "50", "10")));

        feito(201, aMeioDe(() -> receberSemAcabar(ida, 1, "1"), () -> vender(quem, sessao, b, a)));
        for (int vez = 0; vez < 4; vez++)
            assertThat(aoMesmoTempo(4, i -> i < 2 ? receber(i == 0 ? ida : volta, recepcao(chegou(1, "2"), chegou(2, "2"))) : i == 2 ? vender(quem, sessao, a, b) : vender(quem, sessao, b, a)))
                .as("nenhuma se perdeu num impasse").extracting(R::estado).containsOnly(201);
        // 100 + 1 + 4 × 4 − 1 − 4 × 2
        assertThat(List.of(saldo(a), saldo(b))).containsExactly("108.0000", "107.0000");
    }

    private R vender(String quem, String sessao, String um, String outro) {
        return pedir("POST", "/pos/vendas", quem, Map.of("id", UUID.randomUUID(), "sessaoPos", sessao, "linhas", List.of(Map.of("produto", um, "quantidade", "1"), Map.of("produto", outro, "quantidade", "1")),
            "pagamentos", List.of(Map.of("meio", "DINHEIRO", "valor", "232"))));
    }

    private String sessaoPos(String quem) {
        var terminal = criado("/terminais-pos", Map.of("codigo", "T" + unico(), "nome", "Balcão")).texto("id");
        feito(204, pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(quem))));
        feito(204, pedir("PUT", "/pos/terminais/" + terminal + "/armazem", admin, Map.of("armazem", armazem)));
        feito(201, pedir("POST", "/caixa/sessoes", quem, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", "0")));
        return feito(201, pedir("POST", "/pos/sessoes", quem, Map.of("terminal", terminal))).texto("id");
    }
}
