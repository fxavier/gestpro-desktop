package mz.gestpro.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import mz.gestpro.contratos.Recusa;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corre o cenário de stock do gespro (stock-cenario.json) e compara, passo a passo, recusas, saldos, movimentos e contagens
 * com o que ele deu (stock-4362766.json). As vendas entram por {@link Stock}, porque ainda não há POS: o que é de caixa,
 * documentos e lançamentos fica de fora. Cada diferença aceite passa por {@link #aceite}, que exige a sua linha em paridade.md.
 */
@TestPropertySource(properties = {"teste.contexto=stock-paridade", "teste.inicio=2026-03-02T06:00:00Z"})
class StockParidadeTest extends CenarioDeInventario {
    /** A primeira coluna de paridade.md. */
    private static final String FORA_DA_CONTAGEM = "Produto que nunca teve stock no armazém";
    private static final String VALIDACAO = "Campos das recusas `VALIDACAO`";
    private static final String JA_FECHADA = "Contar ou reconciliar uma contagem já fechada";
    private static final String QUATRO_CASAS = "Quantidades de stock";
    private static final String TRANSFERENCIA = "Transferência";
    private static final String MOTIVO_DA_SAIDA = "Saída manual de stock";
    private static final String MOTIVO_DO_CANCELAMENTO = "Motivo de cancelar uma contagem";
    private static final String CEGA = "Contagem cega";
    private static final String QUEM_RECONCILIOU = "Quem reconciliou";

    /** Aqui o produto acrescenta-se à contagem: mudava os passos seguintes. Prova-o ContagensTest. */
    private static final String SALTADO = "contar um produto fora da contagem";
    private static final Set<String> DE_OUTRO_MODULO = Set.of("abrirCaixa", "abrirPos", "fecharCaixa");
    /** O gespro arredonda o stock a 2 casas; aqui valem os números do pedido. */
    private static final Map<String, String> COM_QUATRO_CASAS = Map.of("venda com três casas", "0.335", "venda com quatro casas", "1.2345", "anular a venda com três casas", "0.335");

    private final Map<String, String> ids = new HashMap<>();
    private final Map<String, String> nomes = new HashMap<>();
    private final Map<String, JsonNode> vendas = new HashMap<>();
    private final Map<String, String> testemunhos = new HashMap<>();
    private final Map<String, String> pessoas = new HashMap<>();
    private final Set<String> vistos = new HashSet<>();
    private final Set<String> aceites = new HashSet<>();
    private String documentadas;

    @Test
    void osMesmosPassosDaoOsMesmosSaldosMovimentosEContagens() throws Exception {
        var cenario = ler("stock-cenario.json");
        var esperado = ler("stock-4362766.json");
        documentadas = Files.readString(Path.of("../docs/contratos/paridade.md"));
        cenario.get("categorias").properties().forEach(c -> {
            registar(c.getKey(), criado("/categorias", Map.of("nome", c.getKey())));
            if (!c.getValue().isNull()) assertThat(definirConta(c.getKey(), c.getValue().asString()).estado()).isEqualTo(200);
        });
        cenario.get("produtos").properties().forEach(p -> registar(p.getKey(), criado("/produtos", Map.of("sku", p.getKey(), "nome", texto(p.getValue(), "nome"), "unidadeMedida", "un",
            "precoVenda", texto(p.getValue(), "precoVenda"), "categoriaIva", categoriaIva(texto(p.getValue(), "taxaIva")), "categoria", ids.get(texto(p.getValue(), "categoria"))))));
        cenario.get("armazens").properties().forEach(a -> registar(a.getKey(), criado("/armazens", Map.of("codigo", a.getKey(), "nome", texto(a.getValue(), "nome")))));
        for (var p : Map.of("Operador", "OPERADOR", "Supervisor", "GESTOR").entrySet()) {
            testemunhos.put(p.getKey(), entrarComo(p.getValue()));
            pessoas.put(pedir("GET", "/sessao", testemunhos.get(p.getKey()), null).texto("id"), p.getKey());
        }

        var saldos = new TreeMap<String, BigDecimal>();
        int comparados = 0;
        for (int i = 0; i < cenario.get("passos").size(); i++) {
            var passo = cenario.get("passos").get(i);
            var gespro = esperado.get("passos").get(i);
            var nome = texto(passo, "nome");
            assertThat(texto(gespro, "nome")).isEqualTo(nome);
            if (DE_OUTRO_MODULO.contains(texto(passo, "op"))) continue;
            if (nome.equals(SALTADO)) {
                aceite(FORA_DA_CONTAGEM);
                continue;
            }
            relogio.agora = Instant.parse(texto(passo, "hora"));
            var recusa = fazer(passo);
            comparados++;

            assertThat(recusa).as(nome).isEqualTo(codigoEsperado(gespro));
            var ajuste = COM_QUATRO_CASAS.get(nome);
            assertThat(ajuste != null).as("%s: o cenário assinala a diferença", nome).isEqualTo(passo.has("diferenca"));
            if (ajuste != null) aceite(QUATRO_CASAS);
            var movimentos = new ArrayList<String>();
            for (var m : lista(gespro, "movimentosStock")) movimentos.add(String.join(" ", texto(m, "tipo"), texto(m, "produto"), casas(ajuste != null ? ajuste : texto(m, "quantidade")),
                m.get("de").isNull() ? texto(m, "para") : texto(m, "de"), documentoTipo(m), motivo(passo, m), texto(m, "autor"), Instant.parse(texto(m, "data")).toString()));
            var novos = movimentosNovos();
            assertThat(novos).as(nome).containsExactlyInAnyOrderElementsOf(movimentos);
            if (gespro.has("saldos")) gespro.get("saldos").properties().forEach(s -> saldos.put(s.getKey(), ajuste == null ? new BigDecimal(s.getValue().asString()).setScale(4)
                : saldos.get(s.getKey()).add(new BigDecimal(ajuste).multiply(BigDecimal.valueOf(nome.startsWith("anular") ? 1 : -1)))));
            assertThat(saldosActuais()).as(nome).isEqualTo(saldos);
            for (var c : lista(gespro, "contagens")) comparar(nome, passo, c);
            if (gespro.has("ajustesGerados")) {
                assertThat(novos).as(nome).hasSize(gespro.get("ajustesGerados").asInt());
                assertThat(somar(novos, "ENTRADA")).as("%s: entradas", nome).isEqualByComparingTo(texto(gespro, "totalEntradas"));
                assertThat(somar(novos, "SAIDA")).as("%s: saídas", nome).isEqualByComparingTo(texto(gespro, "totalSaidas"));
            }
        }
        assertThat(comparados).as("todos menos os 3 de caixa e o saltado").isEqualTo(68);
        // No gespro, com 3 e 4 casas, o saldo de G (8,78) já não é a soma dos movimentos (8,77).
        assertThat(saldosActuais()).containsEntry("G em L1", new BigDecimal("8.7655"));
        assertThat(aceites).as("o que se aceita e já não acontece é de tirar").containsExactlyInAnyOrder(FORA_DA_CONTAGEM, VALIDACAO, JA_FECHADA, QUATRO_CASAS, TRANSFERENCIA,
            MOTIVO_DA_SAIDA, MOTIVO_DO_CANCELAMENTO, CEGA, QUEM_RECONCILIOU);
    }

    /** Uma diferença só passa com a sua linha em paridade.md. */
    private void aceite(String linha) {
        assertThat(documentadas).contains("\n| " + linha + " |");
        aceites.add(linha);
    }

    private String codigoEsperado(JsonNode gespro) {
        if (!gespro.has("recusa")) return null;
        var recusa = texto(gespro, "recusa");
        return switch (recusa) {
            case "VALIDACAO" -> {
                aceite(VALIDACAO);
                yield "PEDIDO_INVALIDO";
            }
            case "TRANSICAO_INVALIDA" -> {
                aceite(JA_FECHADA);
                yield "CONTAGEM_NAO_ABERTA";
            }
            default -> recusa;
        };
    }

    private String documentoTipo(JsonNode m) {
        if (!m.get("documentoTipo").isNull()) return texto(m, "documentoTipo");
        assertThat(texto(m, "tipo")).startsWith("TRANSFERENCIA");
        aceite(TRANSFERENCIA);
        return "Manual";
    }

    private static BigDecimal somar(List<String> movimentos, String tipo) {
        return movimentos.stream().map(m -> m.split(" ")).filter(m -> m[0].equals(tipo)).map(m -> new BigDecimal(m[2])).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** O código da recusa, ou {@code null}. */
    private String fazer(JsonNode p) {
        var r = switch (texto(p, "op")) {
            case "entrada" -> pedir("POST", "/stock/entradas", quem(p), com(movimento(p), "razao", "Manual"));
            case "baixa" -> pedir("POST", "/stock/saidas", quem(p), com(movimento(p), "razao", p.has("documento") ? texto(p, "documento") : "Manual", "motivo", motivoDaSaida(p)));
            case "transferencia" -> pedir("POST", "/stock/transferencias", quem(p), Map.of("id", UUID.randomUUID(), "produto", id(p, "produto"), "origem", id(p, "de"),
                "destino", id(p, "para"), "quantidade", numero(p, "quantidade"), "motivo", texto(p, "motivo")));
            case "abrirContagem" -> {
                var c = pedir("POST", "/contagens", quem(p), p.has("categoria") ? com(contagem(p), "categoria", ids.get(texto(p, "categoria"))) : contagem(p));
                if (c.estado() == 201) ids.put(texto(p, "id"), c.texto("id"));
                yield c;
            }
            case "contar" -> pedir("PUT", daContagem(p) + "/itens/" + id(p, "produto"), quem(p), Map.of("id", UUID.randomUUID(), "quantidade", texto(p, "quantidade")));
            case "justificar" -> pedir("PUT", daContagem(p) + "/itens/" + id(p, "produto") + "/justificacao", quem(p), Map.of("justificacao", texto(p, "texto")));
            case "reconciliar" -> pedir("POST", daContagem(p) + "/reconciliacao", testemunhos.get(p.get("aprovar").asBoolean() ? "Supervisor" : "Operador"), null);
            case "concluirContagem" -> pedir("POST", daContagem(p) + "/conclusao", quem(p), null);
            case "cancelarContagem" -> pedir("POST", daContagem(p) + "/cancelamento", quem(p), Map.of("motivo", texto(p, "motivo")));
            case "definirContaVendas" -> definirConta(texto(p, "categoria"), p.get("conta").isNull() ? null : texto(p, "conta"));
            case "vender", "anular" -> null;
            default -> throw new AssertionError("Operação desconhecida: " + p);
        };
        if (r != null) return r.codigo() == null ? null : r.codigo().name();
        try {
            emTransaccao(() -> {
                if (texto(p, "op").equals("vender")) {
                    var id = UUID.randomUUID();
                    if (p.has("id")) {
                        ids.put(texto(p, "id"), id.toString());
                        vendas.put(texto(p, "id"), p);
                    }
                    stock.baixarDaVenda(id, id(ids.get(p.has("armazem") ? texto(p, "armazem") : "L1")), linhasDe(p), quemE(p));
                } else stock.reporDaVenda(id(id(p, "venda")), UUID.randomUUID(), linhasDe(vendas.get(texto(p, "venda"))), "Anulação", quemE(p));
            });
            return null;
        } catch (Recusa e) {
            return e.codigo().name();
        }
    }

    private void comparar(String nome, JsonNode passo, JsonNode gespro) {
        var id = ids.get(texto(passo, passo.has("contagem") ? "contagem" : "id"));
        var aqui = pedir("GET", "/contagens/" + id, admin, null).corpo();
        assertThat(texto(aqui, "numero")).as(nome).isEqualTo(texto(gespro, "numero"));
        for (var campo : List.of("estado", "cega", "abertaEm")) if (gespro.has(campo)) assertThat(texto(aqui, campo)).as("%s: %s", nome, campo).isEqualTo(instante(campo, texto(gespro, campo)));
        if (gespro.has("armazem")) assertThat(nomes.get(texto(aqui, "armazem"))).as(nome).isEqualTo(texto(gespro, "armazem"));
        if (gespro.has("concluidaEm") && !gespro.get("concluidaEm").isNull()) assertThat(Instant.parse(texto(aqui, "terminadaEm"))).as(nome).isEqualTo(texto(gespro, "concluidaEm"));
        if (gespro.has("categoria")) assertThat(aqui.has("categoria") ? nomes.get(texto(aqui, "categoria")) : null).as(nome)
            .isEqualTo(gespro.get("categoria").isNull() ? null : texto(gespro, "categoria"));
        if (gespro.has("responsavel")) assertThat(pessoas.get(texto(aqui, "abertaPor"))).as(nome).isEqualTo(texto(gespro, "responsavel"));
        if (gespro.has("aprovadaPor") && !gespro.get("aprovadaPor").isNull()) assertThat(pessoas.get(texto(aqui, "reconciliadaPor"))).as("%s: quem aprovou", nome).isEqualTo(texto(gespro, "aprovadaPor"));
        else if (texto(passo, "op").equals("reconciliar")) {
            // O gespro só o guarda se houve o que aprovar.
            aceite(QUEM_RECONCILIOU);
            assertThat(pessoas.get(texto(aqui, "reconciliadaPor"))).as("%s: quem reconciliou", nome).isEqualTo("Operador");
        }
        if (gespro.has("observacoes") && !gespro.get("observacoes").isNull()) {
            aceite(MOTIVO_DO_CANCELAMENTO);
            assertThat(texto(aqui, "motivoCancelamento")).as(nome).isEqualTo(texto(gespro, "observacoes"));
        }
        if (!gespro.has("itens")) return;
        var escondido = aqui.get("cega").asBoolean() && texto(aqui, "estado").equals("EM_CONTAGEM");
        if (escondido) aceite(CEGA);
        assertThat(aqui.get("itens").valueStream().map(i -> item(i, nomes.get(texto(i, "produto")), escondido)).toList()).as(nome)
            .containsExactlyInAnyOrderElementsOf(gespro.get("itens").valueStream().map(i -> item(i, texto(i, "produto"), escondido)).toList());
    }

    private static String item(JsonNode i, String produto, boolean escondido) {
        var s = new StringBuilder(produto).append(' ').append(texto(i, "estado"));
        for (var campo : List.of("saldoSistema", "contada", "diferenca")) {
            if (escondido && !campo.equals("contada")) assertThat(i.has("sku") && i.has(campo)).isFalse();
            else s.append(' ').append(!i.has(campo) || i.get(campo).isNull() ? "-" : casas(texto(i, campo)));
        }
        return s.append(' ').append(!i.has("justificacao") || i.get("justificacao").isNull() ? "-" : texto(i, "justificacao")).toString();
    }

    private List<String> movimentosNovos() {
        var novos = new ArrayList<String>();
        for (var m : pedir("GET", "/stock/movimentos", admin, null).corpo().get("itens"))
            if (vistos.add(texto(m, "id"))) novos.add(String.join(" ", texto(m, "tipo"), texto(m, "sku"), texto(m, "quantidade"), nomes.get(texto(m, "armazem")), texto(m, "documentoTipo"),
                doPos(texto(m, "documentoTipo")) || !m.has("motivo") ? "-" : texto(m, "motivo"), pessoas.get(texto(m, "criadoPor")), Instant.parse(texto(m, "criadoEm")).toString()));
        return novos;
    }

    /** O motivo de uma venda e de uma anulação é do POS que o escreve. */
    private static boolean doPos(String documentoTipo) {
        return documentoTipo.equals("Venda") || documentoTipo.equals("DevolucaoVenda");
    }

    private String motivo(JsonNode passo, JsonNode m) {
        if (!m.get("documentoTipo").isNull() && doPos(texto(m, "documentoTipo"))) return "-";
        return texto(passo, "op").equals("baixa") ? motivoDaSaida(passo) : m.get("motivo").isNull() ? "-" : texto(m, "motivo");
    }

    private String motivoDaSaida(JsonNode p) {
        if (p.has("motivo")) return texto(p, "motivo");
        aceite(MOTIVO_DA_SAIDA);
        return "Sem motivo no gespro";
    }

    private UUID quemE(JsonNode p) {
        return pessoas.entrySet().stream().filter(x -> x.getValue().equals(p.has("utilizador") ? texto(p, "utilizador") : "Operador")).map(x -> id(x.getKey())).findFirst().orElseThrow();
    }

    private Map<String, BigDecimal> saldosActuais() {
        var r = new TreeMap<String, BigDecimal>();
        pedir("GET", "/stock/saldos", admin, null).corpo().get("itens").forEach(s -> r.put(texto(s, "sku") + " em " + nomes.get(texto(s, "armazem")), new BigDecimal(texto(s, "saldo"))));
        return r;
    }

    private Map<String, Object> movimento(JsonNode p) {
        return com(Map.of("id", UUID.randomUUID(), "produto", id(p, "produto"), "armazem", id(p, "armazem"), "quantidade", numero(p, "quantidade")),
            "motivo", p.has("motivo") ? texto(p, "motivo") : null);
    }

    private Map<String, Object> contagem(JsonNode p) {
        return Map.of("armazem", id(p, "armazem"), "cega", p.get("cega").asBoolean());
    }

    private String daContagem(JsonNode p) {
        return "/contagens/" + id(p, "contagem");
    }

    private R definirConta(String categoria, String conta) {
        return pedir("PUT", "/categorias/" + ids.get(categoria) + "/conta-vendas", admin, com(Map.of(), "conta", conta));
    }

    private List<Stock.Linha> linhasDe(JsonNode venda) {
        return venda.get("linhas").valueStream().map(l -> new Stock.Linha(id(id(l, "produto")), l.get("quantidade").decimalValue())).toList();
    }

    private String quem(JsonNode p) {
        return testemunhos.get(p.has("utilizador") ? texto(p, "utilizador") : "Operador");
    }

    /** O que o cenário refere e não existe tem um id que ninguém usa. */
    private String id(JsonNode p, String campo) {
        return ids.getOrDefault(texto(p, campo), "00000000-0000-4000-8000-000000000000");
    }

    private void registar(String nome, R criado) {
        ids.put(nome, criado.texto("id"));
        nomes.put(criado.texto("id"), nome);
    }

    private static List<JsonNode> lista(JsonNode n, String campo) {
        return n.has(campo) ? n.get(campo).valueStream().toList() : List.of();
    }

    private static String instante(String campo, String valor) {
        return campo.endsWith("Em") ? Instant.parse(valor).toString() : valor;
    }

    private static String numero(JsonNode p, String campo) {
        return p.get(campo).decimalValue().toPlainString();
    }

    private static String casas(String quantidade) {
        return new BigDecimal(quantidade).setScale(4).toPlainString();
    }

    private static String texto(JsonNode n, String campo) {
        return n.get(campo).asString();
    }

    private static JsonNode ler(String ficheiro) throws Exception {
        return JsonMapper.shared().readTree(new ClassPathResource("paridade/" + ficheiro).getContentAsString(StandardCharsets.UTF_8));
    }
}
