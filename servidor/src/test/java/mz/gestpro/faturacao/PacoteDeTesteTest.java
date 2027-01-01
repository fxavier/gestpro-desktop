package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import mz.gestpro.nucleo.TalaoLido;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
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
        BuildProperties deTeste() {
            var p = new Properties();
            p.put("version", "0.1.0");
            p.put("teste", "true");
            return new BuildProperties(p);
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

    private static String textoDe(byte[] pdf) throws Exception {
        try (var d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }
}
