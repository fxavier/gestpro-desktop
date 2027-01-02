package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Uma base de ensaio que muda de computador por uma cópia verdadeira, sem Licença do computador novo. */
class EnsaioNasCopiasTest extends CenarioDeCopias {
    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("tipo", "DEMONSTRACAO");
    }

    private void mudarDeComputador(Path copia, String codigo) {
        computadorNovo();
        var r = ferramenta(codigo + "\n", "repor", copia.toString());
        assertThat(r.codigo()).as(r.texto()).isZero();
        arrancar();
        admin = entrar("admin");
    }

    @Test
    void aCopiaLevaOPdfJaMarcado() throws Exception {
        var codigo = codigoDeRecuperacao();
        activarCopias();
        var id = emitir(fatura()).texto("id");
        var pdf = pedirBytes("/faturas/" + id + "/pdf", admin).corpo();
        mudarDeComputador(copia(), codigo);
        var reposto = ler(Path.of(dados, "faturas", id + ".pdf"));
        assertThat(reposto).isEqualTo(pdf);
        try (var d = Loader.loadPDF(reposto)) {
            assertThat(new PDFTextStripper().getText(d)).contains("SEM VALOR FISCAL: DOCUMENTO DE ENSAIO");
        }
    }

    /** O Período provisório ainda não começou: basta a Licença que veio na cópia. */
    @Test
    void semLicencaDoComputadorNovoDecideAQueVeioNaCopia() {
        var codigo = codigoDeRecuperacao();
        activarCopias();
        mudarDeComputador(copia(), codigo);
        assertThat(contar("natureza")).isZero();
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(pedir("GET", "/saude", null, null).corpo().get("ensaio").asBoolean()).isTrue();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(pedir("POST", "/licenca/periodo-provisorio", admin, null).estado()).isEqualTo(201);
        assertThat(numero(fatura())).matches("ENS-FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }
}
