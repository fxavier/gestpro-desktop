package mz.gestpro.nucleo.cadastros;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Empresas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=sem-licenca")
class EmpresaSemLicencaTest extends CenarioDaApi {
    @Autowired Empresas empresas;

    @Override
    protected boolean comLicenca() {
        return false;
    }

    @Test
    void consultaSeEmBrancoMasNaoHaEmitente() {
        var r = pedir("GET", "/empresa", admin, null);
        assertThat(r.estado()).isEqualTo(200);
        assertThat(r.corpo().isEmpty()).isTrue();
        assertThatThrownBy(empresas::emitente).hasMessage("EMPRESA_POR_PREENCHER");
    }
}
