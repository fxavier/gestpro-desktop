package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Do convite à adjudicação. O que depende do dia está em {@link CotacoesNoTempoTest}. */
class CotacoesTest extends CenarioDeCotacoes {
    @Test
    void umaCotacaoDaRequisicaoComDoisFornecedores() {
        var produto = criarProduto();
        var a = criarFornecedor();
        var b = criarFornecedor();
        var requisicao = requisicao();
        criado("/compras/requisicoes", requisicao);
        var pedido = cotacao(List.of(b, a), "requisicao", id(requisicao), "observacoes", " Com entrega ", "linhas", List.of(pedida("produto", produto, "quantidade", "0.3333", "especificacoes", "80 g"), pedida("descricao", "Toner")));

        var r = criado("/compras/cotacoes", pedido).corpo();

        assertThat(r).isEqualTo(cotada(pedido));
        assertThat(r.get("numero").asString()).matches("RFQ/2027/\\d{6}");
        assertThat(r.get("data").asString()).isEqualTo(INICIO.toString());
        assertThat(r.get("estado").asString()).isEqualTo("RASCUNHO");
        assertThat(r.get("vencida").asBoolean()).isFalse();
        assertThat(r.get("validaAte").asString()).isEqualTo("2027-01-31");
        assertThat(r.get("observacoes").asString()).isEqualTo("Com entrega");
        assertThat(r.get("requisicao").get("id").asString()).as("em qualquer estado").isEqualTo(id(requisicao));
        assertThat(r.get("requisicao").get("numero").asString()).isEqualTo(ler(requisicao).get("numero").asString());
        assertThat(r.get("linhas").get(0).get("produto").asString()).isEqualTo(produto);
        assertThat(r.get("linhas").get(0).get("quantidade").asString()).isEqualTo("0.3333");
        assertThat(r.get("linhas").get(0).get("especificacoes").asString()).isEqualTo("80 g");
        assertThat(r.get("linhas").get(1).get("ordem").asInt()).isEqualTo(2);
        assertThat(r.get("convidados").valueStream().map(c -> c.get("nome").asString())).hasSize(2).isSorted();
        assertThat(convidado(r, a).propertyNames()).containsExactlyInAnyOrder("fornecedor", "nome", "linhas");
        assertThat(Stream.of("vencedor", "pedido", "motivoFim").filter(r::has)).isEmpty();

        noutroEstado(responder(pedido, a, resposta(preco(1, "1"))), pedido, "RASCUNHO");
        noutroEstado(adjudicar(pedido, a), pedido, "RASCUNHO");
        assertThat(mudada(pedido, enviar(pedido)).get("estado").asString()).isEqualTo("ENVIADA");
        noutroEstado(enviar(pedido), pedido, "ENVIADA");
        noutroEstado(adjudicar(pedido, a), pedido, "ENVIADA");

        var respondida = mudada(pedido, responder(pedido, a, com(resposta(preco(2, "4", "prazoEntregaDias", 2, "marca", "HP", "observacoes", "Novo"), preco(1, "10.01")), "condicoesPagamento", "30 dias", "observacoes", "Sem IVA")));
        assertThat(respondida.get("estado").asString()).isEqualTo("RESPONDIDA");
        var deA = convidado(respondida, a);
        // 0,3333 × 10,01 = 3,336333; 3 × 4
        assertThat(deA.get("linhas").valueStream().map(l -> l.get("ordem").asInt() + " " + l.get("precoUnitario").asString() + " = " + l.get("subtotal").asString() + ", " + l.get("prazoEntregaDias").asInt()))
            .containsExactly("1 10.01 = 3.34, 7", "2 4.00 = 12.00, 2");
        assertThat(Stream.of("total", "respondidaEm", "condicoesPagamento", "observacoes").map(c -> deA.get(c).asString())).containsExactly("15.34", INICIO.toString(), "30 dias", "Sem IVA");
        assertThat(deA.get("linhas").get(1).get("marca").asString()).isEqualTo("HP");
        assertThat(convidado(respondida, b).get("linhas")).isEmpty();

        // Substitui a resposta inteira: o que já não vem desaparece.
        var outra = convidado(mudada(pedido, responder(pedido, a, resposta(preco(1, "9")))), a);
        assertThat(outra.propertyNames()).containsExactlyInAnyOrder("fornecedor", "nome", "respondidaEm", "total", "prazoEntregaDias", "linhas");
        assertThat(outra.get("total").asString()).isEqualTo("3.00");
        assertThat(outra.get("linhas")).hasSize(1);

        assertThat(adjudicar(pedido, a).codigo()).as("falta-lhe o preço do toner").isEqualTo(COTACAO_INCOMPLETA);
        assertThat(adjudicar(pedido, b).codigo()).isEqualTo(VENCEDOR_SEM_RESPOSTA);
        assertThat(adjudicar(pedido, criarFornecedor()).codigo()).isEqualTo(FORNECEDOR_NAO_CONVIDADO);
        assertThat(cotada(pedido).get("estado").asString()).isEqualTo("RESPONDIDA");

        mudada(pedido, responder(pedido, b, resposta(preco(1, "20"), preco(2, "20"))));
        var fim = mudada(pedido, adjudicar(pedido, b));
        assertThat(fim.get("estado").asString()).isEqualTo("ADJUDICADA");
        assertThat(fim.get("vencedor").asString()).as("nem sempre o mais barato").isEqualTo(b);
        noutroEstado(adjudicar(pedido, b), pedido, "ADJUDICADA");
        noutroEstado(responder(pedido, a, resposta(preco(1, "1"))), pedido, "ADJUDICADA");
        noutroEstado(cancelar(pedido), pedido, "ADJUDICADA");
        assertThat(auditoria(id(pedido))).containsExactlyInAnyOrder("ENVIAR", "RESPONDER", "RESPONDER", "RESPONDER", "ADJUDICAR");
    }

    @Test
    void repetirOPedidoDevolveAMesmaCotacaoSemGastarNumero() throws Exception {
        var a = criarFornecedor();
        var b = criarFornecedor();
        var pedido = cotacao(List.of(a, b));
        var antes = cotacoesGravadas();

        var iguais = aoMesmoTempo(4, i -> pedir("POST", "/compras/cotacoes", admin, i % 2 == 0 ? pedido : com(pedido, "fornecedores", List.of(b, a))));
        assertThat(iguais).extracting(R::estado).containsOnly(201);
        assertThat(iguais).extracting(R::corpo).containsOnly(cotada(pedido));
        var depois = cotacoesGravadas();
        assertThat(depois).isEqualTo(new CotacoesGravadas(antes.cotacoes() + 1, antes.linhas() + 2, antes.convites() + 2, antes.respondidas(), antes.precos(), antes.numeros() + 1));

        var requisicao = requisicao();
        criado("/compras/requisicoes", requisicao);
        for (var outra : List.of(com(pedido, "validaAte", "2027-02-01"), com(pedido, "fornecedores", List.of(a)), com(pedido, "observacoes", "x"), com(pedido, "requisicao", id(requisicao)), com(pedido, "linhas", List.of(pedida()))))
            assertThat(pedir("POST", "/compras/cotacoes", admin, outra).codigo()).as("%s", outra).isEqualTo(OPERACAO_JA_REGISTADA);

        // Nem o que mudou depois a torna outra.
        feito(200, enviar(pedido));
        feito(204, pedir("DELETE", "/fornecedores/" + a + "/activacao", admin, null));
        assertThat(criado("/compras/cotacoes", pedido).texto("estado")).isEqualTo("ENVIADA");
        assertThat(cotacoesGravadas()).isEqualTo(depois);
    }

    @Test
    void osPedidosInvalidosNaoGastamNumero() throws Exception {
        var a = criarFornecedor();
        var inactivo = criarFornecedor();
        feito(204, pedir("DELETE", "/fornecedores/" + inactivo + "/activacao", admin, null));
        var antes = cotacoesGravadas();
        for (var mau : List.of(cotacao(List.of(a), "validaAte", "2027-01-14"), cotacao(List.of(a), "validaAte", null), cotacao(List.of(a), "validaAte", "+999999-01-01"), cotacao(List.of(a, a)), cotacao(List.of(), "fornecedores", null), cotacao(Collections.singletonList(null)),
                cotacao(List.of(a), "linhas", List.of()), cotacao(List.of(a), "linhas", Collections.nCopies(201, pedida())), cotacao(List.of(a), "linhas", List.of(pedida("quantidade", "0"))),
                cotacao(List.of(a), "linhas", List.of(pedida("especificacoes", "x".repeat(2001)))), cotacao(List.of(a), "linhas", List.of(pedida("precoUnitario", "1"))), cotacao(List.of(a), "observacoes", "a\0b"), cotacao(List.of(a), "data", INICIO.toString())))
            assertThat(pedir("POST", "/compras/cotacoes", admin, mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        for (var mau : List.of(cotacao(List.of(a, UUID.randomUUID().toString())), cotacao(List.of(a), "requisicao", UUID.randomUUID()), cotacao(List.of(a), "linhas", List.of(pedida("produto", UUID.randomUUID())))))
            assertThat(pedir("POST", "/compras/cotacoes", admin, mau).codigo()).as("%s", mau).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/compras/cotacoes", admin, cotacao(List.of(a, inactivo))).codigo()).isEqualTo(FORNECEDOR_INACTIVO);
        assertThat(cotacoesGravadas()).isEqualTo(antes);

        var r = aoMesmoTempo(5, i -> pedir("POST", "/compras/cotacoes", admin, cotacao(List.of(i == 2 ? inactivo : a), "validaAte", HOJE)));
        assertThat(r.stream().filter(x -> x.estado() == 201).map(x -> Integer.parseInt(x.texto("numero").substring(9)))).as("sem falhas")
            .containsExactlyInAnyOrder(antes.numeros() + 1, antes.numeros() + 2, antes.numeros() + 3, antes.numeros() + 4);
    }

    @Test
    void semConvidadosCriaSeMasNaoSeEnvia() {
        var vazia = cotacao(List.of());
        assertThat(criado("/compras/cotacoes", vazia).corpo().get("convidados")).isEmpty();
        assertThat(enviar(vazia).codigo()).isEqualTo(COTACAO_SEM_FORNECEDORES);
        for (var motivo : List.of("", " ", "x".repeat(501))) assertThat(pedir("POST", daCotacao(vazia) + "/cancelamento", admin, Map.of("motivo", motivo)).codigo()).isEqualTo(PEDIDO_INVALIDO);
        var r = mudada(vazia, cancelar(vazia));
        assertThat(r.get("estado").asString()).isEqualTo("CANCELADA");
        assertThat(r.get("motivoFim").asString()).isEqualTo("Já não é preciso");
        noutroEstado(cancelar(vazia), vazia, "CANCELADA");
        noutroEstado(enviar(vazia), vazia, "CANCELADA");
        assertThat(auditoria(id(vazia))).containsExactly("CANCELAR");
        var inexistente = cotacao(List.of());
        assertThat(Stream.of(pedir("GET", daCotacao(inexistente), admin, null), enviar(inexistente), responder(inexistente, UUID.randomUUID().toString(), resposta(preco(1, "1"))), adjudicar(inexistente, UUID.randomUUID().toString()), cancelar(inexistente))
            .map(R::codigo)).containsOnly(NAO_ENCONTRADO);
    }

    /** 0,5 × 0,01 dá 0,005, meio cêntimo certo: cada linha arredonda para cima, e só depois se somam. */
    @Test
    void meioCentimoArredondaParaCimaEmCadaLinha() {
        var a = criarFornecedor();
        var meia = pedida("quantidade", "0.5");
        var c = enviada(List.of(a), "linhas", List.of(meia, meia, meia));
        var r = convidado(mudada(c, responder(c, a, resposta(preco(1, "0.01"), preco(2, "0.01"), preco(3, "0.01")))), a);
        assertThat(r.get("linhas").valueStream().map(l -> l.get("subtotal").asString())).containsExactly("0.01", "0.01", "0.01");
        assertThat(r.get("total").asString()).isEqualTo("0.03");
    }

    @Test
    void umaRespostaRecusadaNaoEstragaAAnterior() {
        var a = criarFornecedor();
        var c = enviada(List.of(a));
        feito(200, responder(c, a, com(resposta(preco(1, "5"), preco(2, "6")), "observacoes", "Boa")));
        var antes = cotada(c);
        for (var mau : List.of(resposta(), resposta(preco(1, "1"), preco(1, "2")), resposta(preco(3, "1")), resposta(preco(0, "1")), resposta(preco(1, "0")), resposta(preco(1, "0.00")), resposta(preco(1, "1.001")), resposta(preco(1, "1", "prazoEntregaDias", 366)),
                resposta(preco(1, "1", "prazoEntregaDias", 0)), resposta(preco(1, "1", "marca", "x".repeat(101))), com(resposta(preco(1, "1")), "prazoEntregaDias", 0), com(resposta(preco(1, "1")), "prazoEntregaDias", 366), com(resposta(preco(1, "1")), "prazoEntregaDias", null),
                com(resposta(preco(1, "1")), "condicoesPagamento", "x".repeat(201)), com(resposta(preco(1, "1")), "total", "1")))
            assertThat(responder(c, a, mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(responder(c, criarFornecedor(), resposta(preco(1, "1"))).codigo()).isEqualTo(FORNECEDOR_NAO_CONVIDADO);
        assertThat(cotada(c)).isEqualTo(antes);

        var cara = enviada(List.of(a), "linhas", List.of(pedida("quantidade", "10"), pedida("quantidade", "9999999999")));
        assertThat(responder(cara, a, resposta(preco(1, "999999999999"), preco(2, "0.01"))).codigo()).isEqualTo(VALOR_DEMASIADO_GRANDE);
        assertThat(responder(cara, a, resposta(preco(2, "999999999999.99"))).codigo()).as("nem cabia na base").isEqualTo(VALOR_DEMASIADO_GRANDE);
        assertThat(cotada(cara).get("estado").asString()).isEqualTo("ENVIADA");
    }

    @Test
    void respondeEAdjudicaSeUmaVezSoMesmoAoMesmoTempo() throws Exception {
        var a = criarFornecedor();
        var b = criarFornecedor();
        var dois = List.of(a, b);
        for (int vez = 0; vez < 3; vez++) {
            var c = enviada(dois);
            assertThat(aoMesmoTempo(4, i -> responder(c, dois.get(i % 2), i < 2 ? resposta(preco(1, "1"), preco(2, "1")) : resposta(preco(1, "2"), preco(2, "2"))))).extracting(R::estado).containsOnly(200);
            var r = cotada(c);
            for (var f : dois) {
                var precos = convidado(r, f).get("linhas").valueStream().map(l -> l.get("precoUnitario").asString()).toList();
                assertThat(precos).as("uma resposta inteira, e não metade de cada").hasSize(2);
                assertThat(precos.get(0)).isEqualTo(precos.get(1));
            }
            assertThat(aoMesmoTempo(2, i -> adjudicar(c, dois.get(i)))).extracting(R::codigo).containsExactlyInAnyOrder(null, DOCUMENTO_NOUTRO_ESTADO);
            assertThat(auditoria(id(c))).filteredOn("ADJUDICAR"::equals).hasSize(1);

            // Adjudicar enquanto o vencedor troca a resposta por outra incompleta: uma das duas chega tarde.
            var d = enviada(List.of(a));
            feito(200, responder(d, a, resposta(preco(1, "1"), preco(2, "1"))));
            assertThat(aoMesmoTempo(2, i -> i == 0 ? adjudicar(d, a) : responder(d, a, resposta(preco(1, "1"))))).filteredOn(x -> x.estado() == 200).hasSize(1);
            assertThat(cotada(d).get("convidados").get(0).get("linhas")).hasSize(cotada(d).get("estado").asString().equals("ADJUDICADA") ? 2 : 1);
        }
    }

    @Test
    void aListaFiltraEOsIndicadoresContamTudo() {
        var antes = cotacoes("").get("indicadores");
        var a = criarFornecedor();
        var requisicao = requisicao();
        criado("/compras/requisicoes", requisicao);
        var rascunho = cotacao(List.of(a), "requisicao", id(requisicao));
        criado("/compras/cotacoes", rascunho);
        var enviada = enviada(List.of(a, criarFornecedor()), "requisicao", id(requisicao));
        var respondida = enviada(List.of(a), "requisicao", id(requisicao));
        feito(200, responder(respondida, a, resposta(preco(1, "1"), preco(2, "1"))));
        var adjudicada = enviada(List.of(a), "requisicao", id(requisicao));
        feito(200, responder(adjudicada, a, resposta(preco(1, "1"), preco(2, "1"))));
        feito(200, adjudicar(adjudicada, a));
        var outra = cotacao(List.of());
        criado("/compras/cotacoes", outra);

        var filtro = "?requisicao=" + id(requisicao);
        var lista = cotacoes(filtro);
        assertThat(ids(lista)).as("da mais recente para a mais antiga").containsExactly(id(adjudicada), id(respondida), id(enviada), id(rascunho));
        assertThat(lista.get("total").asInt()).isEqualTo(4);
        assertThat(lista.get("itens").valueStream().map(i -> i.get("convidados").asInt() + "/" + i.get("respostas").asInt())).containsExactly("1/1", "1/1", "2/0", "1/0");
        assertThat(lista.get("itens").get(0).propertyNames()).containsExactlyInAnyOrder("id", "numero", "data", "estado", "vencida", "validaAte", "requisicao", "convidados", "respostas");
        assertThat(lista.get("itens").get(0).get("requisicao").get("numero").asString()).isEqualTo(ler(requisicao).get("numero").asString());
        assertThat(ids(cotacoes(filtro + "&estado=ENVIADA"))).containsExactly(id(enviada));
        assertThat(ids(cotacoes(filtro + "&estado=VENCIDA"))).isEmpty();
        assertThat(cotacoes(filtro + "&pagina=1").get("itens")).isEmpty();
        var pelaOutra = cotacoes("?pesquisa=" + url(cotada(outra).get("numero").asString().toLowerCase()));
        assertThat(ids(pelaOutra)).containsExactly(id(outra));
        assertThat(pelaOutra.get("itens").get(0).has("requisicao")).isFalse();

        var depois = lista.get("indicadores");
        assertThat(Stream.of("total", "emAberto", "comResposta", "adjudicadas").map(i -> depois.get(i).asInt() - antes.get(i).asInt())).containsExactly(5, 1, 1, 1);
        for (var mau : List.of("?estado=x", "?requisicao=x", "?pagina=-1", "?pesquisa=" + "a".repeat(101))) assertThat(pedir("GET", "/compras/cotacoes" + mau, admin, null).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void cadaOperacaoPedeASuaPermissao() {
        var a = criarFornecedor();
        var c = enviada(List.of(a));
        feito(200, responder(c, a, resposta(preco(1, "1"), preco(2, "1"))));
        var leitura = entrarComo("LEITURA");
        var antes = cotacoesGravadas();
        feito(200, pedir("GET", "/compras/cotacoes", leitura, null));
        feito(200, pedir("GET", daCotacao(c), leitura, null));
        assertThat(Stream.of(pedir("POST", "/compras/cotacoes", leitura, cotacao(List.of(a))), pedir("POST", daCotacao(c) + "/envio", leitura, null), pedir("PUT", daCotacao(c) + "/respostas/" + a, leitura, resposta(preco(1, "2"))),
            pedir("POST", daCotacao(c) + "/adjudicacao", leitura, Map.of("fornecedor", a)), pedir("POST", daCotacao(c) + "/cancelamento", leitura, Map.of("motivo", "x"))).map(R::codigo)).containsOnly(SEM_PERMISSAO);
        assertThat(cotacoesGravadas()).isEqualTo(antes);
        assertThat(cotada(c).get("estado").asString()).isEqualTo("RESPONDIDA");
    }
}
