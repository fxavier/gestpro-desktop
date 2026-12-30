package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O cenário da bancada, emitido pela API, dá o mesmo que o gespro no commit de referência: número, valores, hash,
 * lançamento, balancetes e texto do PDF. O que não for igual tem de estar em docs/contratos/paridade.md.
 */
@TestPropertySource(properties = {"teste.contexto=paridade-fatura", "teste.inicio=2026-06-01T08:00:00Z"})
class FaturaParidadeTest extends CenarioDaApi {
    /** Diferença esperada: a mesma recusa, com outro código. */
    private static final Map<String, String> CODIGOS = Map.of("moeda estrangeira", "PEDIDO_INVALIDO", "desconto maior do que a linha", "DESCONTO_EXCEDE_A_LINHA",
        "taxa que não existe", "TAXA_IVA_SEM_VIGENCIA", "vencimento antes da emissão", "VENCIMENTO_ANTERIOR_A_EMISSAO",
        "ano sem série", "PEDIDO_INVALIDO"); // é uma data futura
    /** Diferença esperada: não há fecho de períodos. Não se emite, porque aqui era aceite. */
    private static final List<String> SALTADOS = List.of("período fechado");
    /** O que a referência traz. Um campo novo tem de ser comparado, ou explicado em paridade.md. */
    private static final List<String> CAMPOS = List.of("nome", "recusa", "campos", "numero", "dataEmissao", "status", "nuitEmitente", "nuitCliente", "subtotal", "ivaTotal", "total", "linhas",
        "serializacao", "hash", "lancamento", "documento", "diario", "periodo", "data", "origem", "tipo", "historico", "valorTotal", "partidas");

    @Autowired DSLContext bd;
    @Autowired Series series;

    private final JsonNode cenario = ler("fatura-cenario"), referencia = ler("fatura-4362766");

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        licenca.put("cliente", Map.of("nome", texto(cenario.get("empresa"), "nome"), "nuit", texto(cenario.get("empresa"), "nuit")));
    }

    @Test
    void aFaturaTemParidadeTotalComOGespro() throws Exception {
        assertThat(pedir("PUT", "/empresa", admin, campos(cenario.get("empresa"), "endereco", "cidade", "provincia", "telefone", "email", "regimeIva")).estado()).isEqualTo(200);
        var clientes = new HashMap<String, String>();
        for (var c : cenario.get("clientes").properties()) clientes.put(c.getKey(), cliente(c.getValue()));
        var produtos = new HashMap<String, String>();
        for (var p : cenario.get("produtos").properties()) {
            var dados = campos(p.getValue(), "nome", "precoVenda");
            dados.putAll(Map.of("sku", p.getKey(), "unidadeMedida", "UN", "categoriaIva", categoriaIva(texto(p.getValue(), "taxaIva"))));
            produtos.put(p.getKey(), criado("/produtos", dados));
        }

        var pedidos = new HashMap<String, JsonNode>();
        for (var p : cenario.get("passos")) if (p.has("fatura")) pedidos.put(texto(p, "nome"), p.get("fatura"));
        int emitidas = 0, recusadas = 0;
        for (var esperado : referencia.get("passos")) {
            var nome = texto(esperado, "nome");
            assertThat(CAMPOS).as(nome).containsAll(esperado.propertyNames());
            if (esperado.has("lancamento")) assertThat(CAMPOS).as(nome).containsAll(esperado.get("lancamento").propertyNames());
            if (SALTADOS.contains(nome)) continue;
            // Diferença esperada: o gespro emite com data futura. Aqui espera-se pelo dia.
            var data = Instant.parse(texto(pedidos.get(nome), "dataEmissao"));
            if (esperado.has("numero") && data.isAfter(relogio.agora)) {
                assertThat(pedir("POST", "/faturas", admin, pedido(pedidos.get(nome), clientes, produtos)).codigo()).as(nome).hasToString("PEDIDO_INVALIDO");
                relogio.agora = data;
                admin = entrar("admin");
            }
            var r = pedir("POST", "/faturas", admin, pedido(pedidos.get(nome), clientes, produtos));
            if (esperado.has("recusa")) {
                assertThat(r.codigo()).as(nome).hasToString(CODIGOS.getOrDefault(nome, texto(esperado, "recusa")));
                recusadas++;
            } else {
                assertThat(r.estado()).as("%s: %s", nome, r.corpo()).isEqualTo(201);
                comparar(nome, r.corpo(), esperado);
                emitidas++;
            }
        }
        assertThat(List.of(emitidas, recusadas, referencia.get("passos").size())).containsExactly(13, 10, 24);

        assertThat(series.estados(Series.Tipo.FATURA).stream().map(s -> s.numero(1).substring(0, 3) + " " + s.ano() + " " + (s.ultimo() + 1)).sorted().toList())
            .isEqualTo(referencia.get("series").valueStream().map(s -> texto(s, "prefixo") + " " + s.get("ano").asInt() + " " + s.get("proximoNumero").asInt()).sorted().toList());
        assertThat(referencia.get("balancetes")).hasSize(3);
        for (var esperado : referencia.get("balancetes")) {
            var obtido = pedir("GET", "/contabilidade/balancete?de=" + texto(esperado, "dataInicio") + "&ate=" + texto(esperado, "dataFim"), admin, null).corpo();
            assertThat(contas(obtido, "saldoActual")).isEqualTo(contas(esperado, "saldoAtual"));
            assertThat(textos(obtido, "totalDebitos", "totalCreditos")).isEqualTo(textos(esperado, "totalDebitos", "totalCreditos"));
        }
        var integridade = pedir("GET", "/faturas/integridade", admin, null).corpo();
        assertThat(integridade.get("verificadas").asInt()).isEqualTo(13);
        assertThat(integridade.get("falhas")).isEmpty();
    }

    private void comparar(String nome, JsonNode f, JsonNode esperado) throws Exception {
        assertThat(textos(f, "numero", "subtotal", "ivaTotal", "total", "clienteNuit", "hash")).as(nome).isEqualTo(textos(esperado, "numero", "subtotal", "ivaTotal", "total", "nuitCliente", "hash"));
        assertThat(Instant.parse(texto(f, "dataEmissao"))).as(nome).isEqualTo(texto(esperado, "dataEmissao"));
        assertThat(f.get("linhas").valueStream().map(l -> linha(l, "iva")).toList()).as(nome).isEqualTo(esperado.get("linhas").valueStream().map(l -> linha(l, "ivaItem")).toList());
        assertThat(bd.fetch("SELECT conta_vendas FROM fatura_linha WHERE fatura = '" + texto(f, "id") + "' ORDER BY ordem").getValues(0, String.class)).as(nome)
            .isEqualTo(esperado.get("linhas").valueStream().map(l -> texto(l, "contaVendas")).toList());

        var lancamento = pedir("GET", "/contabilidade/lancamentos/" + texto(f, "lancamento"), admin, null).corpo();
        var l = esperado.get("lancamento");
        assertThat(textos(lancamento, "diario", "numero", "periodo", "historico", "valorTotal")).as(nome).isEqualTo(textos(l, "diario", "numero", "periodo", "historico", "valorTotal"));
        assertThat(bd.fetchSingle("SELECT origem FROM lancamento WHERE id = '" + texto(f, "lancamento") + "'").get(0)).as(nome).isEqualTo(texto(l, "origem"));
        assertThat(Instant.parse(texto(lancamento, "data"))).as(nome).isEqualTo(texto(l, "data"));
        assertThat(lancamento.get("partidas").valueStream().map(p -> textos(p, "conta", "lado", "valor", "historico")).toList()).as(nome)
            .isEqualTo(l.get("partidas").valueStream().map(p -> textos(p, "conta", "tipo", "valor", "historico")).toList());

        // Diferença esperada: só há um valor possível, e por isso não se grava nem se mostra.
        assertThat(List.of(texto(esperado, "status"), texto(l, "tipo"), texto(l, "status"))).as(nome).containsExactly("EMITIDA", "AUTOMATICO", "LANCADO");
        assertThat(f.has("estado") || lancamento.has("estado") || lancamento.has("tipo")).as(nome).isFalse();

        PdfDaFaturaTest.exigirIgualAoDoGespro(pedirBytes("/faturas/" + texto(f, "id") + "/pdf", admin).corpo(), esperado);
    }

    private String cliente(JsonNode c) {
        var dados = campos(c, "nome", "tipo", "nuit", "email", "telefone");
        dados.put("diasPagamento", 30);
        if (c.has("endereco")) {
            dados.put("endereco", texto(c.get("endereco"), "rua") + ", " + texto(c.get("endereco"), "numero"));
            dados.put("cidade", texto(c.get("endereco"), "cidade"));
        }
        var id = criado("/clientes", dados);
        if (c.has("inactivo")) assertThat(pedir("DELETE", "/clientes/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        return id;
    }

    private String criado(String caminho, Map<String, Object> dados) {
        var r = pedir("POST", caminho, admin, dados);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    private static Map<String, Object> pedido(JsonNode f, Map<String, String> clientes, Map<String, String> produtos) {
        var linhas = new ArrayList<Map<String, Object>>();
        for (var l : f.get("linhas")) {
            var linha = campos(l, "descricao", "motivoIsencao");
            for (var campo : List.of("quantidade", "precoUnitario", "desconto", "taxaIva")) linha.put(campo, l.get(campo).decimalValue().stripTrailingZeros().toPlainString());
            if (l.has("produto")) linha.put("produto", produtos.get(texto(l, "produto")));
            linhas.add(linha);
        }
        var pedido = campos(f, "dataEmissao", "dataVencimento", "observacoes", "moeda");
        pedido.putAll(Map.of("id", UUID.randomUUID(), "cliente", clientes.get(texto(f, "cliente")), "linhas", linhas));
        return pedido;
    }

    /** As taxas e quantidades comparam-se pelo valor: as casas decimais mostradas não são as mesmas. */
    private static List<Object> linha(JsonNode l, String iva) {
        var valores = new ArrayList<Object>(textos(l, "descricao", "precoUnitario", "desconto", "subtotal", iva, "total"));
        for (var campo : List.of("quantidade", "taxaIva")) valores.add(new BigDecimal(texto(l, campo)).stripTrailingZeros().toPlainString());
        valores.add(!l.hasNonNull("motivoIsencao") ? "" : texto(l, "motivoIsencao"));
        return valores;
    }

    private static List<List<String>> contas(JsonNode balancete, String saldo) {
        return balancete.get("contas").valueStream().map(c -> textos(c, "codigo", "nome", "saldoAnterior", "debitos", "creditos", saldo)).toList();
    }

    private static Map<String, Object> campos(JsonNode n, String... nomes) {
        var campos = new HashMap<String, Object>();
        for (var nome : nomes) if (n.hasNonNull(nome)) campos.put(nome, texto(n, nome));
        return campos;
    }

    private static List<String> textos(JsonNode n, String... nomes) {
        return List.of(nomes).stream().map(nome -> texto(n, nome)).toList();
    }

    private static String texto(JsonNode n, String campo) {
        return n.get(campo).asString();
    }

    private static JsonNode ler(String nome) {
        return JsonMapper.shared().readTree(FaturaParidadeTest.class.getResourceAsStream("/paridade/" + nome + ".json"));
    }
}
