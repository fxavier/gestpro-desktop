package mz.gestpro.caixa;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.Gaveta;
import mz.gestpro.nucleo.Maputo;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Repete pela API os passos de caixa do cenário corrido no gespro e compara caixas e movimentos, valor a valor. As vendas e
 * anulações são do POS: aqui entram pela Gaveta, com o dinheiro que a referência diz que mexeram.
 */
@TestPropertySource(properties = {"teste.contexto=caixa-paridade", "teste.inicio=2026-04-01T06:00:00Z"})
class CaixaParidadeTest extends CenarioDeCaixa {
    /** O mesmo motivo de recusa, com o nome que tem aqui. */
    private static final Map<String, CodigoErro> CODIGOS = Map.ofEntries(
        entry("NAO_ENCONTRADO", CodigoErro.NAO_ENCONTRADO), entry("VALIDACAO", CodigoErro.PEDIDO_INVALIDO),
        entry("TERMINAL_INATIVO", CodigoErro.TERMINAL_INACTIVO), entry("TERMINAL_COM_SESSAO_ABERTA", CodigoErro.TERMINAL_COM_CAIXA_ABERTO),
        entry("CAIXA_COM_PENDENCIAS", CodigoErro.CAIXA_COM_MOVIMENTOS), entry("SESSAO_CAIXA_DE_OUTRO_UTILIZADOR", CodigoErro.SESSAO_CAIXA_DE_OUTRO),
        entry("TRANSICAO_INVALIDA", CodigoErro.SESSAO_CAIXA_FECHADA), entry("SESSAO_CAIXA_FECHADA", CodigoErro.SESSAO_CAIXA_FECHADA));
    private static final List<String> PESSOAS = List.of("Operador", "Outro");

    private final Map<String, String> terminais = new LinkedHashMap<>(), ids = new LinkedHashMap<>(), testemunhos = new LinkedHashMap<>();
    /** Por número de caixa. A referência só diz o que mudou em cada passo: aqui junta-se. */
    private final Map<String, Map<String, String>> caixasEsperados = new LinkedHashMap<>();
    private final Map<String, List<String>> movimentosEsperados = new LinkedHashMap<>();
    private final Map<String, String> porNumero = new LinkedHashMap<>();

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("validaAte", "2027-12-31T21:59:59Z"); // o cenário vai de Abril ao fim do ano
    }

    @Test
    void osPassosDeCaixaDaoOMesmoQueNoGespro() {
        var cenario = recurso("pos-cenario.json");
        var referencia = recurso("pos-4362766.json");
        cenario.get("terminais").propertyStream().forEach(t -> {
            var id = feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", t.getKey(), "nome", t.getValue().get("nome").asString()))).texto("id");
            terminais.put(t.getKey(), id);
            if (t.getValue().has("ativo")) feito(204, pedir("DELETE", "/terminais-pos/" + id + "/activacao", admin, null));
        });
        // Abre, fecha e cancela, mas só o que é seu: como toda a gente no gespro.
        for (var p : PESSOAS)
            ids.put(p, feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", p.toLowerCase(), "nome", p, "palavraPasse", PALAVRA_PASSE,
                "papeis", List.of("FINANCEIRO")))).texto("id"));

        int corridos = 0;
        for (int i = 0; i < cenario.get("passos").size(); i++) {
            var passo = cenario.get("passos").get(i);
            var esperado = referencia.get("passos").get(i);
            assertThat(esperado.get("nome")).isEqualTo(passo.get("nome"));
            var deCaixa = List.of("abrirCaixa", "fecharCaixa", "cancelarCaixa", "sangria", "reforco").contains(passo.get("op").asString());
            if (!deCaixa && !esperado.has("movimentosCaixa")) continue;
            irPara(Instant.parse(passo.get("hora").asString()));
            if (deCaixa) pedir(passo, esperado);
            else esperado.get("movimentosCaixa").forEach(this::doPos);
            conferir(passo.get("nome").asString(), esperado);
            corridos++;
        }
        assertThat(corridos).isEqualTo(37);
        assertThat(porNumero.values().stream().map(this::noFim).toList()).isEqualTo(referencia.get("fim").get("caixas").valueStream().map(CaixaParidadeTest::campos).toList());
    }

    private void irPara(Instant hora) {
        var outroDia = testemunhos.isEmpty() || !Maputo.dia(hora).equals(Maputo.dia(relogio.agora));
        relogio.agora = hora;
        if (!outroDia) return;
        admin = entrar("admin");
        for (var p : PESSOAS) testemunhos.put(p, entrar(p.toLowerCase()));
    }

    private void pedir(JsonNode passo, JsonNode esperado) {
        var quem = testemunhos.get(passo.has("utilizador") ? passo.get("utilizador").asString() : "Operador");
        var caixa = passo.has("caixa") ? "/caixa/sessoes/" + ids.get(passo.get("caixa").asString()) : null;
        var op = passo.get("op").asString();
        // O gespro não sabe em que computador está o terminal: aqui é sempre no de quem pede.
        var terminal = op.equals("abrirCaixa") ? terminais.getOrDefault(passo.get("terminal").asString(), UUID.randomUUID().toString()) : null;
        if (terminal != null) ligar(quem, terminal);
        else if (passo.has("caixa")) ligarAoCaixa(quem, ids.get(passo.get("caixa").asString()));
        var r = switch (op) {
            case "abrirCaixa" -> pedir("POST", "/caixa/sessoes", quem, abertura(terminal, numero(passo, "fundo")));
            case "fecharCaixa" -> pedir("POST", caixa + "/fecho", quem, Map.of("contado", numero(passo, "contado")));
            case "cancelarCaixa" -> pedir("POST", caixa + "/cancelamento", quem, Map.of("motivo", passo.get("motivo").asString()));
            case "sangria" -> pedir("POST", caixa + "/sangrias", quem, com(movimento(numero(passo, "valor")), "motivo", passo.get("motivo").asString()));
            default -> pedir("POST", caixa + "/reforcos", quem, com(movimento(numero(passo, "valor")), "motivo", passo.get("motivo").asString()));
        };
        var nome = passo.get("nome").asString();
        if (esperado.has("recusa")) {
            var codigo = CODIGOS.get(esperado.get("recusa").asString());
            // Aqui há quem o possa aprovar.
            if (codigo == CodigoErro.SESSAO_CAIXA_DE_OUTRO && List.of("fecharCaixa", "cancelarCaixa").contains(op)) codigo = CodigoErro.APROVACAO_NECESSARIA;
            assertThat(r.codigo()).as(nome).isEqualTo(codigo);
            if (esperado.has("campos")) assertThat(r.corpo().get("campos").propertyNames()).as(nome).containsExactlyElementsOf(esperado.get("campos").valueStream().map(JsonNode::asString).toList());
            return;
        }
        assertThat(r.codigo()).as(nome).isNull();
        if (terminal != null) {
            aberta(r.texto("id"), terminal);
            ids.put(passo.get("id").asString(), r.texto("id"));
            porNumero.put(r.texto("numero"), r.texto("id"));
        }
    }

    private void doPos(JsonNode m) {
        var sessao = UUID.fromString(porNumero.get(m.get("caixa").asString()));
        var tipo = Gaveta.Movimento.valueOf(m.get("tipo").asString());
        var valor = m.get("valor").asString();
        emTransaccao(() -> {
            if (tipo == Gaveta.Movimento.DEVOLUCAO) caixas.exigirAbertaComSaldo(sessao, postoDoCaixa(sessao), new BigDecimal(valor));
            else caixas.exigirAberta(sessao, postoDoCaixa(sessao));
            caixas.registar(sessao, tipo, new BigDecimal(valor), m.get("descricao").asString(), "Documento", documento(m.get("documento").asString()),
                UUID.fromString(ids.get(m.get("autor").asString())));
        });
    }

    /** Todos os caixas e todos os movimentos, e não só os do passo: uma recusa também não muda nada. */
    private void conferir(String nome, JsonNode esperado) {
        if (esperado.has("caixas")) for (var c : esperado.get("caixas")) caixasEsperados.computeIfAbsent(c.get("numero").asString(), n -> new LinkedHashMap<>()).putAll(campos(c));
        if (esperado.has("movimentosCaixa")) for (var m : esperado.get("movimentosCaixa"))
            movimentosEsperados.computeIfAbsent(m.get("caixa").asString(), n -> new ArrayList<>()).add(String.join("|", m.get("tipo").asString(), m.get("valor").asString(),
                m.get("descricao").asString(), m.get("documento").isNull() ? "" : documento(m.get("documento").asString()).toString(), ids.get(m.get("autor").asString()),
                Instant.parse(m.get("data").asString()).toString()));
        assertThat(porNumero.keySet()).as(nome).containsExactlyElementsOf(caixasEsperados.keySet());
        porNumero.forEach((numero, id) -> {
            assertThat(movimentosDe(id)).as("%s: %s", nome, numero).isEqualTo(movimentosEsperados.get(numero));
            // Enquanto está aberto, o gespro só grava os totais no fecho: aqui já vêm somados.
            var visto = caixa(consultar(id));
            var devido = new LinkedHashMap<>(caixasEsperados.get(numero));
            if (devido.get("estado").equals("ABERTA")) List.of("totalEntradas", "totalSaidas").forEach(t -> { visto.remove(t); devido.remove(t); });
            assertThat(visto).as("%s: %s", nome, numero).isEqualTo(devido);
        });
    }

    private Map<String, String> caixa(R r) {
        var m = new LinkedHashMap<String, String>();
        for (var campo : List.of("numero", "estado", "fundoInicial", "contado", "totalEntradas", "totalSaidas", "diferenca")) m.put(campo, r.texto(campo));
        m.put("terminal", terminais.entrySet().stream().filter(t -> t.getValue().equals(r.texto("terminal"))).findFirst().orElseThrow().getKey());
        m.put("responsavel", PESSOAS.stream().filter(p -> ids.get(p).equals(r.texto("responsavel"))).findFirst().orElseThrow());
        m.put("abertaEm", r.texto("abertaEm"));
        m.put("fechadaEm", r.texto("terminadaEm"));
        // O gespro põe o motivo do cancelamento por cima das observações; aqui tem campo próprio.
        m.put("observacoes", r.texto("estado").equals("CANCELADA") ? r.texto("motivoCancelamento") : r.texto("observacoes"));
        return m;
    }

    private Map<String, String> noFim(String id) {
        var r = consultar(id);
        var m = new LinkedHashMap<String, String>();
        for (var campo : List.of("numero", "estado", "fundoInicial", "totalEntradas", "totalSaidas", "contado", "diferenca")) m.put(campo, r.texto(campo));
        m.put("saldoEsperado", r.texto("esperado"));
        return m;
    }

    private List<String> movimentosDe(String id) {
        return feito(200, pedir("GET", "/caixa/sessoes/" + id + "/movimentos", admin, null)).corpo().get("itens").valueStream().map(m -> String.join("|", m.get("tipo").asString(),
            m.get("valor").asString(), m.get("descricao").asString(), m.has("documento") ? m.get("documento").asString() : "", m.get("criadoPor").asString(), m.get("criadoEm").asString())).toList();
    }

    /** Os instantes escrevem-se como a API os escreve. */
    private static Map<String, String> campos(JsonNode no) {
        var m = new LinkedHashMap<String, String>();
        no.propertyStream().forEach(p -> m.put(p.getKey(), p.getValue().isNull() ? null : p.getKey().endsWith("Em") ? Instant.parse(p.getValue().asString()).toString() : p.getValue().asString()));
        return m;
    }

    private static String numero(JsonNode passo, String campo) {
        return passo.get(campo).decimalValue().toPlainString();
    }

    private static UUID documento(String numero) {
        return UUID.nameUUIDFromBytes(numero.getBytes(StandardCharsets.UTF_8));
    }

    private static JsonNode recurso(String nome) {
        return JsonMapper.shared().readTree(CaixaParidadeTest.class.getResourceAsStream("/paridade/" + nome));
    }
}
