package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadorAutenticado.Aprovador;
import mz.gestpro.contratos.UtilizadorAutenticado.Origem;
import mz.gestpro.faturacao.Vendas;
import mz.gestpro.faturacao.Vendas.Meio;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A mesma venda mexida pelos dois lados: no POS, e na Faturação pelas notas e pelos recebimentos da sua factura. */
class PosComFaturacaoTest extends CenarioDoPos {
    @Autowired VendasDoPos servico;

    private R creditar(String fatura, String quantidade) {
        return pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura, "motivo", "Pela Faturação", "dataEmissao", INICIO, "linhas",
            List.of(Map.of("ordem", 0, "quantidade", quantidade))));
    }

    private R liquidar(String quem, String nota, String caixa) {
        return pedir("POST", "/notas-credito/" + nota + "/liquidacao", quem, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa));
    }

    private R cancelar(String nota) {
        return pedir("POST", "/notas-credito/" + nota + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"));
    }

    private static Map<String, Object> recebimento(String caixa, String valor) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "recebidoEm", INICIO, "meio", "DINHEIRO", "sessaoCaixa", caixa);
    }

    private R receber(String quem, String fatura, String caixa, String valor) {
        return pedir("POST", "/faturas/" + fatura + "/recebimentos", quem, recebimento(caixa, valor));
    }

    private R anularRecebimento(String quem, String recebimento, String caixa) {
        return pedir("POST", "/recebimentos/" + recebimento + "/anulacao", quem, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa));
    }

    private String emAberto(String fatura) {
        return feito(200, pedir("GET", "/faturas/" + fatura, admin, null)).texto("emAberto");
    }

    /** Duas unidades, 232,00, sem pagar nada. */
    private Map<String, Object> aCredito(Balcao b, String produto, String cliente) {
        return com(venda(b, List.of(linha(produto, "2")), por("CREDITO", "232")), "cliente", cliente);
    }

    /** Se se anulasse, ao cancelar depois a nota ficava uma unidade facturada que já ninguém podia devolver. */
    @Test
    void comUmaNotaPorLiquidarNaoSeAnula() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "3")), por("DINHEIRO", "348"))).texto("id");
        var nota = feito(201, creditar(v, "1")).texto("id");
        recusa(VENDA_COM_NOTA_CREDITO, () -> devolver(b.quem(), v, devolucao(por("DINHEIRO", "232"))));
        feito(201, devolver(b.quem(), v, parte(0, "1", por("DINHEIRO", "116"))));
        feito(200, cancelar(nota));
        feito(201, devolver(b.quem(), v, devolucao(por("DINHEIRO", "232"))));
        assertThat(saldo(p)).isEqualTo("10.0000");
        assertThat(esperado(b.caixa())).isEqualTo("0.00");
    }

    /** Também quando a nota já credita tudo: diz-se o que falta fazer, e não que não há nada a creditar. */
    @Test
    void aNotaDaFaturacaoNaoRepoeStockESoOPosORepoe() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, venda(b, List.of(linha(p, "3")), por("DINHEIRO", "348"))).texto("id");
        var nota = feito(201, creditar(v, "1")).texto("id");
        feito(200, liquidar(b.quem(), nota, b.caixa()));
        assertThat(saldo(p)).as("a nota da Faturação não mexe em stock").isEqualTo("7.0000");
        recusa(NC_EXCEDE_FATURA, () -> devolver(b.quem(), v, parte(0, "3", por("DINHEIRO", "348"))));
        assertThat(feito(201, devolver(b.quem(), v, devolucao(por("DINHEIRO", "232")))).texto("anulada")).isEqualTo("true");
        assertThat(saldo(p)).isEqualTo("9.0000");
        assertThat(esperado(b.caixa())).isEqualTo("0.00");
        recusa(NOTA_JA_TERMINADA, () -> cancelar(nota));

        var outra = vendida(b, venda(b, p)).texto("id");
        feito(201, creditar(outra, "1"));
        recusa(VENDA_COM_NOTA_CREDITO, () -> devolver(b.quem(), outra, devolucao()));
    }

    /** O mesmo dinheiro não sai duas vezes do caixa. */
    @Test
    void umRecebimentoJaDevolvidoNaoSeAnula() {
        var b = balcao("GESTOR", "1000");
        var p = comStock("10");
        var v = vendida(b, aCredito(b, p, cliente())).texto("id");
        var primeiro = feito(201, receber(b.quem(), v, b.caixa(), "116")).texto("id");
        var segundo = feito(201, receber(b.quem(), v, b.caixa(), "116")).texto("id");
        feito(201, devolver(b.quem(), v, parte(0, "1", por("DINHEIRO", "116"))));
        feito(200, anularRecebimento(b.quem(), primeiro, b.caixa()));
        assertThat(emAberto(v)).as("fica a dever a unidade que levou").isEqualTo("116.00");
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anularRecebimento(b.quem(), segundo, b.caixa()));
        assertThat(feito(201, devolver(b.quem(), v, devolucao())).texto("anulada")).isEqualTo("true");
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anularRecebimento(b.quem(), segundo, b.caixa()));
        assertThat(esperado(b.caixa())).isEqualTo("1000.00");
        assertThat(emAberto(v)).isEqualTo("0.00");
    }

    /** O que se pagou no balcão também conta para o que se devolveu. */
    @Test
    void oQueSePagouNaVendaContaAntesDoRecebimento() {
        var b = balcao("GESTOR", "1000");
        var v = vendida(b, com(venda(b, List.of(linha(comStock("10"), "2")), por("DINHEIRO", "116"), por("CREDITO", "116")), "cliente", cliente())).texto("id");
        var recebido = feito(201, receber(b.quem(), v, b.caixa(), "116")).texto("id");
        feito(201, devolver(b.quem(), v, parte(0, "1", por("DINHEIRO", "116"))));
        feito(200, anularRecebimento(b.quem(), recebido, b.caixa()));
        assertThat(emAberto(v)).isEqualTo("116.00");
        assertThat(esperado(b.caixa())).isEqualTo("1000.00");
    }

    /** Pedidos opostos sobre a mesma factura: o segundo espera pelo primeiro e recusa-se. */
    @Test
    void doisPedidosOpostosSobreAMesmaFacturaNaoPassamOsDois() throws Exception {
        var b = balcao("GESTOR", "10000");
        var p = comStock("100");
        for (var devolvePrimeiro : List.of(true, false)) {
            var paga = vendida(b, aCredito(b, p, cliente())).texto("id");
            var recebido = feito(201, receber(b.quem(), paga, b.caixa(), "232")).texto("id");
            Supplier<R> anularVenda = () -> devolver(b.quem(), paga, devolucao(por("DINHEIRO", "232"))), anularRecebimento = () -> anularRecebimento(b.quem(), recebido, b.caixa());
            umaSo(devolvePrimeiro ? aMeio(anularVenda, "venda_devolucao", anularRecebimento) : aMeio(anularRecebimento, "recebimento_anulacao", anularVenda),
                devolvePrimeiro ? RECEBIMENTO_JA_DEVOLVIDO : PAGAMENTOS_NAO_BATEM_TOTAL);

            var outra = vendida(b, venda(b, p)).texto("id");
            Supplier<R> anular = () -> devolver(b.quem(), outra, devolucao(por("DINHEIRO", "116"))), creditar = () -> creditar(outra, "1");
            umaSo(devolvePrimeiro ? aMeio(anular, "venda_devolucao", creditar) : aMeio(creditar, "nota_credito", anular), devolvePrimeiro ? NC_EXCEDE_FATURA : VENDA_COM_NOTA_CREDITO);
        }
    }

    private static void umaSo(Cruzados c, CodigoErro recusa) {
        assertThat(c.primeiro().estado()).as("%s", c.primeiro().corpo()).isBetween(200, 201);
        assertThat(c.esperou()).isTrue();
        assertThat(c.segundo().codigo()).isEqualTo(recusa);
    }

    /** O dinheiro que a Faturação recebe ou devolve é o da gaveta que está à frente de quem o faz. */
    @Test
    void naFaturacaoODinheiroSoEntraESaiDaGavetaDestePosto() {
        var aqui = balcao("GESTOR", "1000");
        var longe = balcao("GESTOR", "1000");
        var c = cliente();
        var v = vendida(aqui, aCredito(aqui, comStock("10"), c)).texto("id");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> receber(aqui.quem(), v, longe.caixa(), "232"));
        var recebido = feito(201, receber(aqui.quem(), v, aqui.caixa(), "232")).texto("id");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> anularRecebimento(aqui.quem(), recebido, longe.caixa()));
        var nota = feito(201, creditar(v, "1")).texto("id");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> liquidar(aqui.quem(), nota, longe.caixa()));
        feito(200, liquidar(aqui.quem(), nota, aqui.caixa()));

        var debito = feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", c, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias", "dataEmissao", INICIO,
            "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16"))))).texto("id");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> pedir("POST", "/notas-debito/" + debito + "/recebimentos", aqui.quem(), recebimento(longe.caixa(), "116")));
        var juros = feito(201, pedir("POST", "/notas-debito/" + debito + "/recebimentos", aqui.quem(), recebimento(aqui.caixa(), "116"))).texto("id");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> anularRecebimento(aqui.quem(), juros, longe.caixa()));
        feito(200, anularRecebimento(aqui.quem(), juros, aqui.caixa()));
        assertThat(esperado(longe.caixa())).isEqualTo("1000.00");
        assertThat(esperado(aqui.caixa())).isEqualTo("1116.00");

        // Um caixa cujo Terminal ficou sem Posto não é de ninguém.
        var porPagar = vendida(longe, aCredito(longe, comStock("10"), c)).texto("id");
        ligar(longe.quem(), terminal());
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> receber(longe.quem(), porPagar, longe.caixa(), "1"));
    }

    @Test
    void aVendaACreditoAcimaDoLimiteAvisaENaoBloqueia() {
        var b = balcao();
        var p = comStock("20");
        var c = cliente("limiteCredito", "232");
        assertThat(vendida(b, aCredito(b, p, c)).corpo().has("avisoDeCredito")).as("igual ao limite não avisa").isFalse();
        var acima = vendida(b, com(venda(b, List.of(linha(p, "1")), por("DINHEIRO", "100"), por("CREDITO", "16")), "cliente", c));
        assertThat(campos(acima.corpo().get("avisoDeCredito"), "utilizado", "limite")).containsExactly("248.00", "232.00");
        assertThat(feito(200, pedir("GET", "/pos/vendas/" + acima.texto("id"), b.quem(), null)).corpo().has("avisoDeCredito")).isFalse();
        assertThat(vendida(b, com(venda(b, p), "cliente", c)).corpo().has("avisoDeCredito")).as("a pronto não se dá crédito").isFalse();
        assertThat(vendida(b, aCredito(b, p, cliente())).corpo().has("avisoDeCredito")).as("sem limite").isFalse();

        var fatura = feito(201, pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", c, "dataEmissao", INICIO, "dataVencimento", INICIO, "linhas",
            List.of(Map.of("descricao", "Cimento", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16")))));
        assertThat(campos(fatura.corpo().get("avisoDeCredito"), "utilizado", "limite")).containsExactly("364.00", "232.00");
        assertThat(feito(200, pedir("GET", "/faturas/" + fatura.texto("id"), admin, null)).corpo().has("avisoDeCredito")).isFalse();
    }

    /** Nenhum papel de origem anula sem ter os meios: por isso se pergunta ao serviço. */
    @Test
    void cadaMeioPedeASuaPermissaoAQuemDevolveOuAQuemAprova() {
        var b = balcao("GESTOR", "500");
        var p = comStock("10");
        var v = UUID.fromString(vendida(b, venda(b, List.of(linha(p, "4")), por("DINHEIRO", "464"))).texto("id"));
        for (var meio : List.of(Meio.DINHEIRO, Meio.CARTAO)) {
            var dele = meio == Meio.DINHEIRO ? "caixa:operar" : "financas:banca:escrita";
            var outra = meio == Meio.DINHEIRO ? "financas:banca:escrita" : "caixa:operar";
            var supervisor = new Aprovador(UUID.fromString(idDe(admin)), Set.of(dele));
            for (var aprovador : Stream.of(Optional.<Aprovador>empty(), Optional.of(new Aprovador(supervisor.id(), Set.of(outra)))).toList()) {
                var antes = retrato();
                assertThatThrownBy(() -> servico.devolver(v, umaPor(meio), autor(b, outra, aprovador))).as("%s", meio).hasMessage(MEIO_PAGAMENTO_SEM_PERMISSAO.name())
                    .asInstanceOf(type(Recusa.class)).extracting(Recusa::detalhes).as("quem aprova vê o valor").isEqualTo(Map.of("total", "116.00"));
                assertThat(retrato()).isEqualTo(antes);
            }
            assertThat(aprovadaPor(v, umaPor(meio), autor(b, dele, Optional.of(supervisor)))).as("tem-na quem devolve: não foi preciso aprovar").isNull();
            assertThat(aprovadaPor(v, umaPor(meio), autor(b, outra, Optional.of(supervisor)))).isEqualTo(supervisor.id());
        }
        assertThat(saldo(p)).isEqualTo("10.0000");
    }

    private UUID aprovadaPor(UUID venda, VendasDoPos.Devolucao pedido, UtilizadorAutenticado autor) {
        return servico.devolver(venda, pedido, autor).devolucoes().stream().map(d -> d.dados()).filter(d -> d.getId().equals(pedido.id())).findFirst().orElseThrow().getAprovadaPor();
    }

    private static VendasDoPos.Devolucao umaPor(Meio meio) {
        return new VendasDoPos.Devolucao(UUID.randomUUID(), MOTIVO, List.of(new Vendas.LinhaACreditar(0, new BigDecimal("1.0000"))), List.of(new Vendas.Pagamento(meio, new BigDecimal("116.00"))), new BigDecimal("116.00"));
    }

    private UtilizadorAutenticado autor(Balcao b, String permissaoDoMeio, Optional<Aprovador> aprovador) {
        return new UtilizadorAutenticado(UUID.fromString(idDe(b.quem())), "x", "X", Set.of(), Set.of("vendas:devolucoes:processar", permissaoDoMeio), UUID.fromString(postoDe(b.quem())),
            Origem.PALAVRA_PASSE, aprovador);
    }
}
