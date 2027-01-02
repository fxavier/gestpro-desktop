package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Compras nunca usado, desligado, sem direito e em Leitura. Um só teste gasta a Instalação toda, por ordem. */
@TestPropertySource(properties = "teste.contexto=compras-e-licenca")
class ComprasELicencaTest extends CenarioDePedidos {
    private static final List<String> COM = List.of("INVENTARIO", "COMPRAS"), SEM = List.of("INVENTARIO");

    @Autowired List<UsoDoModulo> usos;
    @Autowired Requisicoes requisicoes;
    @Autowired Cotacoes cotacoes;
    @Autowired Pedidos pedidos;
    private Map<String, Object> encomenda, recebida;
    private String conta;
    private int revisao;

    @Override
    protected boolean comLicenca() {
        return false; // cada passo importa a sua
    }

    private void licenciar(List<String> modulos) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, INICIO.plus(Duration.ofDays(200)), c -> {
            alterarLicenca(c);
            c.put("modulos", modulos);
        });
        feito(200, pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)));
    }

    private String estado() {
        return pedir("GET", "/modulos", admin, null).corpo().valueStream().filter(m -> m.get("codigo").asString().equals("COMPRAS")).findFirst().orElseThrow().get("estado").asString();
    }

    private boolean usado() {
        return usos.stream().filter(u -> u.modulo() == Modulo.COMPRAS).anyMatch(UsoDoModulo::jaUsado);
    }

    /** Se só isto existisse, e depois desfaz-se. */
    private boolean usadoCom(Runnable criar) {
        return desfazendo(() -> {
            criar.run();
            return usado();
        });
    }

    @Test
    void semDireitoOQueSeUsouContinuaALerSe() {
        assertThat(estado()).as("nunca usado").isEqualTo("INDISPONIVEL");
        assertThat(pedir("GET", "/compras/requisicoes", admin, null).codigo()).isEqualTo(MODULO_INDISPONIVEL);
        licenciar(COM);
        assertThat(usado()).isFalse();
        var eu = new UtilizadorAutenticado(UUID.randomUUID(), "ana", "Ana", Set.of(), Set.of(), null, null, Optional.empty());
        assertThat(usadoCom(() -> requisicoes.criar(UUID.randomUUID(), new Requisicoes.Cabecalho(INICIO, "Loja", Requisicoes.Prioridade.MEDIA, "Acabou o papel", null, null), List.of(), eu))).as("uma requisição").isTrue();
        assertThat(usadoCom(() -> cotacoes.criar(UUID.randomUUID(), new Cotacoes.Nova(null, LocalDate.parse(HOJE), null, Set.of(), List.of()), eu.id()))).as("uma cotação").isTrue();
        var fornecedor = UUID.fromString(criarFornecedor());
        assertThat(usadoCom(() -> pedidos.criar(UUID.randomUUID(), new Pedidos.Novo(fornecedor, INICIO, new Pedidos.Cabecalho("30 dias", 7, LocalDate.parse(HOJE), "Loja", null),
            List.of(new Pedidos.Linha(null, "Papel", "un", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal("0.16"), null))), eu.id()))).as("um pedido").isTrue();
        assertThat(usado()).isFalse();

        var ana = criarPessoa("GESTOR");
        var circuito = com(circuito(REQUISICAO, nivel(1, "0", "9999", "TODOS", ana)), "activo", false);
        criado("/compras/circuitos", circuito);
        licenciar(SEM);
        assertThat(estado()).as("basta um circuito").isEqualTo("LEITURA");

        licenciar(COM);
        var a = criarFornecedor();
        var requisicao = requisicao();
        criado("/compras/requisicoes", requisicao);
        var cotacao = enviada(List.of(a));
        encomenda = pedido(List.of(livre("1", "10")));
        encomendado(encomenda);
        recebida = pedido(List.of(livre("1", "10")));
        encomendado(recebida);
        for (var m : List.of("envio", "confirmacao", "transito")) passou(recebida, m, null);
        conta = criado(doPedido(recebida) + "/recepcoes", Map.of("id", UUID.randomUUID(), "data", INICIO, "linhas", List.of(Map.of("pedidoLinha", 1, "recebida", "1", "aceite", "1", "rejeitada", "0"))))
            .corpo().get("recepcoes").get(0).get("conta").get("id").asString();
        aContaDizOPedido();

        feito(204, pedir("DELETE", "/modulos/COMPRAS/ligacao", admin, null));
        for (var caminho : List.of("/compras/circuitos", "/compras/aprovadores", "/compras/requisicoes", caminho(requisicao), "/compras/cotacoes", daCotacao(cotacao), "/compras/pedidos", doPedido(encomenda))) assertThat(pedir("GET", caminho, admin, null).codigo()).as(caminho).isEqualTo(MODULO_DESLIGADO);
        assertThat(mudancas(circuito, requisicao, cotacao, a)).containsOnly(MODULO_DESLIGADO);
        aContaDizOPedido();
        feito(204, pedir("PUT", "/modulos/COMPRAS/ligacao", admin, null));

        licenciar(SEM);
        soSeLe(circuito, requisicao, cotacao, a, MODULO_EM_LEITURA);
        licenciar(COM);
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        soSeLe(circuito, requisicao, cotacao, a, INSTALACAO_EM_LEITURA);
    }

    private void soSeLe(Map<String, Object> circuito, Map<String, Object> requisicao, Map<String, Object> cotacao, String fornecedor, CodigoErro recusa) {
        aContaDizOPedido();
        var antes = retrato();
        for (var caminho : List.of("/compras/circuitos", "/compras/aprovadores", "/compras/requisicoes", caminho(requisicao), "/compras/cotacoes", daCotacao(cotacao), "/compras/pedidos", doPedido(encomenda))) feito(200, pedir("GET", caminho, admin, null));
        assertThat(mudancas(circuito, requisicao, cotacao, fornecedor)).containsOnly(recusa);
        assertThat(retrato()).isEqualTo(antes);
    }

    /** A conta é do Núcleo: o pedido aparece nela em qualquer estado de Compras. */
    private void aContaDizOPedido() {
        assertThat(campos(feito(200, pedir("GET", "/contas-a-pagar/" + conta, admin, null)).corpo().get("pedido"), "id")).containsExactly(id(recebida));
    }

    private Stream<CodigoErro> mudancas(Map<String, Object> circuito, Map<String, Object> requisicao, Map<String, Object> cotacao, String fornecedor) {
        var motivo = Map.of("motivo", "x");
        return Stream.of(
            pedir("POST", "/compras/circuitos", admin, circuito),
            pedir("PUT", "/compras/circuitos/" + id(circuito), admin, dados(circuito)),
            pedir("POST", "/compras/circuitos/" + id(circuito) + "/activacao", admin, Map.of("activo", true)),
            pedir("POST", "/compras/requisicoes", admin, requisicao()),
            pedir("PUT", caminho(requisicao), admin, cabecalho(requisicao)),
            pedir("POST", caminho(requisicao) + "/submissao", admin, null),
            pedir("POST", caminho(requisicao) + "/decisao", admin, Map.of("nivel", 1, "aprovada", true)),
            pedir("POST", caminho(requisicao) + "/cancelamento", admin, motivo),
            pedir("POST", "/compras/cotacoes", admin, cotacao(List.of(fornecedor))),
            pedir("POST", "/compras/pedidos", admin, pedido(List.of(livre("1", "1")), "fornecedor", fornecedor)),
            pedir("POST", "/compras/pedidos/conversao", admin, Map.of("id", UUID.randomUUID(), "requisicao", id(requisicao), "cotacao", id(cotacao))),
            pedir("PUT", doPedido(encomenda), admin, Map.of("condicoesPagamento", "30 dias", "prazoEntregaDias", 7, "entregaPrevista", HOJE, "enderecoEntrega", "Loja")),
            passar(encomenda, "envio", null), passar(encomenda, "decisao", Map.of("nivel", 1, "aprovada", true)), passar(encomenda, "confirmacao", null), passar(encomenda, "transito", null),
            passar(encomenda, "cancelamento", motivo), passar(encomenda, "fecho-em-falta", motivo),
            passar(encomenda, "recepcoes", Map.of("id", UUID.randomUUID(), "data", INICIO, "linhas", List.of(Map.of("pedidoLinha", 1, "recebida", "1", "aceite", "1", "rejeitada", "0")))),
            enviar(cotacao), responder(cotacao, fornecedor, resposta(preco(1, "1"))), adjudicar(cotacao, fornecedor), cancelar(cotacao)).map(R::codigo);
    }
}
