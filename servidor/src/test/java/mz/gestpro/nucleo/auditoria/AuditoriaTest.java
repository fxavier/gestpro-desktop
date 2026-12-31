package mz.gestpro.nucleo.auditoria;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.Auditoria;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AuditoriaTest extends CenarioDaApi {
    @Autowired Auditoria auditoria;
    @Autowired DSLContext bd;
    @Autowired PlatformTransactionManager gestor;

    private static Map<String, Object> pessoa() {
        return Map.of("nome", "Padaria Sol", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
    }

    private static Map<String, Object> produto() {
        return Map.of("sku", "P" + unico(), "nome", "Arroz 5 kg", "unidadeMedida", "un", "precoVenda", "450", "categoriaIva", "NORMAL");
    }

    private String criar(String caminho, Map<String, Object> dados) {
        var r = pedir("POST", caminho, admin, dados);
        assertThat(r.estado()).as("%s %s", caminho, r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    private void fazer(String metodo, String caminho, Object corpo, int estado) {
        relogio.agora = relogio.agora.plusSeconds(1);
        assertThat(pedir(metodo, caminho, admin, corpo).estado()).as("%s %s", metodo, caminho).isEqualTo(estado);
    }

    private List<JsonNode> factos(String entidade, String id) {
        var pagina = pedir("GET", "/auditoria?entidade=" + entidade + "&entidadeId=" + id, admin, null).corpo();
        assertThat(pagina.get("total").asInt()).isEqualTo(pagina.get("itens").size());
        return pagina.get("itens").valueStream().toList();
    }

    private static JsonNode json(String texto) {
        return JsonMapper.shared().readTree(texto);
    }

    /** Cria, altera um campo, repete a alteração, desactiva e reactiva duas vezes: só conta o que mudou. */
    private void percorrer(String entidade, String caminho, Map<String, Object> dados, String campo, Object valor, String antes, String depois, String activo) {
        var autor = UUID.fromString(pedir("GET", "/sessao", admin, null).texto("id"));
        var id = criar(caminho, dados);
        for (int i = 0; i < 2; i++) fazer("PUT", caminho + "/" + id, com(dados, campo, valor), 200);
        for (int i = 0; i < 2; i++) fazer("DELETE", caminho + "/" + id + "/activacao", null, 204);
        for (int i = 0; i < 2; i++) fazer("PUT", caminho + "/" + id + "/activacao", null, 204);

        var factos = factos(entidade, id);
        assertThat(factos).as(entidade).extracting(f -> f.get("operacao").asString()).containsExactly("ACTIVAR", "DESACTIVAR", "ALTERAR", "CRIAR");
        assertThat(factos).allSatisfy(f -> {
            assertThat(f.get("autor").asString()).isEqualTo(autor.toString());
            assertThat(f.get("entidade").asString()).isEqualTo(entidade);
            assertThat(f.get("entidadeId").asString()).isEqualTo(id);
        });
        assertThat(factos.get(0).get("antes")).isEqualTo(json("{\"" + activo + "\":false}"));
        assertThat(factos.get(0).get("depois")).isEqualTo(json("{\"" + activo + "\":true}"));
        assertThat(factos.get(1).get("depois")).isEqualTo(json("{\"" + activo + "\":false}"));
        assertThat(factos.get(2).get("antes")).isEqualTo(json(antes));
        assertThat(factos.get(2).get("depois")).isEqualTo(json(depois));
        assertThat(factos.get(3).has("antes")).as("ao criar não há antes").isFalse();
        assertThat(factos.get(3).get("depois").get("nome").asString()).isEqualTo(dados.get("nome"));
    }

    @Test
    void cadaMudancaDeCadastroFicaRegistadaComOQueMudou() {
        percorrer("cliente", "/clientes", pessoa(), "diasPagamento", 60, "{\"dias_pagamento\":30}", "{\"dias_pagamento\":60}", "activo");
        percorrer("cliente", "/clientes", pessoa(), "limiteCredito", "5000", "{\"limite_credito\":\"0.00\"}", "{\"limite_credito\":\"5000.00\"}", "activo");
        percorrer("conta_bancaria", "/contas-bancarias", Map.of("nome", "BCI " + unico(), "tipo", "BANCO", "conta", "121"), "conta", "122", "{\"conta\":\"121\"}", "{\"conta\":\"122\"}", "activa");
        percorrer("fornecedor", "/fornecedores", com(pessoa(), "codigo", "F" + unico()), "email", "a@b.co.mz", "{\"email\":null}", "{\"email\":\"a@b.co.mz\"}", "activo");
        percorrer("produto", "/produtos", produto(), "precoVenda", "500.5", "{\"preco_venda\":\"450.00\"}", "{\"preco_venda\":\"500.50\"}", "activo");
        percorrer("produto", "/produtos", produto(), "categoriaIva", "REDUZIDA", "{\"categoria_iva\":\"NORMAL\"}", "{\"categoria_iva\":\"REDUZIDA\"}", "activo");
        percorrer("categoria_produto", "/categorias", Map.of("nome", "Bebidas " + unico()), "descricao", "Frias", "{\"descricao\":null}", "{\"descricao\":\"Frias\"}", "activa");
    }

    @Test
    void mudarAContaDeVendasDeUmaCategoriaTambemSeRegista() {
        var id = criar("/categorias", Map.of("nome", "Serviços " + unico()));
        fazer("PUT", "/categorias/" + id + "/conta-vendas", Map.of("conta", "712"), 200);
        assertThat(factos("categoria_produto", id).getFirst().get("depois")).isEqualTo(json("{\"conta_vendas\":\"712\"}"));
    }

    @Test
    void oRegistoDesfazSeComAMudanca() {
        var primeiro = pessoa();
        criar("/clientes", primeiro);
        var id = criar("/clientes", pessoa());
        var antes = bd.fetchValue("SELECT count(*) FROM registo_auditoria");
        assertThat(pedir("PUT", "/clientes/" + id, admin, primeiro).codigo()).isEqualTo(NUIT_EM_USO);
        assertThat(pedir("POST", "/clientes", admin, primeiro).codigo()).isEqualTo(NUIT_EM_USO);
        assertThat(bd.fetchValue("SELECT count(*) FROM registo_auditoria")).isEqualTo(antes);

        new TransactionTemplate(gestor).executeWithoutResult(t -> {
            auditoria.registar("cliente", "x", "CRIAR", Map.of(), Map.of("nome", "Ana"), UUID.randomUUID());
            assertThat(bd.fetchValue("SELECT count(*) FROM registo_auditoria")).isNotEqualTo(antes);
            t.setRollbackOnly();
        });
        assertThat(bd.fetchValue("SELECT count(*) FROM registo_auditoria")).isEqualTo(antes);
        assertThatThrownBy(() -> auditoria.registar("cliente", "x", "CRIAR", Map.of(), Map.of(), UUID.randomUUID())).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void aBaseSoAceitaAcrescentos() {
        criar("/clientes", pessoa());
        for (var sql : List.of("UPDATE registo_auditoria SET operacao = 'x'", "DELETE FROM registo_auditoria", "TRUNCATE registo_auditoria"))
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).rootCause().hasMessageContaining("registo_auditoria");
    }

    @Test
    void nuncaLevaSegredos() {
        entrarComo("GESTOR");
        percorrer("cliente", "/clientes", pessoa(), "telefone", "84", "{\"telefone\":null}", "{\"telefone\":\"84\"}", "activo");
        var licenca = emissor.licenca(instalacao, 2, relogio.agora, relogio.agora.plusSeconds(200 * 86400L), this::alterarLicenca);
        fazer("PUT", "/licenca", Map.of("ficheiro", licenca), 200);
        var campos = bd.fetch("SELECT DISTINCT jsonb_object_keys(coalesce(antes, '{}') || coalesce(depois, '{}')) FROM registo_auditoria").getValues(0, String.class);
        assertThat(campos).isSubsetOf("codigo", "nome", "tipo", "nuit", "email", "telefone", "endereco", "cidade", "dias_pagamento", "limite_credito", "activo", "activa",
            "sku", "unidade_medida", "preco_venda", "categoria_iva", "categoria", "codigo_barras", "stock_minimo", "controla_stock", "descricao", "conta_vendas", "conta",
            // O que dizem os factos sem ficha: estados, razões, quem aprovou e o que se configurou. A base é partilhada.
            "estado", "motivo", "aprovadaPor", "anulada", "anulado", "armazem", "posto", "papeis", "expiraEm", "produto", "contada", "justificacao", "ligado",
            "revisao", "validaAte", "instante", "provincia", "regime_iva", "numero");
        assertThat(bd.fetchValue("SELECT string_agg(r::text, ' ') FROM registo_auditoria r").toString()).doesNotContain(PALAVRA_PASSE, admin, licenca, "argon2");
    }

    @Test
    void cinquentaPorPaginaEComPermissao() {
        var id = criar("/clientes", pessoa());
        for (int i = 0; i < 52; i++) fazer("PUT", "/clientes/" + id, com(pessoa(), "diasPagamento", i), 200);
        var caminho = "/auditoria?entidade=cliente&entidadeId=" + id;
        assertThat(pedir("GET", caminho, admin, null).corpo().get("total").asInt()).isEqualTo(53);
        assertThat(pedir("GET", caminho, admin, null).corpo().get("itens")).hasSize(50);
        assertThat(pedir("GET", caminho + "&pagina=1", admin, null).corpo().get("itens")).hasSize(3);
        assertThat(pedir("GET", "/auditoria?entidade=armario", admin, null).corpo().get("total").asInt()).isZero();
        recusaOCampo("GET", "/auditoria?entidade=" + "x".repeat(51), null, "entidade");
        recusaOCampo("GET", "/auditoria?entidadeId=%00", null, "entidadeId");
        recusaOCampo("GET", "/auditoria?pagina=-1", null, "pagina");
        assertThat(pedir("GET", "/auditoria", entrarComo("OPERADOR"), null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("GET", "/auditoria", entrarComo("LEITURA"), null).estado()).isEqualTo(200);
    }
}
