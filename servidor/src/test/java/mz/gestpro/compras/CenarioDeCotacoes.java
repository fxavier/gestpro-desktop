package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import tools.jackson.databind.JsonNode;

abstract class CenarioDeCotacoes extends CenarioDeCompras {
    static final String HOJE = "2027-01-15";

    String criarFornecedor() {
        return criado("/fornecedores", Map.of("codigo", "F" + unico(), "nome", "Papelaria " + unico(), "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30)).texto("id");
    }

    static Map<String, Object> pedida(Object... mudancas) {
        return com(Map.of("descricao", "Papel A4", "unidadeMedida", "resma", "quantidade", "3"), mudancas);
    }

    static Map<String, Object> cotacao(List<String> fornecedores, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID().toString(), "validaAte", "2027-01-31", "fornecedores", fornecedores, "linhas", List.of(pedida(), pedida("descricao", "Toner", "quantidade", "1"))), mudancas);
    }

    static Map<String, Object> preco(int ordem, String preco, Object... mudancas) {
        return com(Map.of("ordem", ordem, "precoUnitario", preco), mudancas);
    }

    static Map<String, Object> resposta(Object... linhas) {
        return com(Map.of(), "prazoEntregaDias", 7, "linhas", List.of(linhas));
    }

    static String daCotacao(Map<String, Object> cotacao) {
        return "/compras/cotacoes/" + id(cotacao);
    }

    JsonNode cotada(Map<String, Object> cotacao) {
        return feito(200, pedir("GET", daCotacao(cotacao), admin, null)).corpo();
    }

    R enviar(Map<String, Object> cotacao) {
        return pedir("POST", daCotacao(cotacao) + "/envio", admin, null);
    }

    R responder(Map<String, Object> cotacao, String fornecedor, Object resposta) {
        return pedir("PUT", daCotacao(cotacao) + "/respostas/" + fornecedor, admin, resposta);
    }

    R adjudicar(Map<String, Object> cotacao, String fornecedor) {
        return pedir("POST", daCotacao(cotacao) + "/adjudicacao", admin, Map.of("fornecedor", fornecedor));
    }

    R cancelar(Map<String, Object> cotacao) {
        return pedir("POST", daCotacao(cotacao) + "/cancelamento", admin, Map.of("motivo", "Já não é preciso"));
    }

    Map<String, Object> enviada(List<String> fornecedores, Object... mudancas) {
        var c = cotacao(fornecedores, mudancas);
        criado("/compras/cotacoes", c);
        feito(200, enviar(c));
        return c;
    }

    /** A mudança passou, e a resposta é o documento inteiro. */
    JsonNode mudada(Map<String, Object> cotacao, R r) {
        assertThat(feito(200, r).corpo()).isEqualTo(cotada(cotacao));
        return r.corpo();
    }

    void noutroEstado(R r, Map<String, Object> cotacao, String estado) {
        assertThat(r.codigo()).isEqualTo(CodigoErro.DOCUMENTO_NOUTRO_ESTADO);
        var d = r.corpo().get("detalhes");
        assertThat(List.of(d.get("documento").asString(), d.get("numero").asString(), d.get("estado").asString())).containsExactly("COTACAO_RFQ", cotada(cotacao).get("numero").asString(), estado);
    }

    JsonNode cotacoes(String filtros) {
        return feito(200, pedir("GET", "/compras/cotacoes" + filtros, admin, null)).corpo();
    }

    static JsonNode convidado(JsonNode cotacao, String fornecedor) {
        return cotacao.get("convidados").valueStream().filter(c -> c.get("fornecedor").asString().equals(fornecedor)).findFirst().orElseThrow();
    }

    /** O que uma recusa tem de deixar igual. {@code numeros}: quantos já deu a série RFQ de 2027. */
    record CotacoesGravadas(int cotacoes, int linhas, int convites, int respondidas, int precos, int numeros) {}

    CotacoesGravadas cotacoesGravadas() {
        return new CotacoesGravadas(contar("SELECT count(*) FROM cotacao_compra"), contar("SELECT count(*) FROM cotacao_compra_linha"), contar("SELECT count(*) FROM cotacao_compra_fornecedor"),
            contar("SELECT count(respondida_em) FROM cotacao_compra_fornecedor"), contar("SELECT count(*) FROM cotacao_compra_resposta"),
            contar("SELECT coalesce(max(proximo_numero) - 1, 0) FROM serie_documento WHERE tipo = 'COTACAO_RFQ' AND ano = 2027"));
    }
}
