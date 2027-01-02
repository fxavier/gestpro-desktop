package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.nucleo.TalaoLido;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Uma loja com uma Licença de demonstração: tudo o que dela sai diz que não tem valor fiscal. */
@TestPropertySource(properties = "teste.contexto=ensaio")
class DocumentosDeEnsaioTest extends CenarioDaExportacao {
    private static final String MARCA = "SEM VALOR FISCAL: DOCUMENTO DE ENSAIO", MES = "/faturacao/documentos-do-mes/csv?mes=2027-01";

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("tipo", "DEMONSTRACAO");
    }

    private R vendaDeUm() {
        var b = balcao();
        return vendida(b, venda(b, comStock("5")));
    }

    /** O caminho de cada documento, e o número. */
    private Map<String, String> umDeCada() {
        var quem = cliente();
        var linhas = List.of(Map.of("descricao", "Cimento 50 kg", "quantidade", "10", "precoUnitario", "485.50", "taxaIva", "0.16"));
        var factura = feito(201, pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", quem, "dataEmissao", INICIO, "dataVencimento", INICIO.plusSeconds(86_400), "linhas", linhas)));
        var recibo = feito(200, pedir("GET", "/faturas/" + vendaDeUm().texto("fatura"), admin, null));
        var credito = feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", factura.texto("id"), "motivo", MOTIVO, "dataEmissao", INICIO,
            "linhas", List.of(Map.of("ordem", 0, "quantidade", "1")))));
        var debito = feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", quem, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias", "dataEmissao", INICIO,
            "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16")))));
        return Map.of("/faturas/" + factura.texto("id"), factura.texto("numero"), "/faturas/" + recibo.texto("id"), recibo.texto("numero"),
            "/notas-credito/" + credito.texto("id"), credito.texto("numero"), "/notas-debito/" + debito.texto("id"), debito.texto("numero"));
    }

    @Test
    void cadaDocumentoSaiMarcadoNoTalaoENoPdfGuardadoEEEsseQueSeExporta() throws Exception {
        var documentos = umDeCada();
        assertThat(documentos.values()).allMatch(n -> n.matches("ENS-(FAT|FR|NC|ND)/2027/[0-9]{6}")).extracting(n -> n.split("/")[0]).doesNotHaveDuplicates();
        var entregues = new java.util.HashMap<String, byte[]>();
        for (var d : documentos.entrySet()) {
            for (int colunas : List.of(32, 42, 48)) {
                var id = UUID.randomUUID();
                var r = feito(201, pedir("POST", d.getKey() + "/impressoes", admin, Map.of("id", id, "colunas", colunas, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16))));
                var linhas = TalaoLido.de(r.texto("conteudo"), "windows-1252").linhas().stream().map(String::strip).toList();
                assertThat(linhas).as("%s, %s", d, colunas).startsWith("SEM VALOR FISCAL:", "DOCUMENTO DE ENSAIO").endsWith("SEM VALOR FISCAL:", "DOCUMENTO DE ENSAIO");
                feito(204, pedir("PUT", "/impressoes/" + id + "/resultado", admin, Map.of("resultado", "FALHOU"))); // para o PDF sair como foi guardado
            }
            var pdf = pedirBytes(d.getKey() + "/pdf", admin).corpo();
            assertThat(textoDe(pdf)).contains(MARCA).doesNotContain("2.ª via");
            entregues.put(d.getValue().replace('/', '-'), pdf);
            assertThat(textoDe(pedirBytes(d.getKey() + "/pdf", admin).corpo())).contains(MARCA, "2.ª via");
        }
        var pacote = exportar();
        entregues.forEach((numero, pdf) -> {
            var exportado = pacote.entrySet().stream().filter(f -> f.getKey().endsWith("/" + numero + ".pdf")).findFirst().orElseThrow();
            assertThat(exportado.getValue()).as(numero).isEqualTo(pdf);
            assertThat(texto(pacote.get("manifesto.sha256"))).contains(ExportacaoTest.sha256(pdf) + "  " + exportado.getKey());
            assertThat(bd.fetch("SELECT encode(sha256, 'hex') FROM fatura_pdf UNION ALL SELECT encode(sha256, 'hex') FROM nota_credito_pdf UNION ALL SELECT encode(sha256, 'hex') FROM nota_debito_pdf")
                .getValues(0, String.class)).as("o da base é o do ficheiro marcado").contains(ExportacaoTest.sha256(pdf));
        });
        assertThat(texto(pacote.get("LEIA-ME.txt")).lines()).anyMatch(l -> l.startsWith("dados/series-natureza.csv") && l.contains(MARCA));
        assertThat(linhas(pacote, "series-natureza")).containsExactly(Map.of("ensaio", "sim"));
    }

    @Test
    void oResumoDeCaixaLevaASoNoTopo() {
        var b = balcao();
        vendida(b, venda(b, comStock("5")));
        feito(200, fecharCaixa(b, "1116"));
        for (int colunas : List.of(32, 42, 48)) {
            var r = feito(200, pedir("POST", "/caixa/sessoes/" + b.caixa() + "/resumo", admin, Map.of("colunas", colunas, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16))));
            var t = TalaoLido.de(r.texto("conteudo"), "windows-1252");
            assertThat(t.legivel()).startsWith("[início][página 16][negrito]");
            assertThat(t.linhas().stream().map(String::strip)).startsWith("SEM VALOR FISCAL:", "DOCUMENTO DE ENSAIO", "Resumo de caixa").filteredOn("DOCUMENTO DE ENSAIO"::equals).hasSize(1);
            assertThat(t.linhas()).anyMatch(l -> l.startsWith("Sessão ENS-CXS/2027/"));
        }
    }

    /** Também num papel, cujo número não diz nada: aqui vale a marca da base. */
    @Test
    void oCsvDosDocumentosDoMesMarcaTodasAsLinhas() {
        umDeCada();
        var papel = "PAPEL " + unico();
        feito(201, pedir("POST", "/faturas/contingencia", admin, Map.of("id", UUID.randomUUID(), "numero", papel, "cliente", cliente(), "dataEmissao", "2027-01-10", "dataVencimento", "2027-02-09", "total", "116.00",
            "linhas", List.of(Map.of("descricao", "Areia", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16")))));
        var linhas = new ArrayList<>(List.of(new String(pedirBytes(MES, admin).corpo(), StandardCharsets.UTF_8).split("\r\n")));
        assertThat(linhas.removeFirst()).endsWith(";hash;marca");
        assertThat(linhas).hasSizeGreaterThanOrEqualTo(5).allMatch(l -> l.endsWith(";\"" + MARCA + "\"")).anyMatch(l -> l.contains(papel));
    }

    @Test
    void aSaudeDiLoSemSessaoAntesEDepoisDaPrimeiraSerie() {
        assertThat(pedirDe(null, "GET", "/saude", null, null).corpo().get("ensaio").asBoolean()).isTrue();
        umDeCada();
        assertThat(pedirDe(null, "GET", "/saude", null, null).corpo().get("ensaio").asBoolean()).isTrue();
    }

    private static String textoDe(byte[] pdf) throws Exception {
        try (var d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }
}
