package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** Quem pede suporte pode ser precisamente quem não tem licença. */
@TestPropertySource(properties = "teste.contexto=diagnostico-sem-licenca")
class DiagnosticoSemLicencaTest extends CenarioDaApi {
    @Override
    protected boolean comLicenca() {
        return false;
    }

    @Test
    void tiraSeOPacoteSemNenhumaSeccaoFalhada() throws Exception {
        var r = pedirBytes("/diagnostico", admin);
        assertThat(r.estado()).isEqualTo(200);
        var seccoes = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(r.corpo()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry(), seccoes++)
                assertThat(JsonMapper.shared().readTree(zip.readAllBytes()).has("erro")).as(e.getName()).isFalse();
        }
        assertThat(seccoes).isEqualTo(8);
    }
}
