package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Uma dívida que não nasceu de uma recepção: a renda, a luz, a factura do mecânico. */
class ContasAMaoTest extends CenarioDeDividas {
    private static final String AMANHA = "2027-01-15T22:00:00Z"; // já é dia 16 em Maputo

    @Test
    void soOIvaDaTaxaNormalSeSeparaEOResteVaiAoGasto() {
        var r = registada(factura(" ft 2027/77 ", List.of("0.05 1000 50", "0.16 1000 160"), "observacoes", "Guindaste 3"));
        var numero = r.texto("numero");
        assertThat(numero).matches("CP/2027/\\d{6}");
        assertThat(campos(r, "valor", "base", "iva", "pago", "emFalta", "situacao", "contaDebito", "tipoAquisicao", "observacoes", "descricao", "recepcao", "cancelamento", "emitidaEm", "venceEm", "lancadaEm"))
            .containsExactly("2210.00", "2050.00", "160.00", "0.00", "2210.00", "ABERTA", "63221", "OUTROS_BENS_SERVICOS", "Guindaste 3", "Manutenção da grua", null, null, "2027-01-15T09:00:00Z", "2027-02-14T09:00:00Z", "2027-01-15T09:00:00Z");
        assertThat(json(r.corpo().get("documento"))).isEqualTo("{\"numero\":\"FT 2027/77\",\"data\":\"2027-01-15T09:00:00Z\"}");
        assertThat(json(r.corpo().get("ivaPorTaxa"))).isEqualTo("[{\"taxa\":\"0.16\",\"base\":\"1000.00\",\"iva\":\"160.00\"},{\"taxa\":\"0.05\",\"base\":\"1000.00\",\"iva\":\"50.00\"}]");
        assertThat(r.corpo().get("pagamentos")).isEmpty();
        assertThat(lancamento(r.texto("lancamento"))).containsExactly("CP COMPRA ContaPagar 2027-01-15 Reconhecimento " + numero + " — Manutenção da grua", "63221 DEBITO 2050.00", "44311 DEBITO 160.00", "421 CREDITO 2210.00");
        assertThat(consultar(r.texto("id")).corpo()).isEqualTo(r.corpo());
        var f = pedir("GET", "/fornecedores/" + fornecedor, admin, null);
        assertThat(campos(r, "fornecedor", "fornecedorNome", "fornecedorNuit")).containsExactly(fornecedor, f.texto("nome"), f.texto("nuit"));
    }

    /** Com saldo em 4432x o mês recusava apurar-se, e cancelar a conta não o resolvia. */
    @Test
    void nadaVaiParaOIvaDedutivel() {
        for (var tipo : List.of("INVENTARIOS", "ATIVOS", "OUTROS_BENS_SERVICOS")) {
            var f = factura("FT " + unico(), List.of("0.16 100 16"));
            @SuppressWarnings("unchecked") var iva = (Map<String, Object>) f.get("iva");
            assertThat(registada(com(f, "iva", com(iva, "tipoAquisicao", tipo))).texto("tipoAquisicao")).isEqualTo(tipo);
        }
        assertThat(ler("SELECT DISTINCT conta FROM partida WHERE conta LIKE '443%'")).containsExactly("44311");
    }

    @Test
    void semIvaDaTaxaNormalNaoHaBaseNemIva() {
        var simples = registada(conta("observacoes", "  "));
        assertThat(campos(simples, "valor", "base", "iva", "documento", "tipoAquisicao", "observacoes")).containsExactly("300.00", null, null, null, null, null);
        assertThat(simples.corpo().get("ivaPorTaxa")).isEmpty();
        assertThat(lancamento(simples.texto("lancamento")).subList(1, 3)).containsExactly("63223 DEBITO 300.00", "421 CREDITO 300.00");

        var soDocumento = registada(conta("documento", Map.of("numero", "FT " + unico(), "data", INICIO)));
        assertThat(soDocumento.corpo().has("documento")).isTrue();
        assertThat(soDocumento.corpo().has("base")).isFalse();

        for (var linhas : List.of(List.of("0.05 1000 50"), List.of("0 1000 0", "0.05 47.62 2.38"), List.of("0.16 1.00 0.00", "0 1049 0"))) {
            var r = registada(factura("FT " + unico(), linhas));
            assertThat(campos(r, "valor", "base", "iva")).as("%s", linhas).containsExactly("1050.00", null, null);
            assertThat(r.corpo().get("ivaPorTaxa")).as("as linhas guardam-se na mesma").hasSize(linhas.size());
            assertThat(lancamento(r.texto("lancamento")).subList(1, 3)).containsExactly("63221 DEBITO 1050.00", "421 CREDITO 1050.00");
        }
    }

    /** O fornecedor arredonda linha a linha: um metical para cada lado, em cada taxa. */
    @ParameterizedTest
    @CsvSource({"0.16 1000 161.00, true", "0.16 1000 159.00, true", "0.16 1000 161.01, false", "0.16 1000 158.99, false", "0.05 1000 51, true", "0.05 1000 51.01, false", "0.16 0 1, true", "0 100 0.01, true", "0 100 1.01, false"})
    void oIvaConfereSeComATaxaComUmMeticalDeFolga(String linha, boolean bate) {
        var f = factura("FT " + unico(), List.of(linha));
        if (bate) registada(f);
        else recusa(IVA_NAO_BATE, () -> registar(f));
    }

    @Test
    void oIvaQueNaoSomaOuNaoDizNadaRecusaSe() {
        recusa(IVA_NAO_BATE, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "valor", "1160.01")));
        recusa(IVA_NAO_BATE, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "valor", "1159.99")));
        recusa(PEDIDO_INVALIDO, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160", "0.05 0 0"))));
        recusa(PEDIDO_INVALIDO, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160", "0.160 100 16"))));
        recusa(PEDIDO_INVALIDO, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "documento", null)));
        recusa(PEDIDO_INVALIDO, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "iva", Map.of("tipoAquisicao", "ATIVOS", "linhas", List.of()))));
        recusa(PEDIDO_INVALIDO, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "iva", Map.of("linhas", List.of(Map.of("taxa", "0.16", "base", "1000", "iva", "160"))))));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> registar(factura("FT " + unico(), List.of("0.17 1000 170"))));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> registar(factura("FT " + unico(), List.of("0.16 1000 160"), "documento", Map.of("numero", "FT 1", "data", "2022-12-31T21:59:59Z"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"111", "121", "123", "421", "422", "443", "4431", "44311", "44321", "44331", "63", "6", "999", "63223 "})
    void haContasQueNaoServemParaUmaDespesa(String codigo) {
        if (codigo.endsWith(" ")) registada(conta("contaDebito", codigo)); // só os espaços estavam a mais
        else recusa(CONTA_DEBITO_INVALIDA, () -> registar(conta("contaDebito", codigo)));
    }

    @Test
    void aListaDasContasADebitarESoDasQueServem() {
        var r = feito(200, pedir("GET", "/contas-a-pagar/contas-a-debitar", admin, null)).corpo();
        var codigos = r.valueStream().map(c -> c.get("codigo").asString()).toList();
        assertThat(codigos).isSorted().contains("211", "441", "449", "63221", "131").doesNotContain("63", "6", "111", "121", "421", "443")
            .noneMatch(c -> c.matches("(11|12|42|443).*"));
        assertThat(codigos).hasSize(bd.fetchSingle("SELECT count(*)::int FROM conta_pgc WHERE aceita_lancamento AND codigo !~ '^(11|12|42|443)'").get(0, Integer.class));
        assertThat(r.valueStream().filter(c -> c.get("codigo").asString().equals("63221")).findFirst().orElseThrow()).hasToString("{\"codigo\":\"63221\",\"nome\":\"Manutenção e reparação\"}");
    }

    @Test
    void oDocumentoTrazNumeroEData() {
        recusaOCampo("POST", "/contas-a-pagar", conta("documento", Map.of("numero", "FT " + unico())), "documento.data");
        recusaOCampo("POST", "/contas-a-pagar", conta("documento", Map.of("data", INICIO)), "documento.numero");
    }

    @Test
    void asDatasSaoDeMaputoENenhumaEFutura() {
        recusa(PEDIDO_INVALIDO, () -> registar(conta("emitidaEm", AMANHA)));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("documento", Map.of("numero", "FT 9", "data", AMANHA))));
        registada(conta("emitidaEm", "2027-01-15T21:59:59.999Z", "venceEm", "2027-01-15T21:59:59.999Z"));
        recusa(VENCIMENTO_ANTERIOR_A_EMISSAO, () -> registar(conta("venceEm", "2027-01-15T08:59:59Z")));
        recusa(SERIE_NAO_ENCONTRADA, () -> registar(conta("emitidaEm", "2025-12-31T10:00:00Z")));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("emitidaEm", "1999-12-31T10:00:00Z")));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("venceEm", "9999-12-31T10:00:00Z")));
    }

    /** O número é do ano da emissão, e o lançamento do dia do documento. */
    @Test
    void umaFacturaDoAnoPassadoAindaEntra() {
        var r = registada(factura("FT 2026/9", List.of("0.16 100 16"), "emitidaEm", "2026-12-30T10:00:00Z", "documento", Map.of("numero", "FT 2026/9", "data", "2026-12-28T10:00:00Z")));
        assertThat(r.texto("numero")).startsWith("CP/2026/");
        assertThat(r.texto("lancadaEm")).isEqualTo("2026-12-28T10:00:00Z");
        assertThat(ler("SELECT periodo FROM lancamento WHERE id = ?::uuid", r.texto("lancamento"))).containsExactly("2026-12");
        assertThat(registada(conta("emitidaEm", "2026-11-30T10:00:00Z")).texto("numero")).as("anterior à última, e passa").startsWith("CP/2026/");
    }

    @Test
    void oMesmoDocumentoDoMesmoFornecedorSoEntraUmaVezPorAno() throws Exception {
        registada(factura("FT 2027/5", List.of("0.16 100 16")));
        recusa(DOCUMENTO_DO_FORNECEDOR_REPETIDO, () -> registar(factura("  ft 2027/5", List.of("0.05 100 5"))));
        recusa(DOCUMENTO_DO_FORNECEDOR_REPETIDO, () -> registar(conta("documento", Map.of("numero", "FT 2027/5", "data", "2026-12-31T22:00:00Z")))); // já é 2027 em Maputo
        registada(conta("documento", Map.of("numero", "FT 2027/5", "data", "2026-12-31T21:59:59Z")));
        var aoMesmoTempo = aoMesmoTempo(6, i -> registar(factura("FT 2027/6", List.of("0.16 100 16"))));
        assertThat(aoMesmoTempo.stream().filter(r -> r.estado() == 201)).hasSize(1);
        assertThat(aoMesmoTempo.stream().filter(r -> r.estado() != 201)).allSatisfy(r -> assertThat(r.codigo()).isEqualTo(DOCUMENTO_DO_FORNECEDOR_REPETIDO));
        fornecedor = criarFornecedor(0);
        registada(factura("FT 2027/5", List.of("0.16 100 16")));
    }

    @Test
    void repetirDevolveAMesmaEComOutrosDadosRecusa() throws Exception {
        var pedido = factura("FT " + unico(), List.of("0.16 100 16", "0.05 100 5"), "observacoes", "Uma");
        var primeira = registada(pedido).corpo();
        assertThat(registada(com(pedido, "valor", "221.0", "descricao", " Manutenção da grua ")).corpo()).isEqualTo(primeira);
        var documento = (Map<?, ?>) pedido.get("documento");
        for (var outro : List.<Map<String, Object>>of(com(pedido, "fornecedor", criarFornecedor(1)), com(pedido, "descricao", "Outra"), com(pedido, "contaDebito", "63223"), com(pedido, "observacoes", null),
            com(pedido, "emitidaEm", INICIO.minusMillis(1)), com(pedido, "venceEm", INICIO), com(pedido, "iva", null), com(pedido, "documento", Map.of("numero", "FT outra", "data", INICIO)),
            com(pedido, "documento", Map.of("numero", documento.get("numero"), "data", INICIO.minusMillis(1))), com(factura("x", List.of("0.16 101 16", "0.05 99 5")), "id", pedido.get("id"), "documento", documento, "observacoes", "Uma"),
            com(pedido, "valor", "222")))
            recusa(OPERACAO_JA_REGISTADA, () -> registar(outro));
        var simultaneo = conta();
        assertThat(aoMesmoTempo(8, i -> registada(simultaneo).texto("numero"))).containsOnly(registada(simultaneo).texto("numero"));
    }

    @Test
    void oQueFaltaOuNaoCabeRecusaSe() {
        recusa(NAO_ENCONTRADO, () -> registar(conta("fornecedor", UUID.randomUUID())));
        assertThat(pedir("GET", "/contas-a-pagar/" + UUID.randomUUID(), admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        for (var campo : List.of("id", "fornecedor", "descricao", "valor", "contaDebito", "emitidaEm", "venceEm")) recusaOCampo("POST", "/contas-a-pagar", conta(campo, null), campo);
        for (var errado : List.of("0", "0.00", "-1", "1.001", "1234567890123", "1,5")) recusaOCampo("POST", "/contas-a-pagar", conta("valor", errado), "valor");
        recusaOCampo("POST", "/contas-a-pagar", conta("descricao", "   "), "descricao");
        recusaOCampo("POST", "/contas-a-pagar", conta("descricao", "x".repeat(501)), "descricao");
        recusaOCampo("POST", "/contas-a-pagar", conta("descricao", "nulo \0"), "descricao");
        recusaOCampo("POST", "/contas-a-pagar", conta("observacoes", "x".repeat(2001)), "observacoes");
        recusa(PEDIDO_INVALIDO, () -> registar(conta("valor", 300)));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("pedido", UUID.randomUUID())));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("documento", Map.of("numero", "  ", "data", INICIO))));
        recusa(PEDIDO_INVALIDO, () -> registar(conta("documento", Map.of("numero", "x".repeat(101), "data", INICIO))));
        feito(204, pedir("DELETE", "/fornecedores/" + fornecedor + "/activacao", admin, null));
        registada(conta("valor", "999999999999.99"));
    }
}
