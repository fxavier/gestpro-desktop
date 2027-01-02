package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Do envio ao trânsito, com e sem circuito, e o cancelamento. */
class EstadosDosPedidosTest extends CenarioDePedidos {
    private static final Map<String, Object> MOTIVO = Map.of("motivo", "Obra suspensa");

    @Autowired Circuitos circuitos;
    @Autowired Pedidos pedidos;

    private Map<String, Object> novo(String valor) {
        var p = pedido(List.of(livre("1", valor, "taxaIva", "0")));
        encomendado(p);
        return p;
    }

    private Map<String, Object> enviado(String valor) {
        var p = novo(valor);
        passou(p, "envio", null);
        return p;
    }

    private R decidir(Pessoa quem, Map<String, Object> pedido, int nivel, boolean aprovada) {
        return pedir("POST", doPedido(pedido) + "/decisao", quem.sessao(), aprovada ? Map.of("nivel", nivel, "aprovada", true) : Map.of("nivel", nivel, "aprovada", false, "observacoes", "É caro"));
    }

    private static List<String> niveis(JsonNode pedido) {
        return pedido.get("niveis").valueStream().map(n -> n.get("nivel").asInt() + (n.get("corrente").asBoolean() ? "*" : "")).toList();
    }

    @Test
    void semCircuitoConfirmaSeAMao() {
        criado("/compras/circuitos", circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", criarPessoa("GESTOR"))));
        var p = novo("100");
        var mudancas = List.of("envio", "confirmacao", "transito");
        var estados = List.of("RASCUNHO", "ENVIADO", "CONFIRMADO", "EM_TRANSITO");
        for (int i = 0; i < estados.size(); i++) {
            var estado = estados.get(i);
            for (var m : mudancas) if (mudancas.indexOf(m) != i) recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, m, null));
            pedidoNoutroEstado(passar(p, mudancas.get((i + 1) % 3), null), p, estado);
            assertThat(decidir(new Pessoa(null, null, admin), p, 1, true).codigo()).as("sem circuito não há o que decidir").isEqualTo(APROVACAO_ENCERRADA);
            if (i > 0) recusa(DOCUMENTO_NOUTRO_ESTADO, () -> pedir("PUT", doPedido(p), admin, Map.of("condicoesPagamento", "x", "prazoEntregaDias", 1, "entregaPrevista", HOJE, "enderecoEntrega", "x")));
            if (i < 3) assertThat(estado(passou(p, mudancas.get(i), null))).isEqualTo(estados.get(i + 1));
        }
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, "cancelamento", MOTIVO));
        assertThat(niveis(lido(p))).isEmpty();
        assertThat(auditoria(id(p))).containsExactlyInAnyOrder("ENVIAR", "CONFIRMAR", "POR_EM_TRANSITO");
        for (var m : mudancas) recusa(NAO_ENCONTRADO, () -> pedir("POST", "/compras/pedidos/" + UUID.randomUUID() + "/" + m, admin, null));
    }

    @Test
    void cancelaSeAteSerConfirmado() {
        for (int passos = 0; passos < 3; passos++) {
            var p = novo("100");
            for (var m : List.of("envio", "confirmacao").subList(0, passos)) passou(p, m, null);
            for (var mau : List.of("", "  ", "x".repeat(501))) recusa(PEDIDO_INVALIDO, () -> passar(p, "cancelamento", Map.of("motivo", mau)));
            var fim = passou(p, "cancelamento", MOTIVO);
            assertThat(campos(fim, "estado", "motivoFim")).containsExactly("CANCELADO", "Obra suspensa");
            for (var m : List.of("envio", "confirmacao", "transito")) recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, m, null));
            pedidoNoutroEstado(passar(p, "cancelamento", MOTIVO), p, "CANCELADO");
            assertThat(auditoria(id(p))).contains("CANCELAR").hasSize(passos + 1);
        }
    }

    @Test
    void comCircuitoSoOUltimoQuorumConfirma() {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "QUALQUER_UM", ana), nivel(2, "116", "1000", "TODOS", rui)));
        // 100,00 + 16%: o que conta para a banda é o total, com IVA.
        var p = pedido(List.of(livre("1", "100")));
        encomendado(p);
        var e = passou(p, "envio", null);
        assertThat(estado(e)).isEqualTo("ENVIADO");
        assertThat(niveis(e)).containsExactly("1*", "2");
        recusa(PEDIDO_EM_APROVACAO, () -> passar(p, "confirmacao", null));
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, "transito", null));
        recusa(APROVACAO_ENCERRADA, () -> decidir(rui, p, 2, true));

        var meio = feito(200, decidir(ana, p, 1, true)).corpo();
        assertThat(meio).isEqualTo(lido(p));
        assertThat(List.of(estado(meio), niveis(meio))).isEqualTo(List.of("ENVIADO", List.of("1", "2*")));
        recusa(PEDIDO_EM_APROVACAO, () -> passar(p, "confirmacao", null));

        var fim = feito(200, decidir(rui, p, 2, true)).corpo();
        assertThat(fim).isEqualTo(lido(p));
        assertThat(List.of(estado(fim), niveis(fim))).isEqualTo(List.of("CONFIRMADO", List.of("1", "2")));
        recusa(APROVACAO_ENCERRADA, () -> decidir(rui, p, 2, true));
        pedidoNoutroEstado(passar(p, "confirmacao", null), p, "CONFIRMADO");
        assertThat(estado(passou(p, "transito", null))).isEqualTo("EM_TRANSITO");
        assertThat(auditoria(id(p))).as("as decisões já dizem quem as tomou").containsExactlyInAnyOrder("ENVIAR", "POR_EM_TRANSITO");
    }

    @Test
    void umaRejeicaoCancelaOPedido() {
        var ana = pessoa("GESTOR");
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "TODOS", ana)));
        var p = enviado("100");
        recusa(PEDIDO_INVALIDO, () -> pedir("POST", doPedido(p) + "/decisao", ana.sessao(), Map.of("nivel", 1, "aprovada", false)));
        var operador = new Pessoa(null, null, entrarComo("OPERADOR"));
        recusa(SEM_PERMISSAO, () -> decidir(operador, p, 1, true));
        var fim = feito(200, decidir(ana, p, 1, false)).corpo();
        assertThat(campos(fim, "estado", "motivoFim")).containsExactly("CANCELADO", "É caro");
        assertThat(niveis(fim)).containsExactly("1");
        pedidoNoutroEstado(passar(p, "confirmacao", null), p, "CANCELADO");

        // O quórum ficou impossível: resta cancelar.
        var preso = enviado("100");
        desactivar(ana);
        assertThat(estado(passou(preso, "cancelamento", MOTIVO))).isEqualTo("CANCELADO");
        var novo = novo("100");
        assertThat(recusa(APROVADOR_SEM_PERMISSAO, () -> passar(novo, "envio", null)).corpo().get("detalhes").get("nomes").asString()).isEqualTo(ana.nome());
    }

    @Test
    void duasMudancasAoMesmoTempoSoUmaPassa() throws Exception {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        var dois = List.of(ana, rui);
        for (int vez = 0; vez < 3; vez++) {
            var p = novo("100");
            assertThat(aoMesmoTempo(3, i -> passar(p, "envio", null))).extracting(R::codigo).containsExactlyInAnyOrder(null, DOCUMENTO_NOUTRO_ESTADO, DOCUMENTO_NOUTRO_ESTADO);
            var r = aoMesmoTempo(2, i -> i == 0 ? passar(p, "confirmacao", null) : passar(p, "cancelamento", MOTIVO));
            assertThat(r.get(1).estado()).as("cancela-se antes ou depois de confirmar").isEqualTo(200);
            assertThat(estado(lido(p))).isEqualTo("CANCELADO");
        }
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "TODOS", ana, rui)));
        for (int vez = 0; vez < 3; vez++) {
            var p = enviado("100");
            assertThat(aoMesmoTempo(2, i -> decidir(dois.get(i), p, 1, true))).extracting(R::estado).containsOnly(200);
            assertThat(estado(lido(p))).as("nenhum deixou de ver o outro").isEqualTo("CONFIRMADO");
            var q = enviado("100");
            var r = aoMesmoTempo(2, i -> i == 0 ? decidir(ana, q, 1, false) : passar(q, "cancelamento", MOTIVO));
            assertThat(r).filteredOn(x -> x.estado() == 200).hasSize(1);
        }
    }

    /** O circuito tranca-se antes do pedido: quem o muda e quem envia esperam um pelo outro, sem impasse. */
    @Test
    void enviarEnquantoSeMudaOCircuito() throws Exception {
        var ana = criarPessoa("GESTOR");
        var c = circuito(PEDIDO, nivel(1, "0", "1000", "TODOS", ana));
        criado("/compras/circuitos", c);
        var autor = UUID.fromString(ana.id());
        var circuito = UUID.fromString(id(c));

        var depois = novo("100");
        var novos = new Circuitos.Dados((String) c.get("nome"), true, List.of(new Circuitos.Nivel(7, "Outro", new BigDecimal("0.00"), new BigDecimal("1000.00"), Quorum.TODOS, Set.of(autor))));
        assertThat(niveis(feito(200, aMeioDe(() -> circuitos.alterar(circuito, novos, autor), () -> passar(depois, "envio", null))).corpo())).containsExactly("7*");

        var antes = novo("100");
        feito(200, aMeioDe(() -> pedidos.enviar(UUID.fromString(id(antes)), autor), () -> pedir("PUT", "/compras/circuitos/" + circuito, admin, dados(c, "niveis", List.of(nivel(9, "0", "1000", "TODOS", ana))))));
        assertThat(niveis(lido(antes))).containsExactly("7*");

        var parado = novo("100");
        feito(200, enquantoEspera(() -> circuitos.alterar(circuito, novos, autor), () -> passar(parado, "envio", null),
            () -> assertThat(bd.fetch("SELECT id FROM pedido_compra WHERE id = ?::uuid FOR UPDATE NOWAIT", id(parado))).as("à espera do circuito, ainda não prendeu o pedido").hasSize(1)));
    }

    @Test
    void cadaMudancaPedeASuaPermissao() {
        var p = novo("100");
        for (var quem : List.of(entrarComo("LEITURA"), entrarComo("OPERADOR"), entrarComo("FINANCEIRO")))
            for (var m : List.of("envio", "confirmacao", "transito", "cancelamento")) recusa(SEM_PERMISSAO, () -> pedir("POST", doPedido(p) + "/" + m, quem, m.equals("cancelamento") ? MOTIVO : null));
    }
}
