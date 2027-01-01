package mz.gestpro.vendaspos;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Vendas;
import mz.gestpro.nucleo.Maputo;
import org.jooq.Record;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corre o cenário do POS do gespro (pos-cenario.json), do primeiro ao último passo, e compara com o que ele deu
 * (pos-4362766.json): vendas, documentos e os seus hashes, lançamentos, stock, caixa, séries e balancetes. Depois de cada passo
 * lê-se tudo o que apareceu na base, e não só o que se esperava. Cada diferença aceite passa por {@link #aceite}.
 */
@TestPropertySource(properties = {"teste.contexto=pos-paridade", "teste.inicio=2026-04-01T06:00:00Z"})
class PosParidadeTest extends CenarioDoPos {
    private static final String OUTRO_VENDE = "Vender no caixa de outra pessoa", VALIDACAO = "Campos das recusas `VALIDACAO`", DE_OUTRO = "Fechar ou cancelar o caixa de outra pessoa",
        TAXA = "Taxa reduzida de 5%", DESCONTO = "Preço, taxa e desconto no POS", DE_QUE_CAIXA = "Quem anula ou devolve com vários caixas abertos";
    private static final String REABRIR = "Abrir outra vez a sessão POS", HISTORICO = "Histórico das partidas ao devolver o dinheiro",
        AVISO = "Aviso de limite de crédito ao vender";

    /** O mesmo motivo de recusa, com o nome que tem aqui. */
    private static final Map<String, String> CODIGOS = Map.ofEntries(entry("TERMINAL_INATIVO", "TERMINAL_INACTIVO"), entry("TERMINAL_COM_SESSAO_ABERTA", "TERMINAL_COM_CAIXA_ABERTO"),
        entry("CAIXA_COM_PENDENCIAS", "CAIXA_COM_MOVIMENTOS"), entry("TRANSICAO_INVALIDA", "SESSAO_CAIXA_FECHADA"), entry("CHAVE_IDEMPOTENCIA_REUTILIZADA", "OPERACAO_JA_REGISTADA"),
        entry("CLIENTE_OBRIGATORIO_CREDITO", "CLIENTE_OBRIGATORIO"), entry("SESSAO_CAIXA_NECESSARIA", "SESSAO_POS_FECHADA"),
        entry("TERMINAL", "PAGAMENTOS_NAO_BATEM_TOTAL")); // no gespro recusa-o o ecrã, antes de pedir
    private static final Map<String, String> CAMPOS = Map.of("itens", "linhas", "itens.0.quantidade", "linhas[0].quantidade", "itens.0.desconto", "linhas[0].descontoPercentagem");
    private static final Set<String> CONHECIDOS = Set.of("nome", "op", "hora", "recusa", "campos", "diferenca", "detalhes", "avisos", "venda", "series", "saldos", "caixas", "sessoesPos", "vendas",
        "documentos", "notasCredito", "lancamentos", "movimentosCaixa", "movimentosStock");

    @Autowired VendasDoPos servico;
    @Autowired TransactionTemplate transaccao;

    private final JsonNode cenario = ler("pos-cenario"), referencia = ler("pos-4362766");
    private final Map<String, String> ids = new HashMap<>(), nomes = new HashMap<>(), testemunhos = new HashMap<>();
    private final Map<String, JsonNode> pagamentosDe = new HashMap<>();
    private final Set<String> vistos = new HashSet<>(), aceites = new HashSet<>();
    private final Map<String, Integer> series = new TreeMap<>();
    private final Map<String, String> saldos = new TreeMap<>();
    private String documentadas, gestor;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("validaAte", "2027-12-31T21:59:59Z"); // o cenário vai de Abril ao fim do ano
        licenca.put("cliente", Map.of("nome", texto(cenario.get("empresa"), "nome"), "nuit", texto(cenario.get("empresa"), "nuit")));
    }

    /** A do cenário. */
    @Override
    void loja() {
        feito(200, pedir("PUT", "/empresa", admin, dados(cenario.get("empresa"), "endereco", "cidade", "provincia", "telefone", "email", "regimeIva")));
    }

    @Test
    void oMesmoDiaDeLojaDaOMesmoQueNoGespro() throws Exception {
        documentadas = Files.readString(Path.of("../docs/contratos/paridade.md"));
        preparar();

        int vendas = 0, anulacoes = 0, recusas = 0;
        for (int i = 0; i < cenario.get("passos").size(); i++) {
            var passo = cenario.get("passos").get(i);
            var gespro = referencia.get("passos").get(i);
            var nome = texto(passo, "nome");
            assertThat(texto(gespro, "nome")).isEqualTo(nome);
            assertThat(CONHECIDOS).as(nome).containsAll(gespro.propertyNames());
            if (nome.equals("taxa reduzida de 5%")) {
                aceite(TAXA); // aqui vendia-se, e mudava os números e hashes seguintes
                continue;
            }
            irPara(Instant.parse(texto(passo, "hora")));
            var codigo = fazer(passo, gespro);
            assertThat(codigo).as(nome).isEqualTo(esperado(passo, gespro));
            if (codigo != null) recusas++;
            else if (texto(passo, "op").equals("vender")) vendas++;
            else if (texto(passo, "op").equals("anular")) anulacoes++;
            comparar(nome, gespro);
        }
        assertThat(List.of(vendas, anulacoes, recusas, referencia.get("passos").size())).containsExactly(14, 6, 27, 72);
        noFim();
        assertThat(aceites).as("o que se aceita e já não acontece é de tirar").containsExactlyInAnyOrder(OUTRO_VENDE, VALIDACAO, DE_OUTRO, TAXA, DESCONTO, DE_QUE_CAIXA, REABRIR, HISTORICO, AVISO);
    }

    private void preparar() {
        cenario.get("produtos").properties().forEach(p -> registar(p.getKey(), pedir("POST", "/produtos", admin, com(dados(p.getValue(), "nome", "precoVenda"), "categoriaIva", categoriaIva(texto(p.getValue(), "taxaIva")), "sku", p.getKey(), "unidadeMedida", "UN"))));
        registar("L1", pedir("POST", "/armazens", admin, Map.of("codigo", "L1", "nome", "Loja")));
        cenario.get("clientes").properties().forEach(c -> {
            var dados = dados(c.getValue(), "nome", "tipo", "nuit", "email", "telefone");
            dados.put("diasPagamento", c.getValue().path("diasPagamento").asInt(30));
            if (c.getValue().has("limiteCreditoMT")) dados.put("limiteCredito", texto(c.getValue(), "limiteCreditoMT"));
            registar(c.getKey(), pedir("POST", "/clientes", admin, dados));
            if (c.getValue().has("inactivo")) feito(204, pedir("DELETE", "/clientes/" + ids.get(c.getKey()) + "/activacao", admin, null));
        });
        cenario.get("terminais").properties().forEach(t -> {
            registar(t.getKey(), pedir("POST", "/terminais-pos", admin, Map.of("codigo", t.getKey(), "nome", texto(t.getValue(), "nome"))));
            feito(204, definirArmazem(ids.get(t.getKey()), ids.get("L1")));
            if (t.getValue().has("ativo")) feito(204, pedir("DELETE", "/terminais-pos/" + ids.get(t.getKey()) + "/activacao", admin, null));
        });
        // Vende, e cancela só o caixa que é seu: como toda a gente no gespro.
        for (var p : List.of("Operador", "Outro")) registar(p, pedir("POST", "/utilizadores", admin,
            Map.of("nomeUtilizador", p.toLowerCase(), "nome", p, "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR", "FINANCEIRO"))));
        gestor = idDe(comPin("GESTOR"));
    }

    private void irPara(Instant hora) {
        var outroDia = testemunhos.isEmpty() || !Maputo.dia(hora).equals(Maputo.dia(relogio.agora));
        relogio.agora = hora;
        if (!outroDia) return;
        admin = entrar("admin");
        for (var p : List.of("Operador", "Outro")) testemunhos.put(p, entrar(p.toLowerCase()));
    }

    /** O código da recusa, ou {@code null}. */
    private String fazer(JsonNode p, JsonNode gespro) {
        var quem = testemunhos.get(p.has("utilizador") ? texto(p, "utilizador") : "Operador");
        var caixa = p.has("caixa") ? "/caixa/sessoes/" + ids.get(texto(p, "caixa")) : null;
        // O gespro não sabe em que computador está o terminal: aqui é sempre no de quem pede.
        var terminal = p.has("terminal") ? ids.getOrDefault(texto(p, "terminal"), UUID.randomUUID().toString()) : terminalDe(p.has("caixa") ? texto(p, "caixa") : p.has("pos") ? "de " + texto(p, "pos") : null);
        if (terminal != null && nomes.containsKey(terminal)) ligar(quem, terminal);
        var r = switch (texto(p, "op")) {
            case "entrada" -> pedir("POST", "/stock/entradas", quem, Map.of("id", UUID.randomUUID(), "produto", ids.get(texto(p, "produto")), "armazem", ids.get(texto(p, "armazem")),
                "quantidade", numero(p, "quantidade"), "razao", "Manual", "motivo", texto(p, "motivo")));
            case "abrirCaixa" -> {
                var c = pedir("POST", "/caixa/sessoes", quem, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", numero(p, "fundo")));
                if (c.estado() == 201) {
                    registar(texto(p, "id"), c);
                    ids.put("terminal " + texto(p, "id"), terminal);
                }
                yield c;
            }
            case "abrirPos" -> {
                var s = abrirSessao(quem, terminal);
                if (s.estado() == 201 && !texto(p, "id").equals("NADA")) {
                    registar(texto(p, "id"), s);
                    ids.put("terminal de " + texto(p, "id"), terminal);
                }
                yield s;
            }
            case "vender" -> vender(quem, p, gespro);
            case "anular" -> anular(quem, p, gespro);
            case "fecharCaixa" -> pedir("POST", caixa + "/fecho", quem, Map.of("contado", numero(p, "contado")));
            case "cancelarCaixa" -> pedir("POST", caixa + "/cancelamento", quem, Map.of("motivo", texto(p, "motivo")));
            case "sangria", "reforco" -> pedir("POST", caixa + (texto(p, "op").equals("sangria") ? "/sangrias" : "/reforcos"), quem,
                Map.of("id", UUID.randomUUID(), "valor", numero(p, "valor"), "motivo", texto(p, "motivo")));
            default -> throw new AssertionError("Operação desconhecida: " + p);
        };
        if (gespro.has("campos")) {
            aceite(VALIDACAO);
            assertThat(r.corpo().get("campos").propertyNames()).as(texto(p, "nome")).containsExactlyElementsOf(gespro.get("campos").valueStream().map(c -> CAMPOS.getOrDefault(c.asString(), c.asString())).toList());
        }
        return r.codigo() == null ? null : r.codigo().name();
    }

    private String terminalDe(String caixa) {
        return caixa == null ? null : ids.get("terminal " + caixa);
    }

    /** O que o ecrã do gespro manda: o recebido dividido em valor e troco, como ficou gravado na venda dele. */
    private R vender(String quem, JsonNode p, JsonNode gespro) {
        var chave = p.has("chave") ? texto(p, "chave") : texto(p, p.has("id") ? "id" : "nome");
        var id = UUID.nameUUIDFromBytes(chave.getBytes(StandardCharsets.UTF_8));
        if (gespro.has("vendas")) pagamentosDe.put(chave, gespro.get("vendas").get(0).get("pagamentos"));
        var pagamentos = new ArrayList<Map<String, Object>>();
        if (gespro.has("venda")) {
            for (var x : pagamentosDe.get(chave)) {
                var dinheiro = texto(x, "tipo").equals("DINHEIRO");
                var recebido = new BigDecimal(texto(x, "valor")).add(x.get("troco").isNull() ? BigDecimal.ZERO : new BigDecimal(texto(x, "troco")));
                // O segundo pedido da chave repetida traz outro dinheiro na mão.
                if (dinheiro && p.get("recebido").size() == 1) recebido = p.get("recebido").get(0).get("valor").decimalValue();
                pagamentos.add(dinheiro ? com(por("DINHEIRO", texto(x, "valor")), "recebido", recebido.toPlainString()) : por(texto(x, "tipo"), texto(x, "valor")));
            }
        } else for (var x : p.has("pagamentos") ? p.get("pagamentos") : p.get("recebido"))
            pagamentos.add(x.has("troco") ? com(por(texto(x, "tipo"), numero(x, "valor")), "recebido", x.get("valor").decimalValue().add(x.get("troco").decimalValue()).toPlainString())
                : por(texto(x, "tipo"), numero(x, "valor")));
        var linhas = p.get("linhas").valueStream().map(l -> com(linha(ids.get(texto(l, "produto")), numero(l, "quantidade")), "descontoPercentagem", l.has("desconto") ? numero(l, "desconto") : null)).toList();
        var pedido = Map.<String, Object>of("id", id, "sessaoPos", ids.get(texto(p, "pos")), "linhas", linhas, "pagamentos", pagamentos);
        if (p.has("cliente")) pedido = com(pedido, "cliente", ids.get(texto(p, "cliente")));
        // A API recusa descontos, mas os números, os hashes e o stock dos passos seguintes contam com estas vendas.
        var descontada = gespro.has("venda") && linhas.stream().anyMatch(l -> l.get("descontoPercentagem") != null);
        if (descontada) {
            aceite(DESCONTO);
            assertThat(pedir("POST", "/pos/vendas", quem, pedido).codigo()).isEqualTo(CodigoErro.PEDIDO_INVALIDO);
            peloServico(quem, pedido, linhas, pagamentos);
        }
        var r = descontada ? pedir("GET", "/pos/vendas/" + id, quem, null) : pedir("POST", "/pos/vendas", quem, pedido);
        if (r.estado() < 300) {
            registar(chave, r);
            if (p.has("id")) ids.put(texto(p, "id"), r.texto("id"));
            avisos(gespro, r);
        }
        return r;
    }

    /** Os mesmos valores, na mesma venda. A frase é do ecrã. */
    private void avisos(JsonNode gespro, R r) {
        assertThat(r.corpo().has("avisoDeCredito")).isEqualTo(gespro.has("avisos"));
        if (!gespro.has("avisos")) return;
        aceite(AVISO);
        var aviso = r.corpo().get("avisoDeCredito");
        assertThat(gespro.get("avisos")).singleElement().satisfies(a -> assertThat(a.asString())
            .endsWith(" passa a ter " + texto(aviso, "utilizado") + " MT de crédito utilizado, acima do limite de crédito de " + texto(aviso, "limite") + " MT."));
    }

    private void peloServico(String quem, Map<String, Object> pedido, List<Map<String, Object>> linhas, List<Map<String, Object>> pagamentos) {
        var autor = new UtilizadorAutenticado(UUID.fromString(idDe(quem)), "operador", "Operador", Set.of(), Set.of(), UUID.fromString(postoDe(quem)), UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
        transaccao.executeWithoutResult(t -> servico.vender(new VendasDoPos.Pedido((UUID) pedido.get("id"), UUID.fromString((String) pedido.get("sessaoPos")),
            pedido.containsKey("cliente") ? UUID.fromString((String) pedido.get("cliente")) : null,
            linhas.stream().map(l -> new Vendas.Linha(UUID.fromString((String) l.get("produto")), new BigDecimal((String) l.get("quantidade")).setScale(4),
                new BigDecimal(l.get("descontoPercentagem") == null ? "0" : (String) l.get("descontoPercentagem")).setScale(2))).toList(),
            pagamentos.stream().map(x -> new VendasDoPos.Pagamento(Vendas.Meio.valueOf((String) x.get("meio")), new BigDecimal((String) x.get("valor")),
                x.containsKey("recebido") ? new BigDecimal((String) x.get("recebido")).subtract(new BigDecimal((String) x.get("valor"))).setScale(2) : new BigDecimal("0.00"), null)).toList()), autor));
    }

    /** No gespro o dinheiro sai pelos meios da venda, sem se dizer. Aqui diz-se, e quem não pode anular pede a um supervisor. */
    private R anular(String quem, JsonNode p, JsonNode gespro) {
        var venda = ids.get(texto(p, "venda"));
        if (texto(p, "nome").equals("anular a venda mista da véspera")) {
            aceite(DE_QUE_CAIXA);
            feito(201, abrirSessao(quem, ids.get("T1")));
        }
        var devolver = pagamentosDe.getOrDefault(texto(p, "venda"), pagamentosDe.get("posto-1-0005")).valueStream().filter(x -> !texto(x, "tipo").equals("CREDITO")).map(x -> por(texto(x, "tipo"), texto(x, "valor"))).toArray();
        var pedido = com(devolucao(devolver), "motivo", texto(p, "motivo"));
        // O valor que o supervisor aprova é o que o servidor diz a quem não pode.
        var total = devolver(quem, venda, pedido).corpo().path("detalhes").path("total").asString(null);
        return devolverComAprovacao(quem, venda, com(pedido, "totalAprovado", total), gestor, PIN);
    }

    @Override
    R devolverComAprovacao(String quem, String venda, Object pedido, String supervisor, String pin) {
        return pedirDe(PostosDeTeste.da(quem, dados), "POST", "/pos/vendas/" + venda + "/devolucoes", quem, pedido, "X-GestPro-Aprovador", supervisor, "X-GestPro-Aprovacao", pin);
    }

    private String esperado(JsonNode passo, JsonNode gespro) {
        if (!gespro.has("recusa")) return null;
        var recusa = texto(gespro, "recusa");
        return switch (recusa) {
            case "VALIDACAO" -> "PEDIDO_INVALIDO";
            case "SESSAO_JA_ABERTA" -> {
                aceite(REABRIR);
                yield null;
            }
            case "SESSAO_CAIXA_DE_OUTRO_UTILIZADOR" -> {
                var abrir = texto(passo, "op").equals("abrirPos");
                aceite(abrir ? OUTRO_VENDE : DE_OUTRO);
                yield abrir ? null : "APROVACAO_NECESSARIA";
            }
            default -> CODIGOS.getOrDefault(recusa, recusa);
        };
    }

    /** Uma diferença só passa com a sua linha em paridade.md, ou nas propostas. */
    private void aceite(String linha) {
        assertThat(documentadas).contains("\n| " + linha + " |");
        aceites.add(linha);
    }

    /** Tudo o que o passo gravou, e só isso. */
    private void comparar(String nome, JsonNode gespro) {
        assertThat(novos("""
            SELECT v.id::text, concat_ws('|', v.numero, f.numero, c.numero, u.nome, coalesce(k.nome, '-')), v.vendida_em, concat_ws('|', f.subtotal, f.iva_total, v.total,
                (SELECT string_agg(concat_ws(' ', p.sku, trim_scale(l.quantidade), fl.preco_unitario, trim_scale(l.desconto_percentagem), trim_scale(fl.taxa_iva), fl.subtotal, fl.iva, fl.total), ';' ORDER BY p.sku, l.quantidade)
                    FROM venda_linha l JOIN produto p ON p.id = l.produto JOIN fatura_linha fl ON fl.fatura = v.fatura AND fl.ordem = l.ordem WHERE l.venda = v.id),
                (SELECT string_agg(concat_ws(' ', meio, valor, troco), ';' ORDER BY ordem) FROM venda_pagamento WHERE venda = v.id))
            FROM venda v JOIN fatura f ON f.id = v.fatura JOIN sessao_pos s ON s.id = v.sessao_pos JOIN sessao_caixa c ON c.id = s.sessao_caixa JOIN utilizador u ON u.id = s.operador LEFT JOIN cliente k ON k.id = v.cliente"""))
            .as("%s: vendas", nome).isEqualTo(lista(gespro, "vendas").stream().filter(v -> v.has("linhas")).map(v -> juntar(textos(v, "numero", "documento", "caixa", "operador"),
                v.get("cliente").isNull() ? "-" : nomeDoCliente(texto(v, "cliente")), instante(v, "data"), textos(v, "subtotal", "ivaTotal", "total"),
                v.get("linhas").valueStream().map(l -> String.join(" ", texto(l, "produto"), curto(l, "quantidade"), texto(l, "precoUnitario"), curto(l, "descontoPercentagem"), curto(l, "taxaIva"),
                    texto(l, "subtotal"), texto(l, "ivaItem"), texto(l, "total"))).collect(Collectors.joining(";")),
                v.get("pagamentos").valueStream().map(x -> String.join(" ", texto(x, "tipo"), texto(x, "valor"), x.get("troco").isNull() ? "0.00" : texto(x, "troco"))).collect(Collectors.joining(";")))).toList());
        for (var v : lista(gespro, "vendas")) if (texto(v, "estado").equals("CANCELADA")) assertThat(bd.fetch("SELECT 1 FROM venda v JOIN venda_devolucao d ON d.venda = v.id AND d.anulacao WHERE v.numero = '" + texto(v, "numero") + "'")).as(nome).hasSize(1);

        var linhasDaFatura = "(SELECT string_agg(concat_ws(' ', l.ordem, p.sku, l.descricao, trim_scale(l.quantidade), l.preco_unitario, l.desconto, trim_scale(l.taxa_iva), l.subtotal, l.iva, l.total, coalesce(l.motivo_isencao, '-'), l.conta_vendas), ';' ORDER BY l.ordem) FROM %s l JOIN produto p ON p.id = l.produto WHERE l.%s = d.id)";
        assertThat(novos("SELECT d.id::text, concat_ws('|', d.numero, d.tipo, d.emitente_nuit, d.cliente_nuit), d.data_emissao, d.data_vencimento, concat_ws('|', d.subtotal, d.iva_total, d.total, d.hash, concat_ws(' ', a.diario, a.periodo, lpad(a.numero::text, 6, '0')), "
            + linhasDaFatura.formatted("fatura_linha", "fatura") + ") FROM fatura d JOIN lancamento a ON a.id = d.lancamento")).as("%s: documentos", nome)
            .isEqualTo(lista(gespro, "documentos").stream().filter(d -> d.has("hash")).map(d -> juntar(textos(d, "numero", "tipo", "nuitEmitente", "nuitCliente"), instante(d, "dataEmissao"), instante(d, "dataVencimento"),
                textos(d, "subtotal", "ivaTotal", "total", "hash", "lancamento"), linhas(d, true))).toList());
        // O estado e o total pago: aqui contam-se pelo que está em aberto.
        for (var d : lista(gespro, "documentos")) {
            var id = valor(String.class, "SELECT id::text FROM fatura WHERE numero = '" + texto(d, "numero") + "'");
            var f = feito(200, pedir("GET", "/faturas/" + id, admin, null));
            assertThat(new BigDecimal(f.texto("total")).subtract(new BigDecimal(f.texto("emAberto")))).as("%s: pago de %s", nome, texto(d, "numero")).isEqualByComparingTo(texto(d, "totalPago"));
            assertThat(f.texto("emAberto").equals("0.00")).as("%s: estado de %s", nome, texto(d, "numero")).isEqualTo(texto(d, "estado").equals("PAGA"));
        }
        assertThat(novos("SELECT d.id::text, concat_ws('|', d.numero, d.fatura_numero, d.motivo, d.emitente_nuit), d.data_emissao, concat_ws('|', d.subtotal, d.iva_total, d.total, d.hash, concat_ws(' ', a.diario, a.periodo, lpad(a.numero::text, 6, '0')), "
            + "(SELECT DISTINCT concat_ws(' ', x.diario, x.periodo, lpad(x.numero::text, 6, '0')) FROM nota_credito_liquidacao q JOIN lancamento x ON x.id = q.lancamento WHERE q.nota = d.id), "
            + linhasDaFatura.formatted("nota_credito_linha", "nota") + ") FROM nota_credito d JOIN lancamento a ON a.id = d.lancamento")).as("%s: notas de crédito", nome)
            .isEqualTo(lista(gespro, "notasCredito").stream().map(d -> {
                assertThat(texto(d, "estado")).isEqualTo("LIQUIDADA");
                return juntar(textos(d, "numero", "documento", "motivo", "nuitEmitente"), instante(d, "dataEmissao"), textos(d, "subtotal", "ivaTotal", "total", "hash", "lancamento"),
                    d.get("lancamentoLiquidacao").isNull() ? null : texto(d, "lancamentoLiquidacao"), linhas(d, false));
            }).toList());

        assertThat(novos("""
            SELECT l.id::text, concat_ws('|', l.diario, l.periodo, lpad(l.numero::text, 6, '0')), l.data, concat_ws('|', l.origem, coalesce(f.numero, n.numero), l.historico, l.valor_total,
                (SELECT string_agg(concat_ws(' ', conta, lado, valor, CASE WHEN l.origem = 'PAGAMENTO' AND historico = l.historico THEN '-' ELSE historico END), ';'
                    ORDER BY concat_ws(' ', conta, lado, valor, historico) COLLATE "C") FROM partida WHERE lancamento = l.id))
            FROM lancamento l LEFT JOIN fatura f ON f.id = l.documento_id LEFT JOIN nota_credito n ON n.id = l.documento_id""")).as("%s: lançamentos", nome)
            .isEqualTo(lista(gespro, "lancamentos").stream().map(l -> juntar(textos(l, "diario", "periodo", "numero"), instante(l, "data"), textos(l, "origem", "documento", "historico", "valorTotal"),
                l.get("partidas").valueStream().map(x -> {
                    if (x.get("historico").isNull()) aceite(HISTORICO);
                    return String.join(" ", texto(x, "conta"), texto(x, "tipo"), texto(x, "valor"), x.get("historico").isNull() ? "-" : texto(x, "historico"));
                }).sorted().collect(Collectors.joining(";")))).toList());

        assertThat(novos("""
            SELECT m.id::text, concat_ws('|', c.numero, m.tipo, m.valor, m.descricao, coalesce(v.numero, n.numero, '-'), u.nome), m.criado_em
            FROM movimento_caixa m JOIN sessao_caixa c ON c.id = m.sessao JOIN utilizador u ON u.id = m.criado_por LEFT JOIN venda v ON v.id = m.documento_id LEFT JOIN nota_credito n ON n.id = m.documento_id""")).as("%s: caixa", nome)
            .isEqualTo(lista(gespro, "movimentosCaixa").stream().map(m -> juntar(textos(m, "caixa", "tipo", "valor", "descricao"), m.get("documento").isNull() ? "-" : texto(m, "documento"), texto(m, "autor"), instante(m, "data"))).sorted().toList());
        assertThat(novos("""
            SELECT m.id::text, concat_ws('|', m.tipo, p.sku, trim_scale(m.quantidade), a.codigo, m.documento_tipo, coalesce(v.numero, '-'), coalesce(m.motivo, '-'), u.nome), m.criado_em
            FROM movimento_stock m JOIN produto p ON p.id = m.produto JOIN armazem a ON a.id = m.armazem JOIN utilizador u ON u.id = m.criado_por LEFT JOIN venda v ON v.id = m.documento_id""")).as("%s: stock", nome)
            .isEqualTo(lista(gespro, "movimentosStock").stream().map(m -> juntar(textos(m, "tipo", "produto"), curto(m, "quantidade"), m.get("de").isNull() ? texto(m, "para") : texto(m, "de"), texto(m, "documentoTipo"),
                m.get("documento").isNull() ? "-" : texto(m, "documento"), m.get("motivo").isNull() ? "-" : texto(m, "motivo"), texto(m, "autor"), instante(m, "data"))).sorted().toList());

        if (gespro.has("saldos")) gespro.get("saldos").properties().forEach(s -> saldos.put(s.getKey(), new BigDecimal(s.getValue().asString()).stripTrailingZeros().toPlainString()));
        assertThat(saldosDaqui()).as("%s: saldos", nome).isEqualTo(saldos);
        if (gespro.has("series")) gespro.get("series").properties().forEach(s -> series.put(s.getKey(), s.getValue().asInt()));
        assertThat(seriesDaqui()).as("%s: séries", nome).isEqualTo(series);
        for (var c : lista(gespro, "caixas")) if (c.has("estado")) assertThat(valor(String.class, "SELECT estado FROM sessao_caixa WHERE numero = '" + texto(c, "numero") + "'")).as("%s: estado do caixa", nome).isEqualTo(texto(c, "estado"));
        for (var s : lista(gespro, "sessoesPos")) {
            var aqui = bd.fetchSingle("SELECT aberta_em, fechada_em FROM sessao_pos WHERE id = '" + ids.get(texto(s, "sessao")) + "'");
            if (s.has("abertaEm")) assertThat(aqui.get(0, Instant.class)).as(nome).isEqualTo(texto(s, "abertaEm"));
            assertThat(aqui.get(1, Instant.class)).as("%s: fecho da sessão POS", nome).isEqualTo(s.get("fechadaEm").isNull() ? null : Instant.parse(texto(s, "fechadaEm")));
        }
    }

    private void noFim() {
        var fim = referencia.get("fim");
        assertThat(bd.fetch("SELECT * FROM sessao_caixa ORDER BY numero").map(c -> {
            var s = feito(200, pedir("GET", "/caixa/sessoes/" + c.get("id"), admin, null));
            return campos(s.corpo(), "numero", "estado", "fundoInicial", "totalEntradas", "totalSaidas", "esperado", "contado", "diferenca");
        })).isEqualTo(fim.get("caixas").valueStream().map(c -> Arrays.asList("numero", "estado", "fundoInicial", "totalEntradas", "totalSaidas", "saldoEsperado", "contado", "diferenca").stream()
            .map(k -> c.get(k).isNull() ? null : texto(c, k)).toList()).toList());
        var integridade = feito(200, pedir("GET", "/faturas/integridade", admin, null)).corpo();
        assertThat(integridade.get("verificadas").asInt()).isEqualTo(fim.get("integridade").get("documentosVerificados").asInt());
        assertThat(integridade.get("falhas")).isEmpty();
        assertThat(fim.get("balancetes")).hasSize(2);
        for (var esperado : fim.get("balancetes")) {
            var obtido = feito(200, pedir("GET", "/contabilidade/balancete?de=" + texto(esperado, "dataInicio") + "&ate=" + texto(esperado, "dataFim"), admin, null)).corpo();
            assertThat(contas(obtido, "saldoActual")).isEqualTo(contas(esperado, "saldoAtual"));
            assertThat(textos(obtido, "totalDebitos", "totalCreditos")).isEqualTo(textos(esperado, "totalDebitos", "totalCreditos"));
        }
    }

    private static List<String> contas(JsonNode balancete, String saldo) {
        return balancete.get("contas").valueStream().map(c -> textos(c, "codigo", "nome", "saldoAnterior", "debitos", "creditos", saldo)).toList();
    }

    /** As linhas que ainda não se tinham visto. A primeira coluna é o id, que a venda partilha com a fatura; os instantes escrevem-se como na referência. */
    private List<String> novos(String sql) {
        return bd.fetch(sql).stream().filter(r -> vistos.add(sql.hashCode() + r.get(0, String.class))).map(PosParidadeTest::linha).sorted().toList();
    }

    private static String linha(Record r) {
        var partes = new ArrayList<String>();
        for (int i = 1; i < r.size(); i++) partes.add(r.field(i).getType() == String.class ? r.get(i, String.class) : r.get(i, Instant.class).toString());
        return String.join("|", partes);
    }

    private Map<String, String> saldosDaqui() {
        return new TreeMap<>(bd.fetch("SELECT p.sku || ' em ' || a.codigo, trim_scale(s.saldo)::text FROM saldo_stock s JOIN produto p ON p.id = s.produto JOIN armazem a ON a.id = s.armazem")
            .intoMap(r -> r.get(0, String.class), r -> r.get(1, String.class)));
    }

    /** Uma série por estrear é o mesmo que nenhuma: o gespro só as cria quando as usa. */
    private Map<String, Integer> seriesDaqui() {
        return new TreeMap<>(bd.fetch("SELECT prefixo || '/' || ano, proximo_numero FROM serie_documento WHERE proximo_numero > 1").intoMap(r -> r.get(0, String.class), r -> r.get(1, Integer.class)));
    }

    private String nomeDoCliente(String quem) {
        return cenario.get("clientes").has(quem) ? texto(cenario.get("clientes").get(quem), "nome") : quem;
    }

    private static String linhas(JsonNode d, boolean comConta) {
        return d.get("linhas").valueStream().map(l -> String.join(" ", texto(l, "ordem"), texto(l, "produto"), texto(l, "descricao"), curto(l, "quantidade"), texto(l, "precoUnitario"), texto(l, "desconto"), curto(l, "taxaIva"),
            texto(l, "subtotal"), texto(l, "ivaItem"), texto(l, "total"), l.get("motivoIsencao").isNull() ? "-" : texto(l, "motivoIsencao"), comConta ? texto(l, "contaVendas") : "711")).collect(Collectors.joining(";"));
    }

    private void registar(String nome, R criado) {
        assertThat(criado.estado()).as("%s: %s", nome, criado.corpo()).isBetween(200, 299);
        ids.put(nome, criado.texto("id"));
        nomes.put(criado.texto("id"), nome);
    }

    private static List<JsonNode> lista(JsonNode n, String campo) {
        return n.has(campo) ? n.get(campo).valueStream().toList() : List.of();
    }

    private static String juntar(String... partes) {
        return Arrays.stream(partes).filter(p -> p != null).collect(Collectors.joining("|"));
    }

    private static Map<String, Object> dados(JsonNode n, String... campos) {
        var dados = new HashMap<String, Object>();
        for (var campo : campos) if (n.hasNonNull(campo)) dados.put(campo, texto(n, campo));
        return dados;
    }

    private static String textos(JsonNode n, String... campos) {
        return Arrays.stream(campos).map(c -> texto(n, c)).collect(Collectors.joining("|"));
    }

    private static String instante(JsonNode n, String campo) {
        return Instant.parse(texto(n, campo)).toString();
    }

    private static String curto(JsonNode n, String campo) {
        return new BigDecimal(texto(n, campo)).stripTrailingZeros().toPlainString();
    }

    private static String numero(JsonNode p, String campo) {
        return p.get(campo).decimalValue().toPlainString();
    }

    private static String texto(JsonNode n, String campo) {
        return n.get(campo).asString();
    }

    private static JsonNode ler(String nome) {
        try {
            return JsonMapper.shared().readTree(new ClassPathResource("paridade/" + nome + ".json").getContentAsString(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
