package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A lista, os indicadores e a antiguidade. A base é partilhada: cada teste olha para o seu fornecedor, e os indicadores medem-se pela diferença. */
class ListaDeContasTest extends CenarioDeDividas {
    private String banco;

    @BeforeEach
    void deOndeSePaga() {
        banco = contaBancaria("BANCO", "121");
    }

    private R listar(String filtros) {
        return feito(200, pedir("GET", "/contas-a-pagar?" + filtros, admin, null));
    }

    private List<String> ids(String filtros) {
        return listar("fornecedor=" + fornecedor + "&" + filtros).corpo().get("itens").valueStream().map(c -> c.get("id").asString()).toList();
    }

    private String queVence(String quando, Object... mudancas) {
        var vence = em(quando);
        return registada(com(conta("emitidaEm", vence.isBefore(INICIO) ? vence : INICIO, "venceEm", vence), mudancas)).texto("id");
    }

    private JsonNode antiguidade() {
        return feito(200, pedir("GET", "/contas-a-pagar/antiguidade", admin, null)).corpo().valueStream().filter(f -> f.get("fornecedor").asString().equals(fornecedor)).findFirst().orElse(null);
    }

    @Test
    void cadaSituacaoComOMesmoQueODocumentoDiz() {
        var vencida = queVence("2027-01-14T21:59:59.999Z");
        var vencidaEmParte = queVence("2027-01-14T10:00:00Z");
        pago(vencidaEmParte, porBanco("0.01", "TRANSFERENCIA", banco));
        var hoje = queVence("2027-01-14T22:00:00Z"); // dia 15 em Maputo, que é hoje
        var emParte = queVence("2027-01-20T10:00:00Z");
        pago(emParte, porBanco("299.99", "TRANSFERENCIA", banco));
        var paga = queVence("2027-01-10T10:00:00Z");
        pago(paga, porBanco("300", "TRANSFERENCIA", banco));
        var cancelada = queVence("2027-01-09T10:00:00Z");
        feito(200, cancelar(cancelada, "Engano"));

        assertThat(ids("")).as("da que vence primeiro para a que vence depois").containsExactly(cancelada, paga, vencidaEmParte, vencida, hoje, emParte);
        assertThat(ids("situacao=VENCIDA")).containsExactly(vencidaEmParte, vencida);
        assertThat(ids("situacao=ABERTA")).containsExactly(hoje);
        assertThat(ids("situacao=PARCIALMENTE_PAGA")).containsExactly(emParte);
        assertThat(ids("situacao=PAGA")).containsExactly(paga);
        assertThat(ids("situacao=CANCELADA")).containsExactly(cancelada);
        for (var resumo : listar("fornecedor=" + fornecedor).corpo().get("itens")) {
            var documento = consultar(resumo.get("id").asString()).corpo();
            for (var campo : List.of("numero", "fornecedor", "fornecedorNome", "descricao", "emitidaEm", "venceEm", "valor", "emFalta", "situacao"))
                assertThat(resumo.get(campo)).as(campo).isEqualTo(documento.get(campo));
            assertThat(resumo.has("documento")).isFalse();
        }
    }

    @Test
    void osFiltrosJuntamSeEOsDiasSaoOsDeMaputo() {
        var fimDe20 = queVence("2027-01-20T21:59:59.999Z");
        var inicioDe21 = queVence("2027-01-20T22:00:00Z");
        var fimDe21 = queVence("2027-01-21T21:59:59.999Z");
        assertThat(ids("venceDesde=2027-01-21")).containsExactly(inicioDe21, fimDe21);
        assertThat(ids("venceAte=2027-01-20")).containsExactly(fimDe20);
        assertThat(ids("venceDesde=2027-01-21&venceAte=2027-01-21")).containsExactly(inicioDe21, fimDe21);
        assertThat(ids("venceDesde=2027-01-22&venceAte=2027-01-21")).isEmpty();

        var numero = "FT%" + unico();
        var comDocumento = registada(factura(numero, List.of("0.16 100 16"))).texto("id");
        var documento = consultar(comDocumento);
        assertThat(ids("pesquisa=" + url(numero.toLowerCase()))).containsExactly(comDocumento);
        assertThat(ids("pesquisa=" + url("T%1"))).as("o % é um carácter como os outros").containsExactly(comDocumento);
        assertThat(ids("pesquisa=" + url(" " + documento.texto("numero") + " "))).containsExactly(comDocumento);
        assertThat(ids("pesquisa=" + url(documento.texto("fornecedorNome").toUpperCase()))).hasSize(4);
        assertThat(ids("pesquisa=" + url(numero) + "&situacao=PAGA")).isEmpty();
        assertThat(ids("pesquisa=nada-disto")).isEmpty();
        assertThat(listar("pesquisa=" + url(numero)).corpo().get("itens").get(0).get("documento").asString()).isEqualTo(numero);
        assertThat(listar("fornecedor=" + UUID.randomUUID()).corpo().get("total").asInt()).isZero();
    }

    @Test
    void cinquentaPorPaginaSemRepetirNemSaltar() {
        var todas = new ArrayList<String>();
        for (int i = 0; i < 51; i++) todas.add(registada(conta()).texto("id")); // vencem todas ao mesmo tempo
        var primeira = ids("pagina=0");
        var segunda = ids("pagina=1");
        assertThat(primeira).hasSize(50);
        assertThat(segunda).hasSize(1).doesNotContainAnyElementsOf(primeira);
        assertThat(todas).containsAll(primeira).containsAll(segunda);
        assertThat(ids("")).isEqualTo(primeira);
        assertThat(listar("fornecedor=" + fornecedor + "&pagina=1").corpo().get("total").asInt()).isEqualTo(51);
        var depois = listar("fornecedor=" + fornecedor + "&pagina=100000").corpo();
        assertThat(depois.get("itens")).isEmpty();
        assertThat(depois.get("total").asInt()).as("também numa página que não há").isEqualTo(51);
    }

    @Test
    void osIndicadoresSaoDeTodasENaoSoDasFiltradas() {
        var antes = listar("").corpo().get("indicadores");
        queVence("2027-01-10T10:00:00Z", "valor", "100.01");
        pago(queVence("2027-02-10T10:00:00Z", "valor", "50"), porBanco("20.50", "TRANSFERENCIA", banco));
        pago(queVence("2027-01-10T10:00:00Z", "valor", "70"), porBanco("70", "TRANSFERENCIA", banco));
        feito(200, cancelar(queVence("2027-01-10T10:00:00Z", "valor", "900"), "Engano"));
        var depois = listar("pesquisa=nada-disto&situacao=PAGA").corpo();
        assertThat(depois.get("total").asInt()).isZero();
        var i = depois.get("indicadores");
        assertThat(i.get("total").asInt() - antes.get("total").asInt()).isEqualTo(4);
        assertThat(d(i.get("emDivida").asString()).subtract(d(antes.get("emDivida").asString()))).as("100,01 e 29,50; a cancelada não se deve").isEqualTo(d("129.51"));
        assertThat(i.get("vencidas").asInt() - antes.get("vencidas").asInt()).isEqualTo(1);
        assertThat(i.get("liquidadas").asInt() - antes.get("liquidadas").asInt()).isEqualTo(1);
    }

    @Test
    void umFiltroErradoRecusaSe() {
        for (var errado : List.of("pagina=-1", "pagina=100001", "pagina=x", "situacao=LIQUIDADA", "fornecedor=abc", "venceDesde=2027-02-30", "venceAte=2027-1-1", "pesquisa=" + "x".repeat(101), "pesquisa=a%00b"))
            assertThat(pedir("GET", "/contas-a-pagar?" + errado, admin, null).codigo()).as(errado).isEqualTo(PEDIDO_INVALIDO);
        assertThat(ids("pesquisa=" + "x".repeat(100))).isEmpty();
    }

    /** Hoje é dia 15 de Janeiro. Cada valor diz em que coluna tem de cair. */
    @Test
    void aAntiguidadeContaDiasCivisDeMaputo() {
        assertThat(antiguidade()).as("quem não tem contas não aparece").isNull();
        for (var c : Map.of(
            "2027-01-14T22:00:00Z", "1", "2027-03-01T10:00:00Z", "2", // hoje e por vencer
            "2027-01-14T21:59:59.999Z", "10", "2026-12-15T22:00:00Z", "20", // 1 e 30 dias
            "2026-12-15T21:59:59.999Z", "100", "2026-11-15T22:00:00Z", "200", // 31 e 60
            "2026-11-15T21:59:59.999Z", "1000", "2026-10-16T22:00:00Z", "2000", // 61 e 90
            "2026-10-16T21:59:59.999Z", "10000").entrySet()) queVence(c.getKey(), "valor", c.getValue());
        pago(queVence("2026-10-01T10:00:00Z", "valor", "50000.50"), porBanco("30000.25", "TRANSFERENCIA", banco));
        pago(queVence("2026-10-01T10:00:00Z"), porBanco("300", "TRANSFERENCIA", banco));
        feito(200, cancelar(queVence("2026-10-01T10:00:00Z"), "Engano"));
        var a = antiguidade();
        assertThat(List.of("corrente", "de1a30", "de31a60", "de61a90", "mais90", "total").stream().map(k -> a.get(k).asString()))
            .containsExactly("3.00", "30.00", "300.00", "3000.00", "30000.25", "33333.25");

        // O nome é o de agora, e um fornecedor só aparece uma vez mesmo que tenha mudado de nome entre duas contas.
        var ficha = feito(200, pedir("GET", "/fornecedores/" + fornecedor, admin, null)).corpo();
        assertThat(a.get("nome")).isEqualTo(ficha.get("nome"));
        var todos = feito(200, pedir("GET", "/contas-a-pagar/antiguidade", admin, null)).corpo();
        assertThat(todos.valueStream().map(f -> f.get("fornecedor").asString())).doesNotHaveDuplicates();
        assertThat(todos.valueStream().map(f -> d(f.get("total").asString())).reduce(BigDecimal.ZERO, BigDecimal::add)).as("o mesmo que os indicadores dizem")
            .isEqualByComparingTo(listar("").corpo().get("indicadores").get("emDivida").asString());
    }

    /** São 11:00 de dia 15 em Maputo. O gespro conta blocos de 24 horas, e esta ainda lá era corrente. */
    @Test
    void noDiaSeguinteAoVencimentoJaContaUmDiaMesmoSemPassarem24Horas() {
        queVence("2027-01-14T11:00:00Z", "valor", "7"); // há 22 horas
        var a = antiguidade();
        assertThat(List.of("corrente", "de1a30", "total").stream().map(k -> a.get(k).asString())).containsExactly("0.00", "7.00", "7.00");
    }
}
