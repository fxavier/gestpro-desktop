package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.LIMITE_DE_POSTOS;
import static mz.gestpro.contratos.CodigoErro.POSTO_NAO_EMPARELHADO;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=posto-em-leitura") // gasta a licença e troca o Posto do administrador
class PostoEmLeituraTest extends CenarioDeFaturacao {
    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        licenca.put("limites", com(Map.of(), "utilizadores", null, "postos", 1, "armazens", null));
    }

    /** O único computador avariou-se com a Licença expirada: os documentos continuam a ser do cliente. */
    @Test
    void comALicencaExpiradaSubstituiSeOUnicoPostoELeSeUmaFatura() {
        var fatura = emitida(fatura()).texto("id");
        var avariado = PostosDeTeste.principal(dados);
        relogio.agora = INICIO.plus(Duration.ofDays(300));

        var resposta = enviar(null, "POST", "/recuperacao", null, Map.of("codigoRecuperacao", codigoDeRecuperacao(), "nomeUtilizador", "admin", "palavraPasse", PALAVRA_PASSE));
        assertThat(resposta.statusCode()).isEqualTo(200);
        var novo = PostosDeTeste.novo(resposta);
        var sessao = entrar("admin", novo);
        assertThat(pedir("GET", "/licenca", sessao, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(pedir("GET", "/faturas/" + fatura, sessao, null).estado()).isEqualTo(200);
        assertThat(pedirBytes("/faturas/" + fatura + "/pdf", sessao).estado()).isEqualTo(200);

        assertThat(pedirDe(avariado, "GET", "/sessao/operadores", null, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        // O limite é o da última Licença, mesmo expirada.
        var segundo = pedirDe(null, "POST", "/postos", null, Map.of("codigo", codigoDeEmparelhamento(sessao), "nome", "Segundo"));
        assertThat(segundo.codigo()).isEqualTo(LIMITE_DE_POSTOS);
    }
}
