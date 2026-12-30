package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Empresas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=empresa") // a empresa é uma só: quem a preenche não partilha a base
class EmpresaTest extends CenarioDaApi {
    @Autowired Empresas empresas;

    static Map<String, Object> empresa() {
        return Map.of("endereco", "Av. Eduardo Mondlane, 1", "cidade", "Maputo", "provincia", "Maputo Cidade", "regimeIva", "NORMAL");
    }

    @Test
    void preencheSubstituiEDaOEmitente() {
        var vazia = pedir("GET", "/empresa", admin, null);
        assertThat(vazia.estado()).isEqualTo(200);
        assertThat(vazia.corpo().propertyNames()).containsExactlyInAnyOrder("nome", "nuit");
        assertThatThrownBy(empresas::emitente).hasMessage("EMPRESA_POR_PREENCHER");

        var gravada = pedir("PUT", "/empresa", admin, com(empresa(), "cidade", "  Matola ", "telefone", "84 111", "email", "geral@exemplo.co.mz"));
        assertThat(gravada.estado()).isEqualTo(200);
        assertThat(gravada.texto("cidade")).isEqualTo("Matola");
        assertThat(gravada.texto("nome")).isEqualTo("Exemplo, Lda.");
        assertThat(pedir("GET", "/empresa", admin, null).corpo()).isEqualTo(gravada.corpo());
        assertThat(empresas.emitente()).isEqualTo(new Empresas.Emitente("Exemplo, Lda.", "400000000",
            "Av. Eduardo Mondlane, 1, Matola, Maputo Cidade", "84 111 · geral@exemplo.co.mz", "NORMAL"));

        assertThat(pedir("PUT", "/empresa", admin, com(empresa(), "telefone", " ", "email", "a@b.mz", "regimeIva", "ISENTO")).corpo().has("telefone")).isFalse();
        assertThat(empresas.emitente().contacto()).isEqualTo("a@b.mz");
        assertThat(empresas.emitente().regimeIva()).isEqualTo("ISENTO");
        pedir("PUT", "/empresa", admin, com(empresa(), "telefone", "84 111"));
        assertThat(empresas.emitente().contacto()).isEqualTo("84 111");
        pedir("PUT", "/empresa", admin, empresa());
        assertThat(empresas.emitente().contacto()).isNull();

        // Preenchida, mas sem o titular: a licença desapareceu da pasta.
        var licenca = ficheiros.ler("licenca/licenca.lic").orElseThrow();
        ficheiros.apagar("licenca/licenca.lic");
        try {
            assertThatThrownBy(empresas::emitente).hasMessage("EMPRESA_POR_PREENCHER");
            assertThat(pedir("GET", "/empresa", admin, null).corpo().propertyNames()).contains("endereco").doesNotContain("nome", "nuit");
        } finally {
            ficheiros.gravar("licenca/licenca.lic", licenca);
        }
    }

    @Test
    void cadaCampoInvalidoTemASuaMensagem() {
        var casos = List.of(
            new Object[] {"endereco", null}, new Object[] {"endereco", " "}, new Object[] {"endereco", "x".repeat(201)}, new Object[] {"endereco", "\u0000"},
            new Object[] {"cidade", null}, new Object[] {"cidade", "x".repeat(101)}, new Object[] {"cidade", "\u0000"},
            new Object[] {"provincia", null}, new Object[] {"provincia", "x".repeat(101)}, new Object[] {"provincia", "\u0000"},
            new Object[] {"telefone", "1".repeat(21)}, new Object[] {"telefone", "\u0000"},
            new Object[] {"email", "errado"}, new Object[] {"email", "a@" + "b".repeat(196) + ".mz"},
            new Object[] {"regimeIva", null}, new Object[] {"regimeIva", "OUTRO"});
        for (var caso : casos) recusaOCampo("PUT", "/empresa", com(empresa(), (String) caso[0], caso[1]), (String) caso[0]);
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var leitura = entrarComo("LEITURA");
        assertThat(pedir("GET", "/empresa", leitura, null).estado()).isEqualTo(200);
        assertThat(pedir("PUT", "/empresa", leitura, empresa()).codigo()).isEqualTo(SEM_PERMISSAO);
    }
}
