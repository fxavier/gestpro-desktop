package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.CODIGO_RECUPERACAO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.CONTA_BLOQUEADA;
import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.PostosDeTeste;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=codigo-de-recuperacao") // gasta o código e bloqueia contas
class CodigoDeRecuperacaoTest extends CenarioDaApi {
    @Autowired DSLContext bd;

    @Test
    void umCodigoNovoAnulaOAnteriorEFicaNoRegisto() {
        var anterior = codigoDeRecuperacao();
        assertThat(gerar(admin, "não é esta").codigo()).isEqualTo(CREDENCIAIS_INVALIDAS);
        assertThat(ultimasAccoes(1)).containsExactly("MUDANCA_FALHADA");
        var r = gerar(admin, PALAVRA_PASSE);
        assertThat(r.estado()).isEqualTo(201);
        assertThat(r.corpo().propertyNames()).containsExactly("codigoRecuperacao");
        assertThat(ultimasAccoes(1)).containsExactly("CODIGO_RECUPERACAO_GERADO");
        assertThat(pedir("GET", "/sessao", admin, null).estado()).as("a sessão continua").isEqualTo(200);

        var segredo = PostosDeTeste.principal(dados);
        assertThat(recuperar(segredo, anterior).codigo()).isEqualTo(CODIGO_RECUPERACAO_INVALIDO);
        assertThat(recuperar(segredo, r.texto("codigoRecuperacao")).estado()).isEqualTo(200);
    }

    @Test
    void aPalavraPasseErradaContaAntesDeSeComparar() throws Exception {
        var outro = entrarComo("ADMIN");
        var codigos = aoMesmoTempo(16, i -> gerar(outro, "não é esta").codigo());
        assertThat(codigos).containsOnly(CREDENCIAIS_INVALIDAS, CONTA_BLOQUEADA).filteredOn(CREDENCIAIS_INVALIDAS::equals).hasSize(10);
        assertThat(gerar(outro, PALAVRA_PASSE).codigo()).isEqualTo(CONTA_BLOQUEADA);
        assertThat(gerar(entrarComo("OPERADOR"), PALAVRA_PASSE).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    private R gerar(String testemunho, String palavraPasse) {
        return pedir("POST", "/recuperacao/codigo", testemunho, Map.of("palavraPasse", palavraPasse));
    }

    private List<String> ultimasAccoes(int quantas) {
        return bd.fetch("SELECT accao FROM registo_acesso ORDER BY id DESC LIMIT ?", quantas).getValues(0, String.class);
    }
}
