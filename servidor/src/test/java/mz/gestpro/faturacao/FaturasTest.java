package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class FaturasTest extends CenarioDeFaturacao {
    @Test
    void emiteComNumeroHashELancamentoELeSeIgual() {
        var pedido = fatura("observacoes", "Entrega na obra");
        var f = emitida(pedido).corpo();
        assertThat(f.get("numero").asString()).matches("FAT/2027/[0-9]{6}");
        assertThat(List.of("subtotal", "ivaTotal", "total")).extracting(c -> f.get(c).asString()).containsExactly("5605.00", "776.80", "6381.80");
        assertThat(f.get("hash").asString()).matches("[0-9a-f]{64}");
        assertThat(f.get("vencida").asBoolean()).isFalse();
        assertThat(f.get("linhas").valueStream().map(l -> l.get("total").asString()).toList()).containsExactly("5631.80", "750.00");
        assertThat(pedir("GET", "/faturas/" + pedido.get("id"), admin, null).corpo()).isEqualTo(f);

        var lancamento = pedir("GET", "/contabilidade/lancamentos/" + f.get("lancamento").asString(), admin, null).corpo();
        assertThat(lancamento.get("partidas").valueStream().map(p -> p.get("conta").asString() + " " + p.get("lado").asString() + " " + p.get("valor").asString()).toList())
            .containsExactly("411 DEBITO 6381.80", "711 CREDITO 5605.00", "44331 CREDITO 776.80");

        var lista = pedir("GET", "/faturas?pesquisa=" + url(f.get("numero").asString()), admin, null).corpo();
        assertThat(lista.get("total").asInt()).isEqualTo(1);
        assertThat(lista.get("itens").get(0).get("id")).isEqualTo(f.get("id"));
    }

    /** Diferença esperada: o gespro recusa os 5%. */
    @Test
    void aTaxaReduzidaDe5PorCentoSomaSeAs16EVaiParaOMesmoIvaLiquidado() throws Exception {
        var consulta = linha("descricao", "Consulta de clínica geral", "quantidade", "1", "precoUnitario", "99.90", "taxaIva", "0.05");
        var f = emitida(fatura("linhas", List.of(consulta, linha()))).corpo();
        assertThat(f.get("linhas").valueStream().map(l -> l.get("taxaIva").asString() + " " + l.get("iva").asString()).toList()).containsExactly("0.05 5.00", "0.16 776.80");
        assertThat(List.of("subtotal", "ivaTotal", "total")).extracting(c -> f.get(c).asString()).containsExactly("4954.90", "781.80", "5736.70");
        var lancamento = pedir("GET", "/contabilidade/lancamentos/" + f.get("lancamento").asString(), admin, null).corpo();
        assertThat(lancamento.get("partidas").valueStream().map(p -> p.get("conta").asString() + " " + p.get("valor").asString()).toList())
            .containsExactly("411 5736.70", "711 4954.90", "44331 781.80");
        try (var pdf = Loader.loadPDF(pedirBytes("/faturas/" + f.get("id").asString() + "/pdf", admin).corpo())) {
            assertThat(new PDFTextStripper().getText(pdf).replaceAll("\\s+", " ")).contains("5% 99,90 5,00");
        }
    }

    @Test
    void repetirOPedidoDevolveAMesmaFaturaEComOutrosDadosRecusa() {
        var pedido = fatura();
        var primeira = emitida(pedido);
        var antes = gravado();
        assertThat(emitida(pedido).corpo()).isEqualTo(primeira.corpo());
        for (var outro : List.<Map<String, Object>>of(com(pedido, "observacoes", "x"), com(pedido, "linhas", List.of(linha())), com(pedido, "cliente", criarCliente()),
            com(pedido, "dataEmissao", INICIO.plusMillis(1)), com(pedido, "dataVencimento", INICIO.plusSeconds(86_400))))
            assertThat(emitir(outro).codigo()).isEqualTo(FATURA_JA_EMITIDA);
        assertThat(gravado()).isEqualTo(antes);
    }

    @Test
    void oMesmoPedidoOitoVezesAoMesmoTempoEmiteUmaSo() throws Exception {
        var pedido = fatura();
        int antes = contar("fatura");
        assertThat(aoMesmoTempo(8, i -> emitida(pedido).texto("numero"))).containsOnly(emitida(pedido).texto("numero"));
        assertThat(contar("fatura")).isEqualTo(antes + 1);
    }

    /** Uma em cada seis avaria já depois de ter número e lançamento: não pode ficar nada dela, nem um buraco. */
    @Test
    void cinquentaAoMesmoTempoSemBuracosNemRepetidosMesmoComAvariasPeloMeio() throws Exception {
        emitida(fatura()); // a série existe
        bd.execute("CREATE TRIGGER avaria BEFORE INSERT ON fatura_linha FOR EACH ROW WHEN (NEW.descricao = 'AVARIA') EXECUTE FUNCTION recusar_alteracao()");
        try {
            var antes = gravado();
            int primeiro = antes.ultimos().getFirst() + 1;
            var numeros = aoMesmoTempo(60, i -> {
                if (i % 6 != 5) {
                    var feita = insistir(fatura());
                    assertThat(feita.estado()).as("%s", feita.corpo()).isEqualTo(201);
                    return feita.texto("numero");
                }
                assertThat(insistir(fatura("linhas", List.of(linha(), linha("descricao", "AVARIA")))).estado()).isEqualTo(500);
                return null;
            });
            assertThat(numeros.stream().filter(Objects::nonNull).sorted().toList())
                .isEqualTo(IntStream.range(primeiro, primeiro + 50).mapToObj("FAT/2027/%06d"::formatted).toList());
            var depois = gravado();
            assertThat(depois).isEqualTo(new Gravado(antes.faturas() + 50, antes.linhas() + 100, antes.lancamentos() + 50, antes.partidas() + 150, List.of(primeiro + 49)));
        } finally {
            bd.execute("DROP TRIGGER avaria ON fatura_linha");
        }
        assertThat(pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas")).isEmpty();
    }

    /** Numa máquina lenta, tantas ao mesmo tempo esperam demais por uma ligação. Faz-se como o Posto: repete-se o mesmo pedido. */
    private R insistir(Map<String, Object> pedido) {
        var r = emitir(pedido);
        for (int i = 0; i < 20 && r.estado() == 503; i++) {
            assertThat(r.codigo()).isEqualTo(BASE_DADOS_INDISPONIVEL);
            r = emitir(pedido);
        }
        return r;
    }

    @Test
    void cadaRecusaTemOSeuCodigoENaoDeixaRasto() {
        emitida(fatura());
        var inactivo = criarCliente();
        assertThat(pedir("DELETE", "/clientes/" + inactivo + "/activacao", admin, null).estado()).isEqualTo(204);
        var antes = gravado();
        var casos = Map.ofEntries(
            Map.entry(fatura("cliente", UUID.randomUUID()), NAO_ENCONTRADO),
            Map.entry(fatura("cliente", inactivo), CLIENTE_NAO_ATIVO),
            Map.entry(fatura("cliente", mz.gestpro.nucleo.Clientes.CONSUMIDOR_FINAL), CLIENTE_TECNICO),
            Map.entry(fatura("linhas", List.of(linha("produto", UUID.randomUUID()))), NAO_ENCONTRADO),
            Map.entry(fatura("linhas", List.of(linha("taxaIva", "0.17"))), TAXA_IVA_SEM_VIGENCIA),
            Map.entry(fatura("linhas", List.of(linha("taxaIva", "0"))), MOTIVO_ISENCAO_EM_FALTA),
            Map.entry(fatura("linhas", List.of(linha("taxaIva", "0", "motivoIsencao", "  "))), MOTIVO_ISENCAO_EM_FALTA),
            Map.entry(fatura("linhas", List.of(linha("desconto", "4855.01"))), DESCONTO_EXCEDE_A_LINHA),
            Map.entry(fatura("dataVencimento", INICIO.minusSeconds(1)), VENCIMENTO_ANTERIOR_A_EMISSAO),
            Map.entry(fatura("dataEmissao", em("2026-01-15T10:00:00Z")), SERIE_NAO_ENCONTRADA),
            Map.entry(fatura("dataEmissao", em("2027-01-15T22:00:00Z")), PEDIDO_INVALIDO), // já é amanhã em Maputo
            Map.entry(fatura("dataEmissao", INICIO.minus(Duration.ofDays(1))), DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE),
            Map.entry(fatura("linhas", List.of(linha("quantidade", "9999999999", "precoUnitario", "999999999999.99"))), VALOR_DEMASIADO_GRANDE));
        casos.forEach((pedido, codigo) -> assertThat(emitir(pedido).codigo()).as("%s", pedido).isEqualTo(codigo));
        assertThat(gravado()).isEqualTo(antes);
    }

    @Test
    void oPedidoMalFeitoNaoChegaAContar() {
        var antes = gravado();
        for (var l : List.of(linha("quantidade", "0"), linha("quantidade", "-1"), linha("quantidade", "1.23456"), linha("quantidade", "1e3"), linha("precoUnitario", "1.234"),
            linha("precoUnitario", "10000000000000"), linha("desconto", "-1"), linha("taxaIva", "16"), linha("descricao", ""), linha("descricao", "x".repeat(501)), linha("descricao", "a\0b"),
            linha("descricao", null), linha("taxaIva", null),
            linha("precoUnitario", 485.5), linha("quantidade", 10), linha("descricao", true)))
            assertThat(emitir(fatura("linhas", List.of(l))).codigo()).as("%s", l).isEqualTo(PEDIDO_INVALIDO);
        for (var data : List.<Object>of("+300000-01-01T00:00:00Z", "1999-12-31T23:59:59Z", "2101-01-01T00:00:00Z", 1_800_000_000, 1.5, ""))
            for (var campo : List.of("dataEmissao", "dataVencimento")) assertThat(emitir(fatura(campo, data)).codigo()).as("%s %s", campo, data).isEqualTo(PEDIDO_INVALIDO);
        // O que o contrato não conhece não se ignora: podia ser um desconto com o nome trocado.
        assertThat(emitir(fatura("moeda", "USD")).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(emitir(fatura("linhas", List.of(linha("Desconto", "10")))).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(emitir(fatura("linhas", List.of(linha("produto", "")))).codigo()).isEqualTo(PEDIDO_INVALIDO);
        for (var campo : List.of("id", "cliente", "dataEmissao", "dataVencimento", "linhas"))
            assertThat(emitir(fatura(campo, null)).codigo()).as(campo).isEqualTo(PEDIDO_INVALIDO);
        assertThat(emitir(fatura("linhas", List.of())).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(emitir(fatura("linhas", Collections.nCopies(201, linha()))).codigo()).isEqualTo(PEDIDO_INVALIDO);
        var meioPar = json(fatura("observacoes", "MEIO")).replace("MEIO", "\\ud83d");
        assertThat(pedir("POST", "/faturas", admin, meioPar).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(gravado()).isEqualTo(antes);
    }

    /** A conta da categoria (V9) segue da linha para o lançamento. */
    @Test
    void cadaProdutoCreditaAContaDaSuaCategoria() {
        var ids = new ArrayList<String>();
        var fabrico = pedir("POST", "/categorias", admin, Map.of("nome", "Fabrico " + unico())).texto("id");
        assertThat(pedir("PUT", "/categorias/" + fabrico + "/conta-vendas", admin, Map.of("conta", "712")).estado()).isLessThan(300);
        var produto = Map.<String, Object>of("nome", "Pão", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL");
        for (var p : List.of(com(produto, "sku", "C" + unico(), "categoria", fabrico), com(produto, "sku", "C" + unico()))) ids.add(pedir("POST", "/produtos", admin, p).texto("id"));
        var f = emitida(fatura("linhas", List.of(linha("produto", ids.get(0), "quantidade", "1", "precoUnitario", "100"), linha("produto", ids.get(1), "quantidade", "1", "precoUnitario", "30"))));
        var partidas = pedir("GET", "/contabilidade/lancamentos/" + f.texto("lancamento"), admin, null).corpo().get("partidas").valueStream()
            .map(p -> p.get("conta").asString() + " " + p.get("lado").asString() + " " + p.get("valor").asString()).toList();
        assertThat(partidas).containsExactlyInAnyOrder("411 DEBITO 150.80", "712 CREDITO 100.00", "711 CREDITO 30.00", "44331 CREDITO 20.80");
    }

    @Test
    void aEmissaoGuardaMilissegundosComoEntramNoHash() {
        assertThat(emitida(fatura("dataEmissao", "2027-01-15T09:00:00.999999Z")).texto("dataEmissao")).isEqualTo("2027-01-15T09:00:00.999Z");
        assertThat(pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas")).isEmpty();
    }

    @Test
    void aMaiorFaturaQueOContratoDeixaPassa() {
        var maior = linha("descricao", "語".repeat(500), "taxaIva", "0", "motivoIsencao", "語".repeat(500));
        assertThat(emitida(fatura("observacoes", "語".repeat(1000), "linhas", Collections.nCopies(200, maior))).corpo().get("linhas")).hasSize(200);
    }

    @Test
    void aBaseNaoDeixaAlterarNemApagarNemAcrescentar() {
        var id = emitida(fatura()).texto("id");
        assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200);
        var antes = gravado();
        for (var sql : List.of("UPDATE fatura SET total = total WHERE id = '%s'", "DELETE FROM fatura WHERE id = '%s'", "UPDATE fatura_linha SET descricao = 'x' WHERE fatura = '%s'",
            "DELETE FROM fatura_linha WHERE fatura = '%s'", "UPDATE fatura_pdf SET sha256 = sha256 WHERE fatura = '%s'", "DELETE FROM fatura_pdf WHERE fatura = '%s'"))
            assertThatThrownBy(() -> bd.execute(sql.formatted(id))).as(sql).hasMessageContaining("só aceita acréscimos");
        assertThatThrownBy(() -> bd.execute("TRUNCATE fatura CASCADE")).hasMessageContaining("só aceita acréscimos");
        assertThatThrownBy(() -> bd.execute("INSERT INTO fatura_linha SELECT fatura, 9, produto, descricao, quantidade, preco_unitario, desconto, taxa_iva, motivo_isencao, subtotal, iva, total, conta_vendas FROM fatura_linha WHERE ordem = 0 AND fatura = '%s'".formatted(id)))
            .hasMessageContaining("não batem");
        assertThat(gravado()).isEqualTo(antes);
    }
}
