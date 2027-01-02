package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.vendaspos.Gravacoes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** Um armazém para receber. No fim de cada teste o stock, as dívidas, os números e os lançamentos têm de bater uns com os outros. */
@Import(Gravacoes.class)
abstract class CenarioDeRecepcoes extends CenarioDePedidos {
    static final Map<String, Object> MOTIVO = Map.of("motivo", "O fornecedor deixou de produzir");

    @Autowired Gravacoes gravacoes;
    String armazem;

    @BeforeEach
    void umArmazem() {
        gravacoes.parar();
        armazem = criarArmazem();
    }

    String criarArmazem() {
        return criado("/armazens", Map.of("codigo", "A" + unico(), "nome", "Depósito")).texto("id");
    }

    @AfterEach
    void asContasBatem() {
        gravacoes.parar();
        assertThat(bd.fetch("""
            SELECT * FROM saldo_stock s FULL JOIN (
                SELECT produto, armazem, sum(CASE WHEN tipo LIKE '%ENTRADA' THEN quantidade ELSE -quantidade END) AS soma FROM movimento_stock GROUP BY produto, armazem
            ) m USING (produto, armazem) WHERE coalesce(s.saldo, -1) <> coalesce(m.soma, 0)""")).as("stock = soma dos movimentos").isEmpty();
        assertThat(bd.fetch("""
            SELECT s.prefixo, s.ano FROM serie_documento s WHERE s.proximo_numero - 1 <> CASE s.tipo WHEN 'PEDIDO_COMPRA' THEN (SELECT count(*) FROM pedido_compra WHERE serie = s.id)
                WHEN 'CONTA_PAGAR' THEN (SELECT count(*) FROM conta_pagar WHERE serie = s.id) ELSE s.proximo_numero - 1 END""")).as("números sem buracos").isEmpty();
        assertThat(bd.fetch("""
            SELECT c.numero FROM conta_pagar c JOIN lancamento l ON l.id = c.lancamento JOIN conta_pagar_iva i ON i.conta = c.id WHERE c.origem_tipo = 'RecebimentoCompra'
            GROUP BY c.id, l.id HAVING sum(i.base) + sum(i.iva) <> c.valor OR sum(i.iva) <> coalesce(c.iva, 0) OR l.valor_total <> c.valor OR l.data <> c.data_emissao OR min(i.base) < 0""")).as("dívida = linhas por taxa = lançamento").isEmpty();
        assertThat(bd.fetch("""
            SELECT p.numero FROM pedido_compra p WHERE p.estado = 'RECEBIDO_TOTAL' AND p.subtotal - p.desconto + p.iva <>
                (SELECT coalesce(sum(c.valor), 0) FROM conta_pagar c JOIN recepcao_compra r ON r.id = c.origem_id WHERE r.pedido = p.id)""")).as("as dívidas somam o pedido").isEmpty();
        assertThat(bd.fetch("SELECT diario, periodo FROM lancamento GROUP BY diario, periodo HAVING max(numero) <> count(*)")).as("diários sem buracos").isEmpty();
    }

    /** Já expedido pelo fornecedor: pode receber-se. */
    Map<String, Object> aCaminho(List<?> linhas, Object... mudancas) {
        var p = pedido(linhas, mudancas);
        encomendado(p);
        expedir(p);
        return p;
    }

    void expedir(Map<String, Object> pedido) {
        for (var m : List.of("envio", "confirmacao", "transito")) feito(200, passar(pedido, m, null));
    }

    static Map<String, Object> chegou(int linha, String aceite) {
        return Map.of("pedidoLinha", linha, "recebida", aceite, "aceite", aceite, "rejeitada", "0");
    }

    static Map<String, Object> chegou(int linha, String recebida, String aceite, String rejeitada) {
        return Map.of("pedidoLinha", linha, "recebida", recebida, "aceite", aceite, "rejeitada", rejeitada, "motivoRejeicao", "Embalagem rasgada");
    }

    Map<String, Object> recepcao(Object... linhas) {
        return com(Map.of(), "id", UUID.randomUUID().toString(), "data", INICIO.toString(), "armazem", armazem, "linhas", Arrays.asList(linhas));
    }

    R receber(Map<String, Object> pedido, Map<String, Object> recepcao) {
        return pedir("POST", doPedido(pedido) + "/recepcoes", admin, recepcao);
    }

    /** A recepção entrou, e a resposta é o pedido inteiro. */
    JsonNode recebido(Map<String, Object> pedido, Map<String, Object> recepcao) {
        var r = feito(201, receber(pedido, recepcao)).corpo();
        assertThat(r).isEqualTo(lido(pedido));
        return r;
    }

    static JsonNode daRecepcao(JsonNode pedido, Map<String, Object> recepcao) {
        return pedido.get("recepcoes").valueStream().filter(r -> r.get("id").asString().equals(id(recepcao))).findFirst().orElseThrow();
    }

    /** «taxa base iva» de cada linha da dívida desta recepção, da maior taxa para a menor; vazia sem dívida. */
    List<String> porTaxa(Map<String, Object> recepcao) {
        return colunas("SELECT trim_scale(i.taxa) || ' ' || i.base || ' ' || i.iva FROM conta_pagar_iva i JOIN conta_pagar c ON c.id = i.conta WHERE c.origem_id = ?::uuid ORDER BY i.taxa DESC", id(recepcao));
    }

    /** As partidas, por ordem: «211 DEBITO 318.33». */
    List<String> partidas(Map<String, Object> recepcao) {
        return colunas("SELECT concat_ws(' ', p.conta, p.lado, p.valor) FROM partida p JOIN conta_pagar c ON c.lancamento = p.lancamento WHERE c.origem_id = ?::uuid ORDER BY p.ordem", id(recepcao));
    }

    /** «quantidade a custo», pela ordem em que entraram. */
    List<String> entradas(Map<String, Object> recepcao) {
        return colunas("SELECT quantidade || ' a ' || custo_unitario::numeric(18,6) FROM movimento_stock WHERE documento_tipo = 'RecebimentoCompra' AND tipo = 'ENTRADA' AND documento_id = ?::uuid ORDER BY id", id(recepcao));
    }

    String saldo(String produto) {
        return feito(200, pedir("GET", "/stock/saldos?armazem=" + armazem, admin, null)).corpo().get("itens").valueStream().filter(s -> s.get("produto").asString().equals(produto))
            .map(s -> s.get("saldo").asString()).findFirst().orElse(null);
    }
}
