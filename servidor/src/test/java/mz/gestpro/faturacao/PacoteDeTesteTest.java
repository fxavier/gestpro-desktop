package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import mz.gestpro.nucleo.Pacote;
import mz.gestpro.nucleo.TalaoLido;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** O servidor com a marca que o {@code instaladores/pacote-de-teste.mjs} põe no {@code build-info.properties}. */
@Import(PacoteDeTesteTest.Marca.class)
class PacoteDeTesteTest extends CenarioDeFaturacao {
    private static final String AVISO = "PACOTE DE TESTE, SEM VALOR FISCAL";

    @TestConfiguration
    static class Marca {
        @Bean
        @Primary
        Pacote deTeste() {
            return new Pacote(true);
        }
    }

    /** É por aqui que a janela sabe. */
    @Test
    void aVersaoDizQueEDeTesteNaSaudeENoDiagnostico() throws Exception {
        assertThat(pedir("GET", "/saude", null, null).texto("versao")).isEqualTo("0.1.0-teste");
        var versoes = "";
        try (var zip = new ZipInputStream(new ByteArrayInputStream(pedirBytes("/diagnostico", admin).corpo()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) if (e.getName().equals("versoes.json")) versoes = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(versoes).contains("0.1.0-teste");
    }

    /** O guardado fica como num pacote normal: marca-se a cópia, como na 2.ª via. */
    @Test
    void cadaPdfEntregueVaiMarcadoEOGuardadoNao() throws Exception {
        var id = emitida(fatura()).texto("id");
        var primeiro = textoDe(pedirBytes("/faturas/" + id + "/pdf", admin).corpo());
        assertThat(primeiro).contains(AVISO).doesNotContain(TalaoFiscal.SEGUNDA_VIA);
        assertThat(textoDe(pedirBytes("/faturas/" + id + "/pdf", admin).corpo())).contains(AVISO).contains(TalaoFiscal.SEGUNDA_VIA);
        assertThat(textoDe(Files.readAllBytes(Path.of(dados).resolve("faturas").resolve(id + ".pdf")))).doesNotContain(AVISO);
    }

    @Test
    void cadaTalaoVaiMarcado() {
        var id = emitida(fatura()).texto("id");
        for (var segundaVia : new boolean[] {false, true}) {
            var r = pedir("POST", "/faturas/" + id + "/impressoes", admin, Map.of("id", UUID.randomUUID(), "colunas", 32, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16)));
            assertThat(r.corpo().get("segundaVia").asBoolean()).isEqualTo(segundaVia);
            assertThat(TalaoLido.de(r.texto("conteudo"), "windows-1252").corrido()).contains(AVISO);
        }
    }

    @Test
    void asNotasTambemVaoMarcadas() throws Exception {
        var creditada = emitida(fatura()).texto("id");
        var notas = Map.of(
            "/notas-credito", Map.of("id", UUID.randomUUID(), "fatura", creditada, "motivo", "Artigo com defeito", "dataEmissao", INICIO, "linhas", List.of(Map.of("ordem", 0, "quantidade", "1"))),
            "/notas-debito", Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias", "dataEmissao", INICIO, "linhas",
                List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16"))));
        for (var n : notas.entrySet()) {
            var r = pedir("POST", n.getKey(), admin, n.getValue());
            assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
            var caminho = n.getKey() + "/" + r.texto("id");
            var talao = pedir("POST", caminho + "/impressoes", admin, Map.of("id", UUID.randomUUID(), "colunas", 32, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16)));
            assertThat(TalaoLido.de(talao.texto("conteudo"), "windows-1252").corrido()).as("%s", caminho).contains(AVISO);
            assertThat(textoDe(pedirBytes(caminho + "/pdf", admin).corpo())).as("%s", caminho).contains(AVISO);
        }
    }

    private static String textoDe(byte[] pdf) throws Exception {
        try (var d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }
}
