package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Quem pede suporte pode ser precisamente quem não tem licença. */
@TestPropertySource(properties = "teste.contexto=diagnostico-sem-licenca")
class DiagnosticoSemLicencaTest extends CenarioDaApi {
    @Override
    protected boolean comLicenca() {
        return false;
    }

    @Test
    void tiraSeOPacote() {
        assertThat(pedirBytes("/diagnostico", admin).estado()).isEqualTo(200);
    }
}
