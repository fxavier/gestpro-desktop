package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Uma Licença com Compras. Depois de cada teste não fica nenhum circuito activo: só cabe um de cada tipo na Instalação. */
@TestPropertySource(properties = "teste.contexto=compras")
abstract class CenarioDeCompras extends CenarioDaApi {
    static final String REQUISICAO = "REQUISICAO_COMPRA", PEDIDO = "PEDIDO_COMPRA";

    /** @param sessao nula enquanto não entrar */
    record Pessoa(String id, String nome, String sessao) {}

    @Autowired DSLContext bd;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("modulos", List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS", "COMPRAS"));
    }

    @AfterEach
    void semCircuitosActivos() {
        var r = pedir("GET", "/compras/circuitos", admin, null);
        if (r.estado() != 200) return;
        for (var c : r.corpo()) if (c.get("activo").asBoolean()) feito(200, pedir("POST", "/compras/circuitos/" + c.get("id").asString() + "/activacao", admin, Map.of("activo", false)));
    }

    /** Sem entrar: um Posto e uma sessão por pessoa demoram. */
    Pessoa criarPessoa(String papel) {
        var nome = "Pessoa " + unico();
        var id = feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nomeDeUtilizador(nome), "nome", nome, "palavraPasse", PALAVRA_PASSE, "papeis", List.of(papel)))).texto("id");
        return new Pessoa(id, nome, null);
    }

    Pessoa pessoa(String papel) {
        var p = criarPessoa(papel);
        return new Pessoa(p.id(), p.nome(), entrar(nomeDeUtilizador(p.nome())));
    }

    private static String nomeDeUtilizador(String nome) {
        return nome.replace("Pessoa ", "u");
    }

    void desactivar(Pessoa p) {
        feito(204, pedir("DELETE", "/utilizadores/" + p.id() + "/activacao", admin, null));
    }

    static Map<String, Object> nivel(int nivel, String minimo, String maximo, String quorum, Pessoa... aprovadores) {
        var ids = new ArrayList<String>();
        for (var a : aprovadores) ids.add(a.id());
        return com(Map.of(), "nivel", nivel, "nome", "Nível " + nivel, "minimo", minimo, "maximo", maximo, "quorum", quorum, "aprovadores", ids);
    }

    static Map<String, Object> circuito(String tipo, Object... niveis) {
        return com(Map.of(), "id", UUID.randomUUID().toString(), "tipo", tipo, "nome", "Circuito " + unico(), "activo", true, "niveis", List.of(niveis));
    }

    /** O corpo de uma alteração: sem o que não muda. */
    static Map<String, Object> dados(Map<String, Object> circuito, Object... mudancas) {
        var d = com(circuito, mudancas);
        d.remove("id");
        d.remove("tipo");
        return d;
    }

    R criado(String caminho, Object corpo) {
        return feito(201, pedir("POST", caminho, admin, corpo));
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    int contar(String sql, Object... valores) {
        return bd.fetchOne(sql, valores).get(0, Integer.class);
    }

    /** As operações que a auditoria tem deste documento, sem ordem: com o relógio parado são todas do mesmo instante. */
    List<String> auditoria(String id) {
        return pedir("GET", "/auditoria?entidadeId=" + id, admin, null).corpo().get("itens").valueStream().map(f -> f.get("operacao").asString()).toList();
    }
}
