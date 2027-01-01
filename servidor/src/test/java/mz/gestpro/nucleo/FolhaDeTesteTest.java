package mz.gestpro.nucleo;

import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.SESSAO_INVALIDA;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import mz.gestpro.CenarioDaApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class FolhaDeTesteTest extends CenarioDaApi {
    @Autowired org.jooq.DSLContext bd;

    private R folha(String quem, int colunas, String pagina, int numero) {
        return pedir("POST", "/impressoes/prova", quem, Map.of("colunas", colunas, "paginaDeCodigo", Map.of("nome", pagina, "numero", numero)));
    }

    /** O operador escolhe a linha que lê bem: cada uma está escrita na página que anuncia. */
    @Test
    void cadaPaginaEscreveSeComASua() {
        for (int colunas : List.of(32, 42, 48)) {
            var r = folha(admin, colunas, "IBM850", 2);
            assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
            var folha = TalaoLido.de(r.texto("conteudo"), "IBM850");
            assertThat(folha.maiorLinha()).as("a régua ocupa a largura toda").isEqualTo(colunas);
            assertThat(folha.linhas()).contains("1234567890".repeat(5).substring(0, colunas));
            assertThat(folha.paginas()).containsExactly(2, 16, 19, 3, 2);
            assertThat(folha.gaveta()).isZero();
            assertThat(folha.cortes()).isEqualTo(1);
            var octetos = new String(Base64.getDecoder().decode(r.texto("conteudo")), StandardCharsets.ISO_8859_1);
            for (var pagina : List.of("windows-1252", "IBM00858", "IBM860", "IBM850"))
                assertThat(octetos).as(pagina).contains(new String("ção ÁÉÍÓÚ ãõ ª º".getBytes(java.nio.charset.Charset.forName(pagina)), StandardCharsets.ISO_8859_1));
        }
    }

    @Test
    void aDoPedidoTambemSaiSeOModeloLheDerOutroNumero() {
        assertThat(TalaoLido.de(folha(admin, 32, "IBM860", 25).texto("conteudo"), "IBM860").paginas()).containsExactly(25, 25, 16, 19, 3, 2);
    }

    @Test
    void naoGravaNadaENaoPrecisaDePermissoes() {
        var leitor = entrarComo("LEITURA");
        int antes = bd.fetchCount(mz.gestprobd.Tables.IMPRESSAO); // as classes partilham a base
        assertThat(folha(leitor, 42, "IBM860", 3).estado()).isEqualTo(200);
        assertThat(bd.fetchCount(mz.gestprobd.Tables.IMPRESSAO)).isEqualTo(antes);
        assertThat(folha(null, 42, "IBM860", 3).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(folha(leitor, 41, "IBM860", 3).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(folha(leitor, 42, "IBM437", 0).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }
}
