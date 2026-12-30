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
        assertThat(pdf(id).corpo()).isEqualTo(primeiro.corpo());
        assertThat(bd.fetchSingle("SELECT sha256 FROM fatura_pdf WHERE fatura = '" + id + "'").get(0, byte[].class)).isEqualTo(MessageDigest.getInstance("SHA-256").digest(primeiro.corpo()));
    }

    @Test
    void oitoPedidosAoMesmoTempoRecebemOMesmoFicheiro() throws Exception {
        var id = emitida(fatura()).texto("id");
        var todos = aoMesmoTempo(8, i -> pdf(id));
        assertThat(todos).allSatisfy(p -> assertThat(p.corpo()).isEqualTo(todos.getFirst().corpo()));
        assertThat(pdf(id).corpo()).isEqualTo(todos.getFirst().corpo());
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
        assertThat(pdf(id).corpo()).isEqualTo(original);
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
    void deUmaFaturaQueNaoExisteNaoHaPdf() {
        assertThat(pdf(UUID.randomUUID().toString()).codigo()).isEqualTo(NAO_ENCONTRADO);
    }
}
