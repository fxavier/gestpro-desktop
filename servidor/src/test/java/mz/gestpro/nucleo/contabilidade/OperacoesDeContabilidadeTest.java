package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.nucleo.Lancamentos.Lado.CREDITO;
import static mz.gestpro.nucleo.Lancamentos.Lado.DEBITO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TesteDoServidor
@TestPropertySource(properties = "teste.contexto=lancamentos")
class OperacoesDeContabilidadeTest {
    @LocalServerPort int porto;
    @Value("${gestpro.dados}") String dados;
    @Autowired Ficheiros ficheiros;
    @Autowired Lancamentos lancamentos;
    @Autowired PlatformTransactionManager gestor;
    ApiDeTeste api;

    @BeforeEach
    void entrar() throws Exception {
        api = new ApiDeTeste(dados, porto, ficheiros);
    }

    @AfterEach
    void sair() {
        api.close();
    }

    @Test
    void oLancamentoTemAFormaDoContrato() throws Exception {
        var id = registar("2002-06-30T22:30:00.120Z", new Partida("411", DEBITO, new BigDecimal("116"), "clientes"),
            new Partida("711", CREDITO, new BigDecimal("100.0"), "vendas"), new Partida("44331", CREDITO, new BigDecimal("16.00"), "IVA"));
        igual("/contabilidade/lancamentos/" + id, """
            {"id": "%s", "diario": "VD", "periodo": "2002-07", "numero": "000001", "data": "2002-06-30T22:30:00.120Z", "historico": "Fatura", "valorTotal": "116.00",
             "partidas": [
               {"conta": "411", "nomeDaConta": "Clientes c/c", "lado": "DEBITO", "valor": "116.00", "historico": "clientes"},
               {"conta": "711", "nomeDaConta": "Mercadorias", "lado": "CREDITO", "valor": "100.00", "historico": "vendas"},
               {"conta": "44331", "nomeDaConta": "Operações gerais", "lado": "CREDITO", "valor": "16.00", "historico": "IVA"}]}""".formatted(id));
    }

    @Test
    void umLancamentoQueNaoExisteNaoSeEncontra() throws Exception {
        assertThat(codigo("/contabilidade/lancamentos/" + UUID.randomUUID())).isEqualTo("NAO_ENCONTRADO");
        assertThat(codigo("/contabilidade/lancamentos/1")).isEqualTo("PEDIDO_INVALIDO");
    }

    /** Em 2001, antes de tudo o que os outros testes desta base registam. */
    @Test
    void oBalanceteSegueOsDiasDeMaputoANaturezaDasContasEOSaldoAnterior() throws Exception {
        simples("2001-02-28T21:59:59.999999Z", "411", "711", "10.00"); // último instante de Fevereiro em Maputo
        simples("2001-02-28T22:00:00Z", "411", "711", "100.00"); // primeiro de Março
        simples("2001-03-31T21:59:59.999999Z", "411", "711", "1.00"); // último de Março
        simples("2001-03-31T22:00:00Z", "411", "711", "1000.00"); // primeiro de Abril
        simples("2001-03-15T10:00:00Z", "711", "411", "500.00"); // saldos contrários à natureza
        simples("2001-02-10T10:00:00Z", "6321312", "59", "5.00"); // anulado antes de Março: não aparece
        simples("2001-02-11T10:00:00Z", "59", "6321312", "5.00");
        simples("2001-03-10T10:00:00Z", "6321321", "6321322", "0.00"); // só zeros: não aparece
        simples("2001-03-10T10:00:00Z", "6321331", "6321332", "7.00"); // anulado em Março: aparece
        simples("2001-03-11T10:00:00Z", "6321332", "6321331", "7.00");

        igual("/contabilidade/balancete?de=2001-03-01&ate=2001-03-31", """
            {"contas": [
               {"codigo": "411", "nome": "Clientes c/c", "saldoAnterior": "10.00", "debitos": "101.00", "creditos": "500.00", "saldoActual": "-389.00"},
               {"codigo": "6321331", "nome": "Lubrificantes - Viaturas ligeiras de passageiros", "saldoAnterior": "0.00", "debitos": "7.00", "creditos": "7.00", "saldoActual": "0.00"},
               {"codigo": "6321332", "nome": "Lubrificantes - Outros", "saldoAnterior": "0.00", "debitos": "7.00", "creditos": "7.00", "saldoActual": "0.00"},
               {"codigo": "711", "nome": "Mercadorias", "saldoAnterior": "10.00", "debitos": "500.00", "creditos": "101.00", "saldoActual": "-389.00"}],
             "totalDebitos": "615.00", "totalCreditos": "615.00"}""");
        igual("/contabilidade/balancete?de=2001-05-01&ate=2001-05-01", """
            {"contas": [
               {"codigo": "411", "nome": "Clientes c/c", "saldoAnterior": "611.00", "debitos": "0.00", "creditos": "0.00", "saldoActual": "611.00"},
               {"codigo": "711", "nome": "Mercadorias", "saldoAnterior": "611.00", "debitos": "0.00", "creditos": "0.00", "saldoActual": "611.00"}],
             "totalDebitos": "0.00", "totalCreditos": "0.00"}""");
        igual("/contabilidade/balancete?de=2000-01-01&ate=2000-12-31", """
            {"contas": [], "totalDebitos": "0.00", "totalCreditos": "0.00"}""");
    }

    @Test
    void asDatasDoBalanceteTemDeFazerSentido() throws Exception {
        for (var datas : List.of("de=2001-03-02&ate=2001-03-01", "de=2001-03-01", "ate=2001-03-01", "de=&ate=2001-03-01", "de=ontem&ate=2001-03-01", "de=2001-01-01Z&ate=2001-03-01",
                "de=2001-02-30&ate=2001-03-01", "de=01/03/2001&ate=2001-03-01", "de=2001-03-01&ate=%2B999999999-12-31", "de=-999999999-01-01&ate=2001-03-01"))
            assertThat(codigo("/contabilidade/balancete?" + datas)).as(datas).isEqualTo("PEDIDO_INVALIDO");
    }

    /** Mais do que uma página, com datas e números repetidos, e duas partidas da mesma conta no mesmo lançamento. */
    @Test
    void osLancamentosDaContaSomamOQueOBalanceteDiz() throws Exception {
        simples("2003-02-28T21:59:59Z", "6321331", "6321332", "1000.00"); // ainda é Fevereiro em Maputo
        simples("2003-03-31T22:00:00Z", "6321331", "6321332", "2000.00"); // já é Abril
        for (int i = 1; i <= 60; i++) {
            var valor = new BigDecimal(i + ".10");
            var partidas = new Partida[] {new Partida("6321331", DEBITO, valor, "a"), new Partida("6321331", CREDITO, new BigDecimal("0.10"), "b"),
                new Partida("6321332", CREDITO, valor.subtract(new BigDecimal("0.10")), "c")};
            registar(i % 2 == 0 ? "VD" : "CX", "2003-03-10T10:00:00Z", partidas);
        }
        var linhas = new ArrayList<JsonNode>();
        for (int pagina = 0; pagina < 4; pagina++) {
            var r = api.consultar("/contabilidade/contas/6321331/lancamentos?de=2003-03-01&ate=2003-03-31&pagina=" + pagina);
            assertThat(r.path("total").asInt()).isEqualTo(120);
            assertThat(r.path("itens").size()).isEqualTo(List.of(50, 50, 20, 0).get(pagina));
            r.path("itens").forEach(linhas::add);
        }
        assertThat(linhas).as("nem repetidas nem em falta").extracting(l -> l.path("lancamento").asString() + l.path("lado").asString()).doesNotHaveDuplicates();
        // Os dois diários contam cada um por si, todos no mesmo instante: a ordem é a do número, a do lançamento e a da partida.
        var ordem = Comparator.comparing((JsonNode l) -> l.path("numero").asString()).thenComparing(l -> l.path("lancamento").asString()).thenComparing(l -> l.path("historico").asString());
        assertThat(linhas).as("a mesma ordem em todas as páginas").isSortedAccordingTo(ordem);
        var doBalancete = api.consultar("/contabilidade/balancete?de=2003-03-01&ate=2003-03-31").path("contas").valueStream()
            .filter(c -> c.path("codigo").asString().equals("6321331")).findFirst().orElseThrow();
        for (var lado : List.of(DEBITO, CREDITO))
            assertThat(linhas.stream().filter(l -> l.path("lado").asString().equals(lado.name())).map(l -> new BigDecimal(l.path("valor").asString())).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as(lado.name()).isEqualTo(new BigDecimal(doBalancete.path(lado == DEBITO ? "debitos" : "creditos").asString()));
    }

    @Test
    void cadaLinhaDizOLancamentoDeQueFazParte() throws Exception {
        var depois = registar("2004-05-11T10:00:00Z", new Partida("411", DEBITO, new BigDecimal("5.00"), "Cliente"), new Partida("711", CREDITO, new BigDecimal("5.00"), "x"));
        var antes = registar("2004-05-10T10:00:00Z", new Partida("59", DEBITO, new BigDecimal("2.00"), "x"), new Partida("411", CREDITO, new BigDecimal("2.00"), "Recebido"));
        igual("/contabilidade/contas/411/lancamentos?de=2004-05-01&ate=2004-05-31", """
            {"itens": [
               {"lancamento": "%s", "data": "2004-05-10T10:00:00Z", "diario": "VD", "periodo": "2004-05", "numero": "000002", "historico": "Recebido", "lado": "CREDITO", "valor": "2.00"},
               {"lancamento": "%s", "data": "2004-05-11T10:00:00Z", "diario": "VD", "periodo": "2004-05", "numero": "000001", "historico": "Cliente", "lado": "DEBITO", "valor": "5.00"}],
             "total": 2}""".formatted(antes, depois));
    }

    @Test
    void deUmaContaQueNaoExisteNaoDaUmaListaVazia() throws Exception {
        assertThat(codigo("/contabilidade/contas/999999/lancamentos?de=2001-03-01&ate=2001-03-31")).isEqualTo("NAO_ENCONTRADO");
        igual("/contabilidade/contas/6321311/lancamentos?de=2001-03-01&ate=2001-03-31", """
            {"itens": [], "total": 0}""");
        for (var pedido : List.of("de=2001-03-02&ate=2001-03-01", "de=2001-03-01", "de=2001-03-01&ate=%2B999999999-12-31", "de=2001-03-01&ate=2001-03-31&pagina=-1", "de=2001-03-01&ate=2001-03-31&pagina=100001"))
            assertThat(codigo("/contabilidade/contas/411/lancamentos?" + pedido)).as(pedido).isEqualTo("PEDIDO_INVALIDO");
    }

    private void igual(String caminho, String esperado) throws Exception {
        assertThat(api.consultar(caminho)).isEqualTo(JsonMapper.shared().readTree(esperado));
    }

    private String codigo(String caminho) throws Exception {
        return api.consultar(caminho).path("codigo").asString();
    }

    private void simples(String data, String debito, String credito, String valor) {
        registar(data, new Partida(debito, DEBITO, new BigDecimal(valor), "x"), new Partida(credito, CREDITO, new BigDecimal(valor), "x"));
    }

    private UUID registar(String data, Partida... partidas) {
        return registar("VD", data, partidas);
    }

    private UUID registar(String diario, String data, Partida... partidas) {
        return new TransactionTemplate(gestor).execute(t -> {
            lancamentos.exigirPeriodoAberto(Instant.parse(data), true);
            return lancamentos.registar(new Lancamento(diario, Instant.parse(data), "VENDA", "FATURA", UUID.randomUUID(), "Fatura", UUID.randomUUID(), List.of(partidas)));
        });
    }
}
