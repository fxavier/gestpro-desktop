package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=pdfs") // estraga a pasta das faturas
class PdfsDasFaturasTest extends CenarioDeFaturacao {
    private Bytes pdf(String id) {
        return pedirBytes("/faturas/" + id + "/pdf", admin);
    }

    @Test
    void geraSeUmaVezComOsDadosDaEmissaoEFicaComOSeuSha256() throws Exception {
        var id = emitida(fatura()).texto("id");
        assertThat(contar("fatura_pdf")).as("a emissão não espera pelo PDF").isEqualTo(bd.fetchCount(org.jooq.impl.DSL.table("fatura_pdf"), org.jooq.impl.DSL.condition("fatura <> '" + id + "'")));
        var antigo = pedir("GET", "/clientes/" + cliente, admin, null).corpo();
        assertThat(pedir("PUT", "/clientes/" + cliente, admin, Map.of("nome", "Nome Novo", "tipo", "JURIDICA", "nuit", antigo.get("nuit").asString(), "diasPagamento", 0)).estado()).isEqualTo(200);

        var primeiro = pdf(id);
        assertThat(primeiro.tipo()).isEqualTo("application/pdf");
        try (var documento = Loader.loadPDF(primeiro.corpo())) {
            assertThat(new PDFTextStripper().getText(documento)).contains("Mercearia Central").doesNotContain("Nome Novo");
        }
        assertThat(textoDe(primeiro.corpo())).doesNotContain(MARCA);
        assertThat(guardado(id)).as("a primeira entrega é o ficheiro guardado").isEqualTo(primeiro.corpo());
        for (int vez = 0; vez < 2; vez++) assertThat(textoDe(pdf(id).corpo()).replace(MARCA + "\n", "")).as("só muda a marca").isEqualTo(textoDe(primeiro.corpo()));
        assertThat(guardado(id)).as("marca-se uma cópia").isEqualTo(primeiro.corpo());
        assertThat(bd.fetchSingle("SELECT sha256 FROM fatura_pdf WHERE fatura = '" + id + "'").get(0, byte[].class)).isEqualTo(MessageDigest.getInstance("SHA-256").digest(primeiro.corpo()));
    }

    @Test
    void deOitoPedidosAoMesmoTempoSoUmRecebeOFicheiroSemMarca() throws Exception {
        var id = emitida(fatura()).texto("id");
        var todos = aoMesmoTempo(8, i -> pdf(id));
        var original = guardado(id);
        assertThat(todos).filteredOn(p -> java.util.Arrays.equals(p.corpo(), original)).hasSize(1);
        assertThat(todos).filteredOn(p -> marcado(p.corpo())).hasSize(7);
        assertThat(marcado(pdf(id).corpo())).isTrue();
        assertThat(guardado(id)).isEqualTo(original);
        assertThat(impressoes(id)).as("as recusas não contam, e cada entrega conta uma vez").isEqualTo(9);
    }

    @Test
    void alteradoOuEmFaltaRecusaSe() throws Exception {
        var id = emitida(fatura()).texto("id");
        var original = pdf(id).corpo();
        var ficheiro = Path.of(dados).resolve("faturas").resolve(id + ".pdf");
        Files.write(ficheiro, new byte[] {1, 2, 3});
        assertThat(pdf(id).codigo()).isEqualTo(PDF_ALTERADO);
        Files.delete(ficheiro);
        assertThat(pdf(id).codigo()).isEqualTo(PDF_ALTERADO);
        Files.write(ficheiro, original);
        assertThat(impressoes(id)).as("o que não se entregou não fica registado").isEqualTo(1);
        assertThat(marcado(pdf(id).corpo())).isTrue();
        assertThat(guardado(id)).isEqualTo(original);
    }

    /** Prova 4 do desenho, no A4: a marca está em todas as folhas, também nas notas, e o talão e o PDF contam um para o outro. */
    @Test
    void aSegundaEntregaVaiMarcadaEmTodasAsFolhas() throws Exception {
        var longa = emitida(fatura("linhas", java.util.Collections.nCopies(120, linha()))).texto("id");
        assertThat(textoDe(pdf(longa).corpo())).doesNotContain(MARCA);
        try (var d = Loader.loadPDF(pdf(longa).corpo())) {
            assertThat(d.getNumberOfPages()).isGreaterThan(2);
            assertThat(d.getDocumentInformation().getTitle()).endsWith("(" + MARCA + ")");
            var texto = new PDFTextStripper();
            for (int i = 1; i <= d.getNumberOfPages(); i++) {
                texto.setStartPage(i);
                texto.setEndPage(i);
                assertThat(texto.getText(d).lines().filter(MARCA::equals)).as("folha %s", i).hasSize(1);
            }
        }
        var talao = Map.of("id", UUID.randomUUID(), "colunas", 42, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 3));
        var primeiroOTalao = emitida(fatura()).texto("id");
        assertThat(pedir("POST", "/faturas/" + primeiroOTalao + "/impressoes", admin, talao).corpo().get("segundaVia").asBoolean()).isFalse();
        assertThat(marcado(pdf(primeiroOTalao).corpo())).isTrue();
        assertThat(pedir("PUT", "/impressoes/" + talao.get("id") + "/resultado", admin, Map.of("resultado", "FALHOU")).estado()).isEqualTo(204);
        assertThat(marcado(pdf(primeiroOTalao).corpo())).as("o PDF que já se entregou continua a contar").isTrue();

        var nota = "/notas-credito/" + pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", longa, "motivo", "Devolvido", "dataEmissao", relogio.agora,
            "linhas", java.util.List.of(Map.of("ordem", 0, "quantidade", "1")))).texto("id") + "/pdf";
        assertThat(marcado(pedirBytes(nota, admin).corpo())).isFalse();
        assertThat(marcado(pedirBytes(nota, admin).corpo())).isTrue();
    }

    private static final String MARCA = "2.ª via";

    private static boolean marcado(byte[] pdf) {
        return textoDe(pdf).contains(MARCA);
    }

    private static String textoDe(byte[] pdf) {
        try (var d = Loader.loadPDF(pdf)) {
            var texto = new PDFTextStripper();
            texto.setLineSeparator("\n"); // por omissão é o do sistema
            texto.setPageEnd("\n");
            return texto.getText(d);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private byte[] guardado(String id) throws Exception {
        return Files.readAllBytes(Path.of(dados).resolve("faturas").resolve(id + ".pdf"));
    }

    private int impressoes(String id) {
        return pedir("GET", "/faturas/" + id + "/impressoes", admin, null).corpo().get("total").asInt();
    }

    @Test
    void seNaoSeConseguirGravarAFaturaFicaEOPedidoSeguinteGera() throws Exception {
        var id = emitida(fatura()).texto("id");
        var pasta = Path.of(dados).resolve("faturas");
        var guardada = pasta.resolveSibling("faturas-guardada");
        if (Files.exists(pasta)) Files.move(pasta, guardada);
        Files.writeString(pasta, "um ficheiro onde devia estar a pasta");
        try {
            assertThat(pdf(id).codigo()).isEqualTo(PDF_POR_GERAR);
            assertThat(pedir("GET", "/faturas/" + id, admin, null).estado()).isEqualTo(200);
        } finally {
            Files.delete(pasta);
            if (Files.exists(guardada)) Files.move(guardada, pasta);
        }
        assertThat(pdf(id).estado()).isEqualTo(200);
    }

    @Test
    void deUmaFaturaAlteradaNaBaseNaoSeFazPdf() {
        emitida(fatura());
        var id = emitida(fatura()).texto("id");
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            t.dsl().execute("UPDATE fatura_linha SET descricao = 'Outra coisa' WHERE ordem = 0 AND fatura = '" + id + "'");
        });
        assertThat(pdf(id).codigo()).isEqualTo(FATURA_ALTERADA);
        assertThat(bd.fetchExists(org.jooq.impl.DSL.table("fatura_pdf"), org.jooq.impl.DSL.condition("fatura = '" + id + "'"))).isFalse();
    }

    /** Desenhar demora e não pode prender ligações à base: são dez para todos os Postos. */
    @Test
    void quinzePdfPesadosNaoParamOServidor() throws Exception {
        var pesada = linha("descricao", "palavra ".repeat(62), "taxaIva", "0", "motivoIsencao", "palavra ".repeat(62));
        var ids = new java.util.ArrayList<String>();
        for (int i = 0; i < 15; i++) ids.add(emitida(fatura("linhas", java.util.Collections.nCopies(200, pesada))).texto("id"));
        assertThat(aoMesmoTempo(30, i -> i < 15 ? pdf(ids.get(i)).estado() : pedir("GET", "/clientes", admin, null).estado())).containsOnly(200);
    }

    @Test
    void deUmaFaturaQueNaoExisteNaoHaPdf() {
        assertThat(pdf(UUID.randomUUID().toString()).codigo()).isEqualTo(NAO_ENCONTRADO);
    }
}
