package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** O que o operador faz no balcão, pela API. */
class VenderTest extends CenarioDoPos {
    @Autowired TransactionTemplate transaccao;

    @Test
    void umaVendaBaixaOStockEmiteAFacturaReciboLancaEEntraNoCaixa() {
        var b = balcao();
        var arroz = comStock("10");
        var livro = comStock("5", "nome", "Livro", "precoVenda", "250", "categoriaIva", "ISENTA");
        var pedido = venda(b, List.of(linha(arroz, "1.5"), linha(livro, "1")), com(por("CARTAO", "200"), "referencia", " 1234 "), com(por("DINHEIRO", "224.00"), "recebido", "250"));
        var v = vendida(b, pedido);
        assertThat(campos(v.corpo(), "id", "fatura", "faturaTipo", "sessaoPos", "operador", "cliente", "clienteNome", "subtotal", "ivaTotal", "total", "anulada", "vendidaEm"))
            .containsExactly(pedido.get("id").toString(), pedido.get("id").toString(), "FATURA_RECIBO", b.sessao(), idDe(b.quem()), null, "Consumidor Final", "400.00", "24.00", "424.00", "false", INICIO.toString());
        assertThat(v.texto("numero")).matches("VND/2027/\\d{6}");
        assertThat(v.texto("faturaNumero")).matches("FR/2027/\\d{6}");
        assertThat(lista(v, "linhas", "produto", "descricao", "quantidade", "precoUnitario", "desconto", "taxaIva", "motivoIsencao", "subtotal", "iva", "total")).containsExactly(
            java.util.Arrays.asList(arroz, "Arroz 5 kg", "1.5000", "100.00", "0.00", "0.16", null, "150.00", "24.00", "174.00"),
            List.of(livro, "Livro", "1.0000", "250.00", "0.00", "0", "Isento de IVA nos termos do Código do IVA.", "250.00", "0.00", "250.00"));
        assertThat(lista(v, "pagamentos", "meio", "valor", "troco", "referencia")).containsExactly(List.of("CARTAO", "200.00", "0.00", "1234"), java.util.Arrays.asList("DINHEIRO", "224.00", "26.00", null));
        assertThat(v.corpo().get("devolucoes")).isEmpty();
        assertThat(List.of(saldo(arroz), saldo(livro))).containsExactly("8.5000", "4.0000");
        assertThat(movimentosDeCaixa(b.caixa())).containsExactly("VENDA 224.00 Venda " + v.texto("numero"));
        var fatura = feito(200, pedir("GET", "/faturas/" + v.texto("fatura"), admin, null));
        assertThat(campos(fatura.corpo(), "numero", "total", "emAberto")).containsExactly(v.texto("faturaNumero"), "424.00", "0.00");
        assertThat(feito(200, pedir("GET", "/pos/vendas/" + v.texto("id"), b.quem(), null)).corpo()).isEqualTo(v.corpo());
    }

    @Test
    void comParteACreditoSaiUmaFacturaAoCliente() {
        var b = balcao();
        var p = comStock("10");
        var c = cliente();
        var v = vendida(b, com(venda(b, List.of(linha(p, "2")), por("DINHEIRO", "32"), por("CREDITO", "200")), "cliente", c));
        assertThat(campos(v.corpo(), "faturaTipo", "cliente")).containsExactly("FATURA", c);
        assertThat(feito(200, pedir("GET", "/faturas/" + v.texto("fatura"), admin, null)).texto("emAberto")).isEqualTo("200.00");
        assertThat(esperado(b.caixa())).isEqualTo("1032.00");

        recusa(CLIENTE_OBRIGATORIO, () -> vender(b, venda(b, List.of(linha(p, "1")), por("CREDITO", "116"))));
        feito(204, pedir("DELETE", "/clientes/" + cliente() + "/activacao", admin, null));
        var inactivo = cliente();
        feito(204, pedir("DELETE", "/clientes/" + inactivo + "/activacao", admin, null));
        recusa(CLIENTE_NAO_ATIVO, () -> vender(b, com(venda(b, List.of(linha(p, "1")), por("CREDITO", "116")), "cliente", inactivo)));
        assertThat(vendida(b, com(venda(b, p), "cliente", inactivo)).texto("faturaTipo")).as("a pronto não há dívida").isEqualTo("FATURA_RECIBO");
    }

    /** O Posto não manda preço, taxa nem desconto. O preço é o de agora, não o de quando o ecrã o mostrou. */
    @Test
    void oPrecoEATaxaSaoOsDoProdutoENaoHaDesconto() {
        var b = balcao();
        var p = comStock("10");
        for (var intruso : List.of("precoUnitario", "taxaIva", "desconto"))
            recusa(PEDIDO_INVALIDO, () -> vender(b, venda(b, List.of(com(linha(p, "1"), intruso, "1")), por("DINHEIRO", "116"))));
        for (var desconto : List.of("0.01", "10", "100", "101", "-1")) recusa(PEDIDO_INVALIDO, () -> vender(b, venda(b, List.of(com(linha(p, "1"), "descontoPercentagem", desconto)), por("DINHEIRO", "116"))));
        vendida(b, venda(b, List.of(com(linha(p, "1"), "descontoPercentagem", "0.00")), por("DINHEIRO", "116")));

        var sku = feito(200, pedir("GET", "/produtos/" + p, admin, null)).texto("sku");
        feito(200, pedir("PUT", "/produtos/" + p, admin, Map.of("sku", sku, "nome", "Arroz", "unidadeMedida", "un", "precoVenda", "200", "categoriaIva", "REDUZIDA")));
        var r = recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> vender(b, venda(b, p)));
        assertThat(r.corpo().get("detalhes").get("total").asString()).isEqualTo("210.00");
        assertThat(vendida(b, venda(b, List.of(linha(p, "1")), por("DINHEIRO", "210"))).texto("total")).isEqualTo("210.00");
    }

    @Test
    void oTrocoSoSaiDoDinheiroENuncaENegativo() {
        var b = balcao();
        var p = comStock("10");
        for (var pagamento : List.of(com(por("CARTAO", "116"), "recebido", "120"), com(por("CARTAO", "116"), "recebido", "116"), com(por("DINHEIRO", "116"), "recebido", "115.99")))
            recusa(PEDIDO_INVALIDO, () -> vender(b, venda(b, List.of(linha(p, "1")), pagamento)));
        recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> vender(b, venda(b, List.of(linha(p, "1")), por("DINHEIRO", "120"))));
        recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> vender(b, venda(b, List.of(linha(p, "1")), por("CARTAO", "115.99"))));
        assertThat(lista(vendida(b, venda(b, List.of(linha(p, "1")), com(por("DINHEIRO", "116"), "recebido", "116"))), "pagamentos", "troco")).containsExactly(List.of("0.00"));
    }

    @Test
    void oQueNaoSePodeVenderRecusaSeSemDeixarRasto() {
        var b = balcao();
        var pouco = comStock("1");
        var r = recusa(STOCK_INSUFICIENTE, () -> vender(b, venda(b, List.of(linha(pouco, "1.0001")), por("CARTAO", "116.01"))));
        assertThat(campos(r.corpo().get("detalhes"), "produto", "disponivel", "pedido")).containsExactly(pouco, "1.0000", "1.0001");
        // Duas linhas do mesmo produto somam-se.
        recusa(STOCK_INSUFICIENTE, () -> vender(b, venda(b, List.of(linha(pouco, "0.5"), linha(pouco, "0.6")), por("CARTAO", "127.60"))));
        var inactivo = comStock("5");
        feito(204, pedir("DELETE", "/produtos/" + inactivo + "/activacao", admin, null));
        recusa(PRODUTO_INACTIVO, () -> vender(b, venda(b, inactivo)));
        recusa(NAO_ENCONTRADO, () -> vender(b, venda(b, UUID.randomUUID().toString())));
        recusa(NAO_ENCONTRADO, () -> vender(b, com(venda(b, pouco), "cliente", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> vender(b, com(venda(b, pouco), "sessaoPos", UUID.randomUUID())));

        feito(204, pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null));
        recusa(ARMAZEM_INACTIVO, () -> vender(b, venda(b, pouco)));
        feito(204, pedir("PUT", "/armazens/" + armazem + "/activacao", admin, null));
        assertThat(vender(new Balcao(entrarComo("FINANCEIRO"), "", "", b.sessao()), venda(b, pouco)).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void osCamposErradosDizemQuaisSao() {
        var b = balcao();
        var p = comStock("5");
        var certa = venda(b, p);
        for (var campo : List.of("id", "sessaoPos", "linhas", "pagamentos")) campoErrado(b, com(certa, campo, null), campo);
        campoErrado(b, com(certa, "linhas", List.of()), "linhas");
        campoErrado(b, com(certa, "linhas", Collections.nCopies(201, linha(p, "1"))), "linhas");
        campoErrado(b, com(certa, "pagamentos", List.of()), "pagamentos");
        campoErrado(b, com(certa, "pagamentos", Collections.nCopies(11, por("DINHEIRO", "1"))), "pagamentos");
        for (var quantidade : List.of("0", "0.0000", "-1", "1.00001", "x", "12345678901")) campoErrado(b, com(certa, "linhas", List.of(linha(p, quantidade))), "linhas[0].quantidade");
        for (var valor : List.of("-1", "1.005", "x")) campoErrado(b, com(certa, "pagamentos", List.of(por("DINHEIRO", valor))), "pagamentos[0].valor");
        campoErrado(b, com(certa, "pagamentos", List.of(por("CHEQUE", "116"))), "pagamentos[0].meio");
        campoErrado(b, com(certa, "pagamentos", List.of(com(por("CARTAO", "116"), "referencia", "x".repeat(101)))), "pagamentos[0].referencia");
        assertThat(vender(b, com(certa, "pagamentos", List.of(por("DINHEIRO", "116"), por("CARTAO", "0")))).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    private void campoErrado(Balcao b, Map<String, Object> pedido, String campo) {
        var r = recusa(PEDIDO_INVALIDO, () -> vender(b, pedido));
        assertThat(r.corpo().get("campos").propertyNames()).as("%s", campo).containsExactly(campo);
    }

    @Test
    void umServicoVendeSeSemStock() {
        var b = balcao();
        var servico = produto("nome", "Entrega", "controlaStock", false);
        var p = comStock("5");
        vendida(b, venda(b, List.of(linha(servico, "3"), linha(p, "1")), por("DINHEIRO", "464")));
        assertThat(saldo(servico)).isNull();
        assertThat(saldo(p)).isEqualTo("4.0000");
    }

    @Test
    void soSeVendeNoPostoDoTerminalEComAsDuasSessoesAbertas() {
        var b = balcao();
        var p = comStock("9");
        var outro = entrarComo("OPERADOR");
        ligar(outro, b.terminal());
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> vender(b, venda(b, p)));
        ligar(b.quem(), b.terminal());
        vendida(b, venda(b, p));

        feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", b.quem(), null));
        recusa(SESSAO_POS_FECHADA, () -> vender(b, venda(b, p)));
        var depois = new Balcao(b.quem(), b.terminal(), b.caixa(), feito(201, abrirSessao(b.quem(), b.terminal())).texto("id"));
        feito(200, fecharCaixa(depois, "1116"));
        recusa(SESSAO_POS_FECHADA, () -> vender(depois, venda(depois, List.of(linha(p, "1")), por("CARTAO", "116"))));
    }

    @Test
    void repetirOPedidoDaAMesmaVendaMesmoDepoisDeOCaixaFechar() {
        var b = balcao();
        var p = comStock("9");
        var pedido = com(venda(b, List.of(linha(p, "2")), com(por("DINHEIRO", "132"), "recebido", "150"), com(por("MPESA", "100"), "referencia", "A1")), "cliente", cliente());
        var v = vendida(b, pedido);
        var outroTroco = com(pedido, "pagamentos", List.of(por("DINHEIRO", "132.00"), com(por("MPESA", "100.0"), "referencia", "A1")), "linhas", List.of(linha(p, "2.0000")));
        var antes = retrato();
        for (var igual : List.of(pedido, outroTroco)) assertThat(vendida(b, igual).corpo()).isEqualTo(v.corpo());
        assertThat(retrato()).isEqualTo(antes);

        for (var outra : List.of(com(pedido, "linhas", List.of(linha(p, "1"), linha(p, "1"))), com(pedido, "cliente", null), com(pedido, "sessaoPos", UUID.randomUUID()),
            com(pedido, "pagamentos", List.of(por("DINHEIRO", "132"), com(por("MPESA", "100"), "referencia", "A2"))), com(pedido, "pagamentos", List.of(por("DINHEIRO", "232")))))
            recusa(OPERACAO_JA_REGISTADA, () -> vender(b, outra));
        var outro = balcao();
        recusa(OPERACAO_JA_REGISTADA, () -> vender(outro, pedido));

        feito(200, fecharCaixa(b, "0"));
        ligar(admin, b.terminal());
        assertThat(vendida(b, pedido).corpo()).as("com o caixa fechado e o Terminal noutro Posto").isEqualTo(v.corpo());
    }

    @Test
    void oMesmoPedidoAoMesmoTempoDaUmaSoVenda() throws Exception {
        var b = balcao();
        var p = comStock("1"); // só chega para uma
        var pedido = venda(b, p);
        assertThat(aoMesmoTempo(8, i -> vendida(b, pedido).corpo().toString()).stream().distinct()).hasSize(1);
        assertThat(saldo(p)).isEqualTo("0.0000");
        assertThat(movimentosDeCaixa(b.caixa())).hasSize(1);
    }

    /** Um id que já é de uma factura passada fora do POS não serve para uma venda. */
    @Test
    void oIdDeUmaFacturaDaFaturacaoRecusaSe() {
        var b = balcao();
        var p = comStock("5");
        var id = UUID.randomUUID();
        feito(201, pedir("POST", "/faturas", admin, Map.of("id", id, "cliente", cliente(), "dataEmissao", INICIO, "dataVencimento", INICIO, "linhas",
            List.of(Map.of("descricao", "Cimento", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16")))));
        recusa(FATURA_JA_EMITIDA, () -> vender(b, com(venda(b, p), "id", id)));
    }

    @Test
    void procuraSeParaVenderComODisponivelDoArmazemDoTerminal() {
        var b = balcao();
        var marca = "Zimbro" + unico();
        var codigo = "560" + unico();
        var p = comStock("7.5", "nome", marca + " maduro", "codigoBarras", codigo, "precoVenda", "12.5");
        var servico = produto("nome", marca + " entrega", "controlaStock", false);
        var inactivo = produto("nome", marca + " velho");
        feito(204, pedir("DELETE", "/produtos/" + inactivo + "/activacao", admin, null));
        var r = procurar(b, "&pesquisa=" + marca);
        assertThat(lista(r, "itens", "id", "nome", "unidadeMedida", "precoVenda", "taxaIva", "codigoBarras", "disponivel")).containsExactly(
            java.util.Arrays.asList(servico, marca + " entrega", "un", "100.00", "0.16", null, null), List.of(p, marca + " maduro", "un", "12.50", "0.16", codigo, "7.5000"));
        assertThat(lista(procurar(b, "&pesquisa=" + codigo), "itens", "id")).containsExactly(List.of(p));
        assertThat(lista(procurar(b, "&pesquisa=" + codigo.substring(0, 11)), "itens", "id")).isEmpty();

        feito(204, definirArmazem(b.terminal(), criarArmazem()));
        assertThat(lista(procurar(b, "&pesquisa=" + codigo), "itens", "disponivel")).as("noutro armazém não há").containsExactly(List.of("0.0000"));
        assertThat(procurar(b, "").corpo().get("itens").size()).isBetween(1, 50);
        assertThat(pedir("GET", "/pos/produtos?terminal=" + terminal(), b.quem(), null).codigo()).isEqualTo(TERMINAL_SEM_ARMAZEM);
        for (var errado : List.of("", "?terminal=x", "?terminal=" + b.terminal() + "&pesquisa=" + "x".repeat(101), "?terminal=" + b.terminal() + "&pesquisa=%00"))
            assertThat(pedir("GET", "/pos/produtos" + errado, b.quem(), null).codigo()).as(errado).isEqualTo(PEDIDO_INVALIDO);
    }

    private R procurar(Balcao b, String filtro) {
        return feito(200, pedir("GET", "/pos/produtos?terminal=" + b.terminal() + filtro, b.quem(), null));
    }

    @Test
    void asVendasListamSeDaMaisRecenteEProcuramSePeloTalaoOuPeloCliente() {
        var b = balcao();
        var outro = balcao();
        var p = comStock("9");
        var c = cliente();
        var nome = feito(200, pedir("GET", "/clientes/" + c, admin, null)).texto("nome");
        var primeira = vendida(b, com(venda(b, p), "cliente", c));
        relogio.agora = INICIO.plusSeconds(60);
        var segunda = vendida(b, venda(b, p));
        vendida(outro, venda(outro, p));
        feito(201, devolver(admin, primeira.texto("id"), devolucao(por("CARTAO", "116"))));

        var doCaixa = listar(b, "?sessaoCaixa=" + b.caixa());
        assertThat(doCaixa.corpo().get("total").asInt()).isEqualTo(2);
        assertThat(lista(doCaixa, "itens", "id", "numero", "faturaNumero", "clienteNome", "vendidaEm", "total", "anulada")).containsExactly(resumo(segunda, "Consumidor Final", "false"), resumo(primeira, nome, "true"));
        for (var texto : List.of(nome.toUpperCase(), primeira.texto("numero"), primeira.texto("faturaNumero").toLowerCase()))
            assertThat(lista(listar(b, "?pesquisa=" + url(texto)), "itens", "id")).as(texto).containsExactly(List.of(primeira.texto("id")));
        assertThat(lista(listar(b, "?pagina=1&sessaoCaixa=" + b.caixa()), "itens", "id")).isEmpty();
        assertThat(lista(listar(b, "?pesquisa=" + url("100%")), "itens", "id")).isEmpty();
        for (var errado : List.of("?pagina=-1", "?pagina=100001", "?pagina=x", "?sessaoCaixa=x", "?pesquisa=" + "x".repeat(101)))
            assertThat(pedir("GET", "/pos/vendas" + errado, b.quem(), null).codigo()).as(errado).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("GET", "/pos/vendas/" + UUID.randomUUID(), b.quem(), null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    private R listar(Balcao b, String filtro) {
        return feito(200, pedir("GET", "/pos/vendas" + filtro, b.quem(), null));
    }

    private static List<String> resumo(R v, String cliente, String anulada) {
        return List.of(v.texto("id"), v.texto("numero"), v.texto("faturaNumero"), cliente, v.texto("vendidaEm"), v.texto("total"), anulada);
    }

    /** O fecho espera pela venda a meio e conta-a. */
    @Test
    void oFechoDoCaixaEsperaPelaVendaAMeioEContaA() throws Exception {
        var b = balcao();
        var p = comStock("9");
        for (var tabela : List.of("saldo_stock", "venda")) {
            var outro = tabela.equals("venda") ? balcao() : b;
            var r = aMeio(() -> vender(outro, venda(outro, p)), tabela, () -> fecharCaixa(outro, "1116"));
            feito(201, r.primeiro());
            assertThat(r.esperou()).as(tabela).isTrue();
            assertThat(campos(feito(200, r.segundo()).corpo(), "totalEntradas", "esperado", "diferenca")).as(tabela).containsExactly("116.00", "1116.00", "0.00");
        }
    }

    /**
     * As trancas de {@code Vendas.preparar} (o documento, e a seguir as taxas de IVA) vêm antes das sessões: uma venda parada
     * nelas não prende o caixa. Ao contrário, quem as tivesse e quisesse o caixa ficava num impasse.
     */
    @Test
    void aVendaPreparaODocumentoAntesDeTrancarAsSessoes() {
        for (var tranca : List.of("hashtextextended('fatura:%s', 0)", "hashtext('nucleo:taxas')")) {
            var b = balcao();
            var pedido = venda(b, comStock("9"));
            var venda = new CompletableFuture<R>();
            transaccao.executeWithoutResult(t -> {
                bd.fetch("SELECT pg_advisory_xact_lock(" + tranca.formatted(pedido.get("id")) + ")");
                CompletableFuture.supplyAsync(() -> vender(b, pedido)).thenAccept(venda::complete);
                assertThat(esperarPorTranca(venda)).as(tranca).isTrue();
                feito(200, CompletableFuture.supplyAsync(() -> fecharCaixa(b, "1000")).orTimeout(10, TimeUnit.SECONDS).join());
                assertThat(venda).as(tranca).isNotDone();
            });
            assertThat(venda.orTimeout(20, TimeUnit.SECONDS).join().codigo()).as(tranca).isEqualTo(SESSAO_POS_FECHADA);
        }
    }

    /** Ao contrário: quem chega com o fecho a meio espera e é recusado, mesmo que pague tudo com cartão. */
    @Test
    void aVendaEsperaPeloFechoAMeioERecusaSe() throws Exception {
        for (var meio : List.of("DINHEIRO", "CARTAO")) {
            var b = balcao();
            var p = comStock("9");
            var r = aMeio(() -> fecharCaixa(b, "1000"), "sessao_caixa", () -> vender(b, venda(b, List.of(linha(p, "1")), por(meio, "116"))));
            feito(200, r.primeiro());
            assertThat(r.esperou()).as(meio).isTrue();
            assertThat(r.segundo().codigo()).as(meio).isEqualTo(SESSAO_POS_FECHADA);
            assertThat(saldo(p)).isEqualTo("9.0000");
        }
    }
}
