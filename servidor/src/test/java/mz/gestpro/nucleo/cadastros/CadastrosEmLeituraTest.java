package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.INSTALACAO_EM_LEITURA;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Sem licença válida consulta-se, e nada entra: nem à mão, nem por ficheiro, nem a simular. */
@TestPropertySource(properties = "teste.contexto=cadastros-em-leitura")
class CadastrosEmLeituraTest extends CenarioDaApi {
    @Override
    protected boolean comLicenca() {
        return false;
    }

    @Test
    void consultaSeMasNaoSeCriaNemSeImporta() {
        for (var caminho : List.of("/fornecedores", "/auditoria")) assertThat(pedir("GET", caminho, admin, null).estado()).as(caminho).isEqualTo(200);
        var caminho = "/fornecedores/" + UUID.randomUUID();
        assertThat(List.of(
            pedir("POST", "/fornecedores", admin, FornecedoresTest.fornecedor()),
            pedir("PUT", caminho, admin, FornecedoresTest.fornecedor()),
            pedir("PUT", caminho + "/activacao", admin, null),
            pedir("DELETE", caminho + "/activacao", admin, null))).extracting(R::codigo).containsOnly(INSTALACAO_EM_LEITURA);
        for (var cadastro : List.of("clientes", "fornecedores"))
            assertThat(pedir("POST", "/" + cadastro + "/importacao", admin, Map.of("nomeFicheiro", "a.csv", "conteudo", "bm9tZQ==", "simular", true)).codigo()).as(cadastro).isEqualTo(INSTALACAO_EM_LEITURA);
    }
}
