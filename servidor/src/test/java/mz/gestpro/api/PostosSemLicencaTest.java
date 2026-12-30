package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.LIMITE_DE_POSTOS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=sem-licenca")
class PostosSemLicencaTest extends CenarioDaApi {
    @Override
    protected boolean comLicenca() {
        return false;
    }

    @Test
    void semLicencaSoHaOPostoDoAdministrador() {
        assertThat(pedir("GET", "/postos", admin, null).corpo().get("limite").asInt()).isEqualTo(1);
        var r = pedirDe(PostosDeTeste.novoSegredo(), "POST", "/postos", null, Map.of("codigo", codigoDeEmparelhamento(admin), "nome", "Segundo"));
        assertThat(r.codigo()).isEqualTo(LIMITE_DE_POSTOS);
    }
}
