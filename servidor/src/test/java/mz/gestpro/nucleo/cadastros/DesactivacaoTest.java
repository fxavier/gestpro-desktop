package mz.gestpro.nucleo.cadastros;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** O motivo de quem desactiva um cliente ou um fornecedor (F-15) fica na auditoria. É opcional, como no gespro. */
class DesactivacaoTest extends CenarioDaApi {
    @ParameterizedTest
    @ValueSource(strings = {"clientes", "fornecedores"})
    void oMotivoFicaNaAuditoria(String recurso) {
        var id = criar(recurso);
        assertThat(pedir("DELETE", "/" + recurso + "/" + id + "/activacao", admin, Map.of("motivo", "  Deixou de trabalhar connosco ")).estado()).isEqualTo(204);

        assertThat(desactivacao(id).get("depois").get("motivo").asString()).isEqualTo("Deixou de trabalhar connosco");
    }

    /** O ecrã de hoje não manda corpo, e um motivo em branco é nenhum. */
    @ParameterizedTest
    @ValueSource(strings = {"clientes", "fornecedores"})
    void semMotivoDesactivaNaMesma(String recurso) {
        for (Object corpo : new Object[] {null, Map.of(), Map.of("motivo", "  ")}) {
            var id = criar(recurso);
            assertThat(pedir("DELETE", "/" + recurso + "/" + id + "/activacao", admin, corpo).estado()).isEqualTo(204);
            assertThat(desactivacao(id).get("depois").has("motivo")).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"clientes", "fornecedores"})
    void recusaUmMotivoComprido(String recurso) {
        var id = criar(recurso);
        var r = pedir("DELETE", "/" + recurso + "/" + id + "/activacao", admin, Map.of("motivo", "x".repeat(501)));
        assertThat(r.codigo()).isEqualTo(CodigoErro.PEDIDO_INVALIDO);
        assertThat(pedir("GET", "/" + recurso + "/" + id, admin, null).corpo().get("activo").asBoolean()).isTrue();
    }

    private String criar(String recurso) {
        var dados = Map.<String, Object>of("nome", "Quem " + unico(), "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
        var r = pedir("POST", "/" + recurso, admin, recurso.equals("fornecedores") ? com(dados, "codigo", "F" + unico()) : dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    /** Pela operação e não pela posição: com o relógio de teste parado, criar e desactivar têm o mesmo instante. */
    private JsonNode desactivacao(String id) {
        return pedir("GET", "/auditoria?entidadeId=" + id, admin, null).corpo().get("itens").valueStream().filter(f -> f.get("operacao").asString().equals("DESACTIVAR")).findFirst().orElseThrow();
    }
}
