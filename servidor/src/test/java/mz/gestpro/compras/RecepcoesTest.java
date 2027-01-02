package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Receber: o stock, a dívida, o número, o lançamento e o estado do pedido, tudo de uma vez. As contas são as do cenário de paridade. */
class RecepcoesTest extends CenarioDeRecepcoes {
    private String semStock() {
        return criado("/produtos", Map.of("sku", "P" + unico(), "nome", "Montagem", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL", "controlaStock", false)).texto("id");
    }

    private String isento() {
        return criado("/produtos", Map.of("sku", "P" + unico(), "nome", "Livro", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "ISENTA")).texto("id");
    }

    private static List<String> conta(JsonNode recepcao) {
        return recepcao.has("conta") ? campos(recepcao.get("conta"), "valor", "emFalta", "venceEm") : null;
    }

    @Test
    void umPedidoEmTresRecepcoes() {
        String cimento = criarProduto(), livro = isento();
        var p = aCaminho(List.of(doProduto(cimento, "10", "100", "desconto", "50"), doProduto(livro, "3", "33.33"), livre("1", "500")));
        var numero = lido(p).get("numero").asString();

        var primeira = com(recepcao(chegou(1, "4", "3", "1"), chegou(2, "1")), "guia", " GR-101 ", "observacoes", "Chegou com chuva");
        var r = recebido(p, primeira);
        assertThat(estado(r)).isEqualTo("RECEBIDO_PARCIAL");
        assertThat(lista(r, "linhas", "recebida", "emFalta")).containsExactly(List.of("3.0000", "7.0000"), List.of("1.0000", "2.0000"), List.of("0.0000", "1.0000"));
        var gravada = daRecepcao(r, primeira);
        assertThat(campos(gravada, "data", "armazem", "guia", "observacoes", "responsavelNome", "registadaEm", "comDivergencia")).containsExactly(INICIO.toString(), armazem, "GR-101", "Chegou com chuva", "Ana", INICIO.toString(), "true");
        assertThat(lista(gravada, "linhas", "ordem", "pedidoLinha", "recebida", "aceite", "rejeitada", "motivoRejeicao")).containsExactly(
            List.of("1", "1", "4.0000", "3.0000", "1.0000", "Embalagem rasgada"), Arrays.asList("2", "2", "1.0000", "1.0000", "0.0000", null));
        assertThat(conta(gravada)).as("vence aos 30 dias do fornecedor, e não ao prazo de entrega").containsExactly("363.93", "363.93", "2027-02-14T09:00:00Z");
        assertThat(porTaxa(primeira)).containsExactly("0.16 285.00 45.60", "0 33.33 0.00");
        assertThat(partidas(primeira)).containsExactly("211 DEBITO 318.33", "44311 DEBITO 45.60", "421 CREDITO 363.93");
        assertThat(entradas(primeira)).as("950,00 ÷ 10").containsExactly("3.0000 a 95.000000", "1.0000 a 33.330000");
        assertThat(colunas("SELECT descricao FROM conta_pagar WHERE origem_id = ?::uuid", id(primeira))).containsExactly("Recepção de mercadoria do pedido " + numero);

        var segunda = recepcao(chegou(1, "3"));
        assertThat(daRecepcao(recebido(p, segunda), segunda).get("comDivergencia").asBoolean()).isFalse();
        assertThat(partidas(segunda)).containsExactly("211 DEBITO 285.00", "44311 DEBITO 45.60", "421 CREDITO 330.60");

        // A mesma linha do pedido duas vezes: dois movimentos, uma só dívida.
        var terceira = recepcao(chegou(1, "2"), chegou(1, "2"), chegou(2, "2"), chegou(3, "1"));
        var fim = recebido(p, terceira);
        assertThat(estado(fim)).isEqualTo("RECEBIDO_TOTAL");
        assertThat(lista(fim, "linhas", "emFalta")).containsOnly(List.of("0.0000"));
        assertThat(partidas(terceira)).containsExactly("211 DEBITO 946.66", "44311 DEBITO 140.80", "421 CREDITO 1087.46");
        assertThat(porTaxa(terceira)).containsExactly("0.16 880.00 140.80", "0 66.66 0.00");
        assertThat(entradas(terceira)).containsExactly("2.0000 a 95.000000", "2.0000 a 95.000000", "2.0000 a 33.330000");
        assertThat(List.of(saldo(cimento), saldo(livro))).containsExactly("10.0000", "3.0000");

        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> receber(p, recepcao(chegou(1, "1"))));
        pedidoNoutroEstado(receber(p, recepcao(chegou(1, "1"))), p, "RECEBIDO_TOTAL");
        // A conta é uma como as outras, mas não se cancela.
        var conta = daRecepcao(fim, terceira).get("conta").get("id").asString();
        recusa(CONTA_DE_RECEPCAO, () -> pedir("POST", "/contas-a-pagar/" + conta + "/cancelamento", admin, MOTIVO));
        var banco = criado("/contas-bancarias", Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121")).texto("id");
        criado("/contas-a-pagar/" + conta + "/pagamentos", Map.of("id", UUID.randomUUID(), "valor", "87.46", "pagoEm", INICIO, "meio", "TRANSFERENCIA", "contaBancaria", banco));
        assertThat(conta(daRecepcao(lido(p), terceira))).containsExactly("1087.46", "1000.00", "2027-02-14T09:00:00Z");
    }

    /** O gespro dá o pedido por recebido com 0,0001 por entregar. */
    @Test
    void enquantoFaltarUmDecimoDeMilesimoOPedidoNaoEstaRecebido() {
        var p = aCaminho(List.of(doProduto(criarProduto(), "10", "100")));
        var quase = recebido(p, recepcao(chegou(1, "9.9999")));
        assertThat(estado(quase)).isEqualTo("RECEBIDO_PARCIAL");
        assertThat(lista(quase, "linhas", "recebida", "emFalta")).containsExactly(List.of("9.9999", "0.0001"));
        assertThat(estado(recebido(p, recepcao(chegou(1, "0.0001"))))).isEqualTo("RECEBIDO_TOTAL");
    }

    @Test
    void repetirAMesmaRecepcaoEntraUmaVez() throws Exception {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "10", "10")));
        var outro = aCaminho(List.of(doProduto(produto, "10", "10")));
        var r = com(recepcao(chegou(1, "2", "1", "1")), "guia", "GR-1");

        var iguais = aoMesmoTempo(4, i -> receber(p, r));
        assertThat(iguais).extracting(R::estado).containsOnly(201);
        assertThat(iguais).extracting(R::corpo).containsOnly(lido(p));
        assertThat(lido(p).get("recepcoes")).hasSize(1);
        assertThat(saldo(produto)).isEqualTo("1.0000");

        recusa(OPERACAO_JA_REGISTADA, () -> receber(outro, r));
        for (var mudada : List.of(com(r, "data", INICIO.minusMillis(1)), com(r, "armazem", criarArmazem()), com(r, "armazem", null), com(r, "guia", "GR-2"), com(r, "observacoes", "x"), com(r, "linhas", List.of(chegou(1, "2"))),
                com(r, "linhas", List.of(chegou(1, "2", "1", "1"), chegou(1, "1")))))
            recusa(OPERACAO_JA_REGISTADA, () -> receber(p, mudada));
        var gestor = entrarComo("GESTOR");
        recusa(OPERACAO_JA_REGISTADA, () -> pedir("POST", doPedido(p) + "/recepcoes", gestor, r));

        // Nem o armazém parado nem o pedido acabado estragam a repetição.
        recebido(p, recepcao(chegou(1, "9")));
        feito(204, pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null));
        var antes = retrato();
        assertThat(feito(201, receber(p, r)).corpo()).isEqualTo(lido(p));
        assertThat(retrato()).isEqualTo(antes);
    }

    @Test
    void asRecusasNaoDeixamNada() {
        var produto = criarProduto();
        var p = pedido(List.of(doProduto(produto, "10", "10"), livre("2", "5")), "data", "2027-01-14T22:30:00Z");
        encomendado(p);
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> receber(p, recepcao(chegou(1, "1"))));
        expedir(p);
        recebido(p, com(recepcao(chegou(1, "1")), "data", "2027-01-14T22:00:00Z")); // o mesmo dia de Maputo, antes da hora do pedido
        var certa = recepcao(chegou(1, "1"));

        recusa(QUANTIDADE_EXCEDIDA, () -> receber(p, recepcao(chegou(1, "9.0001"))));
        recusa(QUANTIDADE_EXCEDIDA, () -> receber(p, recepcao(chegou(1, "10", "9", "1"))));
        recusa(QUANTIDADE_EXCEDIDA, () -> receber(p, recepcao(chegou(1, "5"), chegou(2, "1"), chegou(1, "4.0001"))));
        recusa(RECEPCAO_ANTERIOR_AO_PEDIDO, () -> receber(p, com(certa, "data", "2027-01-14T21:59:59Z")));
        for (var ma : List.of(chegou(1, "3", "2", "0"), chegou(1, "1", "1", "0.0001"), chegou(1, "0", "0", "0"), chegou(0, "1"), chegou(3, "1"), chegou(1, "1.00001"), com(chegou(1, "1"), "aceite", "-1"), com(chegou(1, "1"), "aceite", null),
                com(chegou(1, "1"), "motivoRejeicao", "x".repeat(501)), com(chegou(1, "1"), "custo", "1")))
            recusa(PEDIDO_INVALIDO, () -> receber(p, recepcao(ma)));
        for (var ma : List.of(com(certa, "data", "2027-01-15T22:00:00Z"), com(certa, "data", null), com(certa, "id", null), com(certa, "linhas", List.of()), com(certa, "linhas", Collections.nCopies(201, chegou(1, "0.01"))),
                com(certa, "guia", "x".repeat(101)), com(certa, "valor", "1"), com(certa, "armazem", null)))
            recusa(PEDIDO_INVALIDO, () -> receber(p, ma));
        recusa(NAO_ENCONTRADO, () -> receber(p, com(certa, "armazem", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> receber(Map.of("id", UUID.randomUUID().toString()), certa));
        var parado = criarArmazem();
        feito(204, pedir("DELETE", "/armazens/" + parado + "/activacao", admin, null));
        recusa(ARMAZEM_INACTIVO, () -> receber(p, com(certa, "armazem", parado)));
        recusa(ARMAZEM_INACTIVO, () -> receber(p, com(recepcao(chegou(2, "1")), "armazem", parado)));
        recebido(p, recepcao(chegou(1, "9")));
    }

    @Test
    void soRejeitadosNaoMexemEmNadaNemMudamOPedido() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "20")));
        var antes = retrato();
        var r = com(recepcao(chegou(1, "5", "0", "5")), "armazem", null);
        var depois = recebido(p, r);
        assertThat(estado(depois)).isEqualTo("EM_TRANSITO");
        assertThat(campos(daRecepcao(depois, r), "comDivergencia", "armazem", "conta")).containsExactly("true", null, null);
        assertThat(retrato().entrySet().stream().filter(t -> !t.getValue().equals(antes.get(t.getKey()))).map(Map.Entry::getKey)).containsExactlyInAnyOrder("recepcao_compra", "recepcao_compra_linha");
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, "fecho-em-falta", MOTIVO));
        // O rejeitado não conta: ainda cabem as cinco.
        assertThat(estado(recebido(p, recepcao(chegou(1, "5"))))).isEqualTo("RECEBIDO_TOTAL");
    }

    @Test
    void fecharEmFaltaNaoLancaNada() {
        var p = aCaminho(List.of(doProduto(criarProduto(), "5", "20")));
        recebido(p, recepcao(chegou(1, "2")));
        recusa(PEDIDO_INVALIDO, () -> passar(p, "fecho-em-falta", Map.of("motivo", " ")));
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, "cancelamento", MOTIVO));
        var contas = colunas("SELECT count(*) FROM conta_pagar");
        var fim = passou(p, "fecho-em-falta", MOTIVO);
        assertThat(campos(fim, "estado", "motivoFim")).containsExactly("FECHADO_EM_FALTA", "O fornecedor deixou de produzir");
        assertThat(colunas("SELECT count(*) FROM conta_pagar")).isEqualTo(contas);
        assertThat(auditoria(id(p))).contains("FECHAR_EM_FALTA");
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> receber(p, recepcao(chegou(1, "1"))));
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(p, "fecho-em-falta", MOTIVO));
        var operador = entrarComo("OPERADOR");
        recusa(SEM_PERMISSAO, () -> pedir("POST", doPedido(p) + "/fecho-em-falta", operador, MOTIVO));
    }

    @Test
    void oQueSeOfereceEntraSemDividaNemNumero() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "4", "25", "desconto", "100"), doProduto(produto, "1", "10")));
        var antes = colunas("SELECT count(*) FROM conta_pagar");
        var oferta = recepcao(chegou(1, "4"));
        assertThat(daRecepcao(recebido(p, oferta), oferta).has("conta")).isFalse();
        assertThat(entradas(oferta)).containsExactly("4.0000 a 0.000000");
        assertThat(colunas("SELECT count(*) FROM conta_pagar")).isEqualTo(antes);
        assertThat(saldo(produto)).isEqualTo("4.0000");
        var resto = recepcao(chegou(2, "1"));
        assertThat(estado(recebido(p, resto))).isEqualTo("RECEBIDO_TOTAL");
        assertThat(partidas(resto)).containsExactly("211 DEBITO 10.00", "44311 DEBITO 1.60", "421 CREDITO 11.60");
    }

    /** Um serviço não pede armazém; se vier, grava-se e confere-se na mesma. */
    @Test
    void oQueNaoControlaStockDeveSeSemMexerNoArmazem() {
        var servico = semStock();
        var p = aCaminho(List.of(doProduto(servico, "4", "10"), livre("1", "10", "taxaIva", "0"), doProduto(criarProduto(), "1", "10")));
        var sem = com(recepcao(chegou(1, "1"), chegou(2, "1")), "armazem", null);
        assertThat(daRecepcao(recebido(p, sem), sem).has("armazem")).isFalse();
        assertThat(entradas(sem)).isEmpty();
        assertThat(porTaxa(sem)).containsExactly("0.16 10.00 1.60", "0 10.00 0.00");
        var dito = recepcao(chegou(1, "1"));
        assertThat(daRecepcao(recebido(p, dito), dito).get("armazem").asString()).isEqualTo(armazem);
        assertThat(entradas(dito)).isEmpty();
        recusa(PEDIDO_INVALIDO, () -> receber(p, com(recepcao(chegou(1, "1"), chegou(3, "1")), "armazem", null)));
        recebido(p, com(recepcao(chegou(1, "1"), chegou(3, "1", "0", "1")), "armazem", null));
    }

    @Test
    void linhasComTaxasDiferentesEOCentimo() {
        var p = aCaminho(List.of(livre("2500", "10", "taxaIva", "0"), livre("2500", "20", "taxaIva", "0.05"), livre("3", "33.33", "desconto", "1")));
        // 10,004 + 20,004 = 30,008: a base é 30,01, e o cêntimo fica na maior.
        var r = recepcao(chegou(1, "1.0004"), chegou(2, "1.0002"));
        recebido(p, r);
        assertThat(porTaxa(r)).containsExactly("0.05 20.01 1.00", "0 10.00 0.00");
        assertThat(partidas(r)).as("um só 44311").containsExactly("211 DEBITO 30.01", "44311 DEBITO 1.00", "421 CREDITO 31.01");
    }

    /** O fim de cada teste confirma que as dívidas somam o pedido. */
    @Test
    void muitasRecepcoesPequenasSomamOPedido() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "3", "33.33", "desconto", "1"), livre("0.7", "0.07", "taxaIva", "0.05"), livre("7", "1.01", "taxaIva", "0")));
        IntStream.range(0, 7).forEach(i -> recebido(p, recepcao(chegou(1, i < 6 ? "0.4285" : "0.429"), chegou(2, "0.1"), chegou(3, "1"))));
        assertThat(estado(lido(p))).isEqualTo("RECEBIDO_TOTAL");
        assertThat(lido(p).get("recepcoes")).hasSize(7);
        assertThat(saldo(produto)).isEqualTo("3.0000");
        assertThat(entradas(recepcaoMaisRecente(p))).as("98,99 ÷ 3").containsExactly("0.4290 a 32.996667");
        var q = aCaminho(List.of(livre("10", "0.01", "taxaIva", "0")));
        var nada = recepcao(chegou(1, "0.4"));
        assertThat(daRecepcao(recebido(q, nada), nada).has("conta")).as("0,004 ainda não se deve").isFalse();
        recebido(q, recepcao(chegou(1, "9.6")));
    }

    private Map<String, Object> recepcaoMaisRecente(Map<String, Object> pedido) {
        return Map.of("id", lido(pedido).get("recepcoes").valueStream().filter(r -> r.get("linhas").get(0).get("aceite").asString().equals("0.4290")).findFirst().orElseThrow().get("id").asString());
    }

    @Test
    void quemRecebeNaoPrecisaDePermissaoDeContasAPagar() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "2", "10")));
        var operador = pessoa("OPERADOR");
        recusa(SEM_PERMISSAO, () -> pedir("POST", "/contas-a-pagar", operador.sessao(), Map.of("id", UUID.randomUUID(), "fornecedor", p.get("fornecedor"), "descricao", "x", "valor", "1", "contaDebito", "63223", "emitidaEm", INICIO, "venceEm", INICIO)));
        for (var quem : List.of(entrarComo("LEITURA"), entrarComo("FINANCEIRO"))) recusa(SEM_PERMISSAO, () -> pedir("POST", doPedido(p) + "/recepcoes", quem, recepcao(chegou(1, "1"))));
        var r = recepcao(chegou(1, "1"));
        var feita = daRecepcao(feito(201, pedir("POST", doPedido(p) + "/recepcoes", operador.sessao(), r)).corpo(), r);
        assertThat(campos(feita, "responsavel", "responsavelNome")).containsExactly(operador.id(), operador.nome());
        assertThat(conta(feita)).startsWith("11.60");
        assertThat(colunas("SELECT criada_por FROM conta_pagar WHERE origem_id = ?::uuid", id(r))).containsExactly(operador.id());
    }

    /** Receber a um fornecedor desactivado entretanto é permitido, e o lançamento leva a data da mercadoria. */
    @Test
    void aDividaLevaADataDaMercadoria() {
        var p = aCaminho(List.of(livre("2", "10")), "data", "2026-12-20T10:00:00Z");
        feito(204, pedir("DELETE", "/fornecedores/" + p.get("fornecedor") + "/activacao", admin, null));
        var r = com(recepcao(chegou(1, "1")), "data", "2026-12-31T21:59:59Z");
        var conta = daRecepcao(recebido(p, r), r).get("conta");
        assertThat(campos(conta, "venceEm")).containsExactly("2027-01-30T21:59:59Z");
        assertThat(conta.get("numero").asString()).startsWith("CP/2026/");
        assertThat(colunas("SELECT l.periodo FROM lancamento l JOIN conta_pagar c ON c.lancamento = l.id WHERE c.origem_id = ?::uuid", id(r))).containsExactly("2026-12");
    }

    /** Só o envio o recusa: o que já se encomendou recebe-se e paga-se. */
    @Test
    void umFornecedorDesactivadoSoNaoRecebePedidosNovos() {
        var a = pedido(List.of(livre("2", "10")));
        encomendado(a);
        var actividade = "/fornecedores/" + a.get("fornecedor") + "/activacao";
        feito(204, pedir("DELETE", actividade, admin, null));
        recusa(FORNECEDOR_INACTIVO, () -> passar(a, "envio", null));
        assertThat(estado(lido(a))).isEqualTo("RASCUNHO");
        feito(204, pedir("PUT", actividade, admin, null));
        passou(a, "envio", null);
        feito(204, pedir("DELETE", actividade, admin, null));
        recusa(DOCUMENTO_NOUTRO_ESTADO, () -> passar(a, "envio", null));
        passou(a, "confirmacao", null);
        passou(a, "transito", null);
        var r = com(recepcao(chegou(1, "1")), "armazem", null);
        var conta = daRecepcao(recebido(a, r), r).get("conta").get("id").asString();
        var banco = criado("/contas-bancarias", Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121")).texto("id");
        criado("/contas-a-pagar/" + conta + "/pagamentos", Map.of("id", UUID.randomUUID(), "valor", "11.60", "pagoEm", INICIO, "meio", "TRANSFERENCIA", "contaBancaria", banco));
    }

    /** Na linha, na resposta, na decisão e no pagamento. O prazo de cada linha da resposta é opcional. */
    @Test
    void asObservacoesVaoAteDoisMilCaracteres() {
        var texto = "x".repeat(2000);
        var fornecedor = criarFornecedor();
        var c = enviada(List.of(fornecedor));
        var convidado = feito(200, responder(c, fornecedor, com(resposta(preco(1, "5", "observacoes", texto)), "observacoes", texto))).corpo().get("convidados").get(0);
        assertThat(campos(convidado, "observacoes")).containsExactly(texto);
        assertThat(campos(convidado.get("linhas").get(0), "observacoes")).containsExactly(texto);

        var ana = pessoa("GESTOR");
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "TODOS", ana)));
        var p = pedido(List.of(livre("1", "10", "observacoes", texto)));
        assertThat(campos(encomendado(p).get("linhas").get(0), "observacoes")).containsExactly(texto);
        passou(p, "envio", null);
        var decidido = feito(200, pedir("POST", doPedido(p) + "/decisao", ana.sessao(), Map.of("nivel", 1, "aprovada", true, "observacoes", texto))).corpo();
        assertThat(campos(decidido.get("niveis").get(0).get("decisoes").get(0), "observacoes")).containsExactly(texto);
        passou(p, "transito", null);
        var r = com(recepcao(com(chegou(1, "1"), "observacoes", texto)), "armazem", null);
        var recepcao = daRecepcao(recebido(p, r), r);
        assertThat(campos(recepcao.get("linhas").get(0), "observacoes")).containsExactly(texto);
        var banco = criado("/contas-bancarias", Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121")).texto("id");
        var pagamento = criado("/contas-a-pagar/" + recepcao.get("conta").get("id").asString() + "/pagamentos",
            Map.of("id", UUID.randomUUID(), "valor", "1", "pagoEm", INICIO, "meio", "TRANSFERENCIA", "contaBancaria", banco, "observacoes", texto)).corpo().get("pagamento");
        assertThat(campos(pagamento, "observacoes")).containsExactly(texto);
    }

    @Test
    void aContaDizDeQuePedidoNasceu() {
        var p = aCaminho(List.of(livre("2", "10")));
        var r = com(recepcao(chegou(1, "1")), "armazem", null);
        var conta = daRecepcao(recebido(p, r), r).get("conta").get("id").asString();
        var lida = feito(200, pedir("GET", "/contas-a-pagar/" + conta, admin, null)).corpo();
        assertThat(campos(lida, "recepcao")).containsExactly(id(r));
        assertThat(lida.get("pedido").propertyNames()).containsExactlyInAnyOrder("id", "numero");
        assertThat(campos(lida.get("pedido"), "id", "numero")).containsExactly(id(p), lido(p).get("numero").asString());
    }

    /** É o do produto de hoje, e não o do dia do pedido. */
    @Test
    void cadaLinhaDizSeOProdutoControlaStock() {
        var ficha = Map.<String, Object>of("sku", "P" + unico(), "nome", "Montagem", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL", "controlaStock", false);
        var produto = criado("/produtos", ficha).texto("id");
        var p = pedido(List.of(doProduto(produto, "1", "10"), livre("1", "10"), doProduto(criarProduto(), "1", "10")));
        assertThat(lista(encomendado(p), "linhas", "controlaStock")).containsExactly(List.of("false"), List.of("false"), List.of("true"));
        feito(200, pedir("PUT", "/produtos/" + produto, admin, com(ficha, "controlaStock", true)));
        assertThat(lista(lido(p), "linhas", "controlaStock")).containsExactly(List.of("true"), List.of("false"), List.of("true"));
    }

    @Test
    void osIndicadoresSeguemOsEstados() {
        var antes = pedir("GET", "/compras/pedidos", admin, null).corpo().get("indicadores");
        var p = aCaminho(List.of(livre("2", "10")));
        assertThat(indicador("emAndamento") - antes.get("emAndamento").asInt()).isEqualTo(1);
        recebido(p, com(recepcao(chegou(1, "1")), "armazem", null));
        assertThat(indicador("emAndamento") - antes.get("emAndamento").asInt()).isEqualTo(1);
        recebido(p, com(recepcao(chegou(1, "1")), "armazem", null));
        assertThat(indicador("emAndamento") - antes.get("emAndamento").asInt()).isZero();
        assertThat(indicador("recebidos") - antes.get("recebidos").asInt()).isEqualTo(1);
    }

    private int indicador(String qual) {
        return pedir("GET", "/compras/pedidos", admin, null).corpo().get("indicadores").get(qual).asInt();
    }
}
