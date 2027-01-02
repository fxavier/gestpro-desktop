package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;

/** Anular e devolver, e quem o pode fazer. */
class DevolverTest extends CenarioDoPos {
    @Test
    void anularDevolveTudoDoCaixaDeQuemAnulaNoDiaSeguinte() {
        var b = balcao();
        var p = comStock("10");
        var servico = produto("controlaStock", false);
        var v = vendida(b, venda(b, List.of(linha(p, "2"), linha(servico, "1")), por("DINHEIRO", "300"), por("MPESA", "48"))).texto("id");
        feito(200, fecharCaixa(b, "1300"));

        var gestor = balcao("GESTOR", "500");
        relogio.agora = INICIO.plusSeconds(240);
        var r = recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> devolver(gestor.quem(), v, devolucao(por("DINHEIRO", "347.99"))));
        assertThat(r.corpo().get("detalhes").get("aDevolver").asString()).isEqualTo("348.00");
        var pedido = devolucao(por("DINHEIRO", "300"), por("MPESA", "48"));
        var a = feito(201, devolver(gestor.quem(), v, pedido));
        assertThat(a.texto("anulada")).isEqualTo("true");
        assertThat(lista(a, "devolucoes", "id", "anulacao", "motivo", "autor", "aprovadaPor", "feitaEm", "total")).containsExactly(
            Arrays.asList(pedido.get("id").toString(), "true", MOTIVO, idDe(gestor.quem()), null, INICIO.plusSeconds(240).toString(), "348.00"));
        var nota = a.corpo().get("devolucoes").get(0).get("notaCredito").asString();
        assertThat(nota).matches("NC/2027/\\d{6}");
        assertThat(saldo(p)).isEqualTo("10.0000");
        assertThat(movimentosDeCaixa(gestor.caixa())).containsExactly("DEVOLUCAO 300.00 Anulação da venda " + a.texto("numero") + " (NC " + nota + ")");
        assertThat(esperado(gestor.caixa())).isEqualTo("200.00");
        assertThat(esperado(b.caixa())).as("o caixa da venda não muda").isEqualTo("1300.00");
        assertThat(feito(200, pedir("GET", "/pos/vendas/" + v, b.quem(), null)).corpo()).isEqualTo(semGaveta(a));

        recusa(VENDA_JA_ANULADA, () -> devolver(gestor.quem(), v, devolucao()));
        recusa(VENDA_JA_ANULADA, () -> devolver(gestor.quem(), v, parte(0, "1", por("CARTAO", "116"))));
        assertThat(valor(String.class, "SELECT operacao || ' ' || (depois ->> 'motivo') FROM registo_auditoria WHERE entidade = 'venda' AND entidade_id = '" + v + "'")).isEqualTo("ANULAR " + MOTIVO);
    }

    /**
     * As taxas têm o seu lugar na ordem das trancas, antes do período e do caixa, também em quem as não lê. Enquanto se importa um
     * pacote, a devolução espera; e espera sem o caixa preso, para não parar quem recebe nele.
     */
    @Test
    void umaDevolucaoAEsperaDasTaxasNaoPrendeOCaixa() throws Exception {
        var b = balcao("GESTOR", "500");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "1")), por("DINHEIRO", "116"))).texto("id");
        var aCredito = com(venda(b, List.of(linha(p, "1")), por("CREDITO", "116")), "cliente", cliente());
        vendida(b, aCredito);
        var presas = new CountDownLatch(1);
        var largar = new CountDownLatch(1);
        // A tranca de quem importa um pacote.
        var importacao = CompletableFuture.runAsync(() -> bd.transaction(t -> {
            t.dsl().fetch("SELECT pg_advisory_xact_lock(hashtext('nucleo:taxas'))");
            presas.countDown();
            esperar(largar);
        }));
        try {
            esperar(presas);
            var devolucao = CompletableFuture.supplyAsync(() -> devolver(b.quem(), v, devolucao(por("DINHEIRO", "116"))));
            assertThat(esperarPorTranca(devolucao)).isTrue();
            var recebimento = CompletableFuture.supplyAsync(() -> pedir("POST", "/faturas/" + aCredito.get("id") + "/recebimentos", b.quem(),
                Map.of("id", UUID.randomUUID(), "valor", "116", "meio", "DINHEIRO", "sessaoCaixa", b.caixa(), "recebidoEm", INICIO)));
            assertThat(recebimento).succeedsWithin(Duration.ofSeconds(10)).satisfies(r -> assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201));
            assertThat(devolucao).isNotDone();
            largar.countDown();
            feito(201, devolucao.get(20, TimeUnit.SECONDS));
        } finally {
            largar.countDown();
        }
        importacao.get(20, TimeUnit.SECONDS);
        assertThat(esperado(b.caixa())).isEqualTo("616.00");
    }

    /** O impulso da gaveta só vem na resposta a quem devolveu. */
    private static tools.jackson.databind.JsonNode semGaveta(R r) {
        var corpo = (tools.jackson.databind.node.ObjectNode) r.corpo().deepCopy();
        assertThat(corpo.remove("abrirGaveta")).isNotNull();
        return corpo;
    }

    @Test
    void devolvemSePartesEDepoisOResto() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "3"), linha(p, "1")), por("DINHEIRO", "464"))).texto("id");
        var uma = feito(201, devolver(b.quem(), v, parte(0, "1", por("DINHEIRO", "116"))));
        assertThat(uma.texto("anulada")).isEqualTo("false");
        assertThat(saldo(p)).isEqualTo("7.0000");
        recusa(NC_EXCEDE_FATURA, () -> devolver(b.quem(), v, parte(0, "2.0001", por("DINHEIRO", "232.01"))));
        recusa(NAO_ENCONTRADO, () -> devolver(b.quem(), v, parte(2, "1", por("DINHEIRO", "116"))));
        var resto = feito(201, devolver(b.quem(), v, devolucao(por("DINHEIRO", "348"))));
        assertThat(lista(resto, "devolucoes", "anulacao", "total")).containsExactly(List.of("false", "116.00"), List.of("true", "348.00"));
        assertThat(saldo(p)).isEqualTo("10.0000");
        assertThat(esperado(b.caixa())).isEqualTo("0.00");
        assertThat(movimentosDeCaixa(b.caixa())).hasSize(3).anyMatch(m -> m.startsWith("DEVOLUCAO 116.00 Devolução da venda ")).anyMatch(m -> m.startsWith("DEVOLUCAO 348.00 Anulação da venda "));
        assertThat(motivosDeStock(v)).containsExactlyInAnyOrder("Devolução", "Anulação", "Anulação");
        assertThat(historicos(v)).satisfiesExactlyInAnyOrder(h -> assertThat(h).doesNotContain("anulação"), h -> assertThat(h).endsWith(" (anulação de " + resto.texto("faturaNumero") + ")"));
    }

    /** Devolver tudo, linha a linha, continua a ser uma devolução: a venda não fica anulada nem se diz que ficou. */
    @Test
    void devolverTudoPorLinhasNaoEAnular() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "2")), por("DINHEIRO", "232"))).texto("id");
        var r = feito(201, devolver(b.quem(), v, parte(0, "2", por("DINHEIRO", "232"))));
        assertThat(r.texto("anulada")).isEqualTo("false");
        assertThat(movimentosDeCaixa(b.caixa())).anyMatch(m -> m.startsWith("DEVOLUCAO 232.00 Devolução da venda "));
        assertThat(motivosDeStock(v)).containsExactly("Devolução");
        assertThat(historicos(v)).singleElement().asString().doesNotContain("anulação");
    }

    /** A primeira palavra do motivo de cada entrada desta venda. */
    private List<String> motivosDeStock(String venda) {
        return bd.fetch("SELECT split_part(motivo, ' ', 1) FROM movimento_stock WHERE documento_tipo = 'DevolucaoVenda' AND motivo LIKE '% ' || (SELECT numero FROM venda WHERE id = '" + venda + "') || ' %'")
            .getValues(0, String.class);
    }

    /** Dos lançamentos que devolveram dinheiro desta venda. */
    private List<String> historicos(String venda) {
        return bd.fetch("SELECT historico FROM lancamento WHERE historico LIKE 'Devolução da nota%' AND documento_id IN (SELECT id FROM nota_credito WHERE fatura = '" + venda + "')").getValues(0, String.class);
    }

    @Test
    void oQueSeDeveAbateSePrimeiroESoSeDevolveOQueSePagou() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, com(venda(b, List.of(linha(p, "2")), por("DINHEIRO", "32"), por("CREDITO", "200")), "cliente", cliente())).texto("id");
        var nada = recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> devolver(b.quem(), v, parte(0, "1", por("DINHEIRO", "1"))));
        assertThat(nada.corpo().get("detalhes").get("aDevolver").asString()).isEqualTo("0.00");
        feito(201, devolver(b.quem(), v, parte(0, "1")));
        assertThat(feito(200, pedir("GET", "/faturas/" + v, admin, null)).texto("emAberto")).isEqualTo("84.00");
        recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> devolver(b.quem(), v, devolucao(por("DINHEIRO", "116"))));
        feito(201, devolver(b.quem(), v, devolucao(por("DINHEIRO", "32"))));
        assertThat(esperado(b.caixa())).isEqualTo("0.00");
    }

    /** O dinheiro sai do caixa onde o autor está a vender, neste Posto, e nunca mais do que lá está. */
    @Test
    void semSessaoPosNestePostoNaoSaiDinheiroMasPodeSairPorCartao() {
        var b = balcao();
        var p = comStock("10");
        var v = vendida(b, venda(b, p)).texto("id");
        var outra = vendida(b, venda(b, p)).texto("id");
        recusa(SESSAO_POS_FECHADA, () -> devolver(admin, v, devolucao(por("DINHEIRO", "116"))));
        var longe = balcao("GESTOR", "500");
        var t = terminal();
        ligar(longe.quem(), t); // o Terminal onde tem sessão ficou sem Posto
        recusa(SESSAO_POS_FECHADA, () -> devolver(longe.quem(), v, devolucao(por("DINHEIRO", "116"))));
        ligar(longe.quem(), longe.terminal());
        feito(201, devolver(longe.quem(), v, devolucao(por("DINHEIRO", "116"))));

        var pobre = balcao("GESTOR", "115.99");
        recusa(SALDO_DE_CAIXA_INSUFICIENTE, () -> devolver(pobre.quem(), outra, devolucao(por("DINHEIRO", "116"))));
        feito(200, fecharCaixa(pobre, "115.99"));
        recusa(SESSAO_POS_FECHADA, () -> devolver(pobre.quem(), outra, devolucao(por("DINHEIRO", "116"))));
        feito(201, devolver(pobre.quem(), outra, devolucao(por("CARTAO", "116"))));
    }

    @Test
    void repetirDaOMesmoMesmoDepoisDeOCaixaFechar() throws Exception {
        var b = balcao("GESTOR", "500");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "4")), por("DINHEIRO", "264"), por("CARTAO", "200"))).texto("id");
        var parcial = parte(0, "1", por("CARTAO", "16"), por("DINHEIRO", "50"), por("DINHEIRO", "50"));
        assertThat(aoMesmoTempo(6, i -> feito(201, devolver(b.quem(), v, parcial)).corpo().toString()).stream().distinct()).hasSize(1);
        var total = devolucao(por("DINHEIRO", "164"), por("CARTAO", "184"));
        assertThat(aoMesmoTempo(6, i -> feito(201, devolver(b.quem(), v, total)).corpo().toString()).stream().distinct()).hasSize(1);
        assertThat(saldo(p)).isEqualTo("10.0000");

        var outraVenda = vendida(b, venda(b, p)).texto("id");
        for (var outro : List.of(com(parcial, "motivo", "Outro motivo"), com(parcial, "linhas", List.of(Map.of("ordem", 0, "quantidade", "2"))), com(parcial, "linhas", null),
            com(parcial, "devolucao", List.of(por("DINHEIRO", "116"))), com(total, "linhas", List.of(Map.of("ordem", 0, "quantidade", "3")))))
            recusa(OPERACAO_JA_REGISTADA, () -> devolver(b.quem(), v, outro));
        recusa(OPERACAO_JA_REGISTADA, () -> devolver(b.quem(), outraVenda, total));
        recusa(OPERACAO_JA_REGISTADA, () -> devolver(admin, v, total));

        feito(200, fecharCaixa(b, "0"));
        var antes = retrato();
        for (var igual : List.of(parcial, total)) assertThat(feito(201, devolver(b.quem(), v, igual)).corpo().get("devolucoes").size()).isEqualTo(2);
        assertThat(retrato()).isEqualTo(antes);
    }

    @Test
    void osCamposErradosRecusamSe() {
        var b = balcao("GESTOR", "0");
        var v = vendida(b, venda(b, comStock("10"))).texto("id");
        var certa = devolucao(por("DINHEIRO", "116"));
        for (var par : List.of(List.of("motivo", "abcd"), List.of("motivo", "    x    "), List.of("motivo", "x".repeat(501)), List.of("linhas", List.of()), List.of("devolucao", List.of(por("CREDITO", "116"))),
            List.of("devolucao", List.of(por("DINHEIRO", "0"))), List.of("linhas", List.of(Map.of("ordem", 200, "quantidade", "1"))), List.of("linhas", List.of(Map.of("ordem", 0, "quantidade", "0")))))
            recusa(PEDIDO_INVALIDO, () -> devolver(b.quem(), v, com(certa, par.get(0), par.get(1))));
        for (var campo : List.of("id", "motivo", "devolucao")) recusa(PEDIDO_INVALIDO, () -> devolver(b.quem(), v, com(certa, campo, null)));
        recusa(PEDIDO_INVALIDO, () -> devolver(b.quem(), v, com(certa, "linhas", List.of(Map.of("ordem", 0, "quantidade", "0.5"), Map.of("ordem", 0, "quantidade", "0.5")))));
        recusa(NAO_ENCONTRADO, () -> devolver(b.quem(), UUID.randomUUID().toString(), certa));
    }

    /** Entra-se só com o PIN, vende-se, e o que falta vem de um supervisor, no mesmo pedido. */
    @Test
    void porPinVendeSeEUmSupervisorAprovaAAnulacaoFicandoOsDois() {
        var palavraPasse = comPin("OPERADOR");
        var operador = idDe(palavraPasse);
        var segredo = PostosDeTeste.da(palavraPasse, dados);
        var t = terminal();
        ligar(palavraPasse, t);
        feito(204, definirArmazem(t, armazem));
        var porPin = feito(201, pedirDe(segredo, "POST", "/sessao/pin", null, Map.of("utilizador", operador, "pin", PIN))).texto("testemunho");
        PostosDeTeste.abriu(porPin, segredo);
        var caixa = abrirCaixa(porPin, t, "100");
        var b = new Balcao(porPin, t, caixa, feito(201, abrirSessao(porPin, t)).texto("id"));
        var p = comStock("10");
        feito(200, pedir("GET", "/pos/produtos?terminal=" + t, porPin, null));
        var v = vendida(b, venda(b, List.of(linha(p, "2")), por("DINHEIRO", "232"))).texto("id");
        feito(200, pedir("GET", "/pos/vendas/" + v, porPin, null));
        feito(200, pedir("GET", "/pos/vendas", porPin, null));
        assertThat(definirPorPin(porPin, t)).isEqualTo(EXIGE_PALAVRA_PASSE);

        var gestor = comPin("GESTOR");
        var outroOperador = comPin("OPERADOR");
        // Primeiro acerta-se o valor, e só depois se pede a quem aprove: uma só vez, e a saber quanto.
        assertThat(detalhe(recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> devolver(porPin, v, parte(0, "1"))), "aDevolver")).isEqualTo("116.00");
        for (var pedido : List.of(devolucao(por("DINHEIRO", "232")), parte(0, "1", por("DINHEIRO", "116")))) {
            var total = pedido.containsKey("linhas") ? "116.00" : "232.00";
            assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolver(porPin, v, pedido)), "total")).isEqualTo(total);
            assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolverComAprovacao(porPin, v, pedido, outroOperador, PIN)), "total")).isEqualTo(total);
            recusa(PIN_ERRADO, () -> devolverComAprovacao(porPin, v, pedido, gestor, "862047"));
        }
        // Um pedido impossível não precisa de quem o aprove.
        var acima = parte(0, "3", por("DINHEIRO", "348"));
        recusa(NC_EXCEDE_FATURA, () -> devolverComAprovacao(porPin, v, acima, gestor, PIN));
        recusa(NC_EXCEDE_FATURA, () -> devolver(porPin, v, acima));

        var parcial = feito(201, devolverComAprovacao(porPin, v, com(parte(0, "1", por("DINHEIRO", "116")), "totalAprovado", "116.00"), gestor, PIN));
        var total = devolucao(por("DINHEIRO", "116"));
        var a = feito(201, devolverComAprovacao(porPin, v, com(total, "totalAprovado", "116.00"), gestor, PIN));
        assertThat(lista(parcial, "devolucoes", "autor", "aprovadaPor")).containsExactly(List.of(operador, idDe(gestor)));
        assertThat(lista(a, "devolucoes", "autor", "aprovadaPor")).containsOnly(List.of(operador, idDe(gestor)));
        assertThat(valor(String.class, "SELECT autor || ' ' || (depois ->> 'aprovadaPor') FROM registo_auditoria WHERE entidade = 'venda' AND entidade_id = '" + v + "'"))
            .isEqualTo(operador + " " + idDe(gestor));
        assertThat(feito(201, devolver(porPin, v, total)).corpo()).as("repetir não precisa de nova aprovação nem do valor").isEqualTo(a.corpo());
        assertThat(esperado(caixa)).as("sai do caixa do operador").isEqualTo("100.00");
        feito(200, fecharCaixa(b, "100"));
    }

    /** Numa venda a crédito não há dinheiro que denuncie a diferença: é o valor da nota que tem de ser o que se aprovou. */
    @Test
    void soSeGravaOValorQueSeAprovouMesmoQueOutraDevolucaoEntrePeloMeio() {
        var b = balcao();
        var gestor = balcao("GESTOR", "500");
        feito(204, pedir("PUT", "/sessao/pin", gestor.quem(), Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)));
        var p = comStock("10");
        var aCredito = vendida(b, com(venda(b, List.of(linha(p, "3")), por("CREDITO", "348")), "cliente", cliente())).texto("id");
        var anular = devolucao();
        assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolver(b.quem(), aCredito, anular)), "total")).isEqualTo("348.00");
        feito(201, devolver(gestor.quem(), aCredito, parte(0, "1")));
        assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolverComAprovacao(b.quem(), aCredito, com(anular, "totalAprovado", "348.00"), gestor.quem(), PIN)), "total")).isEqualTo("232.00");
        var feita = feito(201, devolverComAprovacao(b.quem(), aCredito, com(anular, "totalAprovado", "232.00"), gestor.quem(), PIN));
        assertThat(lista(feita, "devolucoes", "anulacao", "total", "aprovadaPor")).containsExactly(Arrays.asList("false", "116.00", null), List.of("true", "232.00", idDe(gestor.quem())));

        var aPronto = vendida(b, venda(b, List.of(linha(p, "3")), por("DINHEIRO", "348"))).texto("id");
        var tudo = devolucao(por("DINHEIRO", "348"));
        recusa(APROVACAO_NECESSARIA, () -> devolver(b.quem(), aPronto, tudo));
        feito(201, devolver(gestor.quem(), aPronto, parte(0, "1", por("DINHEIRO", "116"))));
        assertThat(detalhe(recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> devolverComAprovacao(b.quem(), aPronto, com(tudo, "totalAprovado", "348.00"), gestor.quem(), PIN)), "aDevolver")).isEqualTo("232.00");
    }

    @Test
    void quemAprovaDizOValorQueViuEQuemTemAPermissaoSoNaoPodeDizerOutro() {
        var b = balcao();
        var gestor = comPin("GESTOR");
        var v = vendida(b, com(venda(b, List.of(linha(comStock("10"), "2")), por("CREDITO", "232")), "cliente", cliente())).texto("id");
        var uma = parte(0, "1");
        for (var visto : Arrays.asList(null, "115.99", "116.01", "232", "0"))
            assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolverComAprovacao(b.quem(), v, com(uma, "totalAprovado", visto), gestor, PIN)), "total")).as("%s", visto).isEqualTo("116.00");
        recusa(APROVACAO_NECESSARIA, () -> devolver(b.quem(), v, com(uma, "totalAprovado", "116.00")));
        for (var mal : List.of("", "116,00", "116.001", "-116", "1.16e2")) recusa(PEDIDO_INVALIDO, () -> devolverComAprovacao(b.quem(), v, com(uma, "totalAprovado", mal), gestor, PIN));
        feito(201, devolverComAprovacao(b.quem(), v, com(uma, "totalAprovado", "116"), gestor, PIN));

        var outra = parte(0, "1");
        assertThat(detalhe(recusa(APROVACAO_NECESSARIA, () -> devolver(gestor, v, com(outra, "totalAprovado", "232.00"))), "total")).isEqualTo("116.00");
        feito(201, devolver(gestor, v, com(outra, "totalAprovado", "116.0")));
    }

    private static String detalhe(R r, String nome) {
        return r.corpo().path("detalhes").path(nome).asString(null);
    }

    private mz.gestpro.contratos.CodigoErro definirPorPin(String quem, String terminal) {
        return pedir("PUT", "/pos/terminais/" + terminal + "/armazem", quem, Map.of("armazem", armazem)).codigo();
    }
}
