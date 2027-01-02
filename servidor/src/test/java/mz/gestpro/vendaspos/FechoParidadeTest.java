package mz.gestpro.vendaspos;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.nucleo.Maputo;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corre pela API os dois cenários do fecho do gespro e compara, passo a passo, tudo o que cada um gravou: documentos e hashes, notas,
 * lançamentos, apuramentos, balancetes dos fechos, caixa, stock e séries. Onde aqui é diferente, a razão está em {@link Razao} e o que
 * acontece aqui está escrito em {@link #PROPRIOS_SO_16} e {@link #PROPRIOS_COM_ISENTA}: nenhum passo fica por verificar.
 */
@TestPropertySource(properties = {"teste.contexto=fecho-paridade", "teste.inicio=2026-01-05T06:00:00Z"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class FechoParidadeTest extends CenarioDoPos {
    /** Cada diferença aceite. Uma que se aceite e já não aconteça faz o teste falhar. */
    enum Razao {
        /** O fecho grava {@code sem_custo_das_vendas}: o stock não o impede, e não há acerto a fazer. */
        INVENTARIO,
        /** O gespro recusa um mês com operações isentas. Sem IVA dedutível o pro rata não muda nada. */
        PRO_RATA,
        /** O IVA de um mês só de devoluções perde-se no gespro. Aqui passa a crédito e entra no mês seguinte. */
        CREDITO_DAS_DEVOLUCOES,
        /** O gespro reabre qualquer mês fechado. */
        SO_O_ULTIMO,
        /** O crédito que o cenário usa nasce de um lançamento à mão. Sem ele, os meses seguintes apuram o IVA inteiro. */
        LANCAMENTO_A_MAO,
        /** O gespro não olha para o ano anterior. */
        ANO_ANTERIOR,
        /** O gespro apura e fecha um mês a meio. */
        MES_POR_ACABAR,
        /** Aqui nenhum mês precisa de ser criado. */
        EXERCICIO,
        /** O gespro compara o lançado com base × taxa, e dá por divergência os cêntimos do arredondamento. Aqui compara-se com o IVA dos documentos. */
        DIVERGENCIA,
        /** No gespro pede-se, aprova-se e processa-se, e tem número próprio. */
        DEVOLUCAO_NUM_PASSO,
        /** No gespro as partidas do apuramento, dos recebimentos e das devoluções não têm histórico. */
        HISTORICO_VAZIO,
        /** O documento do lançamento é o recebimento, e não a factura. */
        DOCUMENTO_DO_RECEBIMENTO,
        /** Aqui só se fecha depois de verificar os documentos, com o mês já acabado. */
        INTEGRIDADE_POR_VERIFICAR,
        /** {@code VALIDACAO}, {@code TRANSICAO_INVALIDA} e os impedimentos têm outro nome. */
        CODIGOS
    }

    /** O que um apuramento dá aqui, onde não dá o mesmo que lá. As linhas: conta, taxa, base, imposto. As partidas vêm por ordem. */
    record Proprio(Razao razao, String liquidado, String credito, String saldo, List<String> linhas, List<String> partidas) {}

    private static Proprio semImposto(Razao razao, String... linhas) {
        return new Proprio(razao, "0.00", "0.00", "0.00", List.of(linhas), List.of());
    }

    private static Proprio aPagar(Razao razao, String base, String imposto, String... outrasLinhas) {
        return new Proprio(razao, imposto, "0.00", imposto, Stream.of(Stream.of("44331 0.16 " + base + " " + imposto), Arrays.stream(outrasLinhas), Stream.of("4437 - - " + imposto)).flatMap(s -> s).toList(),
            List.of("44331 DEBITO " + imposto, "4435 CREDITO " + imposto, "4435 DEBITO " + imposto, "4437 CREDITO " + imposto));
    }

    private static final Map<String, Proprio> PROPRIOS_SO_16 = Map.of(
        // Creditaram-se 600,00 e não se vendeu nada.
        "2026-02", new Proprio(Razao.CREDITO_DAS_DEVOLUCOES, "-96.00", "0.00", "-96.00", List.of("44331 0.16 -600.00 -96.00", "4438 - - 96.00"),
            List.of("44331 CREDITO 96.00", "4435 CREDITO 96.00", "4435 DEBITO 96.00", "4438 DEBITO 96.00")),
        // Os 176,00 de Março menos os 96,00 de Fevereiro.
        "2026-03", new Proprio(Razao.CREDITO_DAS_DEVOLUCOES, "176.00", "96.00", "80.00", List.of("44331 0.16 1100.00 176.00", "4437 - - 80.00", "4438 - - 96.00"),
            List.of("44331 DEBITO 176.00", "4435 CREDITO 176.00", "4435 DEBITO 80.00", "4435 DEBITO 96.00", "4437 CREDITO 80.00", "4438 CREDITO 96.00")),
        "2026-04", aPagar(Razao.LANCAMENTO_A_MAO, "100.00", "16.00"), "2026-05", aPagar(Razao.LANCAMENTO_A_MAO, "1000.00", "160.00"), "2026-06", semImposto(Razao.LANCAMENTO_A_MAO),
        "2026-07", aPagar(Razao.LANCAMENTO_A_MAO, "1000.00", "160.00"), "2026-08", semImposto(Razao.LANCAMENTO_A_MAO));

    private static final Map<String, Proprio> PROPRIOS_COM_ISENTA = Map.of("2026-02", aPagar(Razao.PRO_RATA, "1000.00", "160.00", "44331 0 250.00 0.00"), "2026-03", semImposto(Razao.PRO_RATA, "44331 0 20.00 0.00"),
        "2026-04", semImposto(Razao.PRO_RATA, "44331 0 -250.00 0.00"), "2026-05", semImposto(Razao.PRO_RATA, "44331 0 250.00 0.00"));

    /** Passos que aqui não existem: nem se fazem, nem têm com que se comparar. */
    private static final Map<String, Razao> SEM_IGUAL = Map.of("abrirExercicio", Razao.EXERCICIO, "pedirDevolucao", Razao.DEVOLUCAO_NUM_PASSO, "definirInventario", Razao.INVENTARIO,
        "regularizarInventario", Razao.INVENTARIO, "lancarAMao", Razao.LANCAMENTO_A_MAO);
    private static final Map<String, String> IMPEDIMENTOS = Map.of("SESSAO_CAIXA_ABERTA", "CAIXA_ABERTO", "IVA_NAO_APURADO", "IVA_POR_APURAR", "PERIODO_ANTERIOR_ABERTO", "MES_ANTERIOR_ABERTO");
    private static final Set<String> DO_INVENTARIO = Set.of("SISTEMA_INVENTARIO_POR_ESCOLHER", "INVENTARIO_NAO_REGULARIZADO");
    /**
     * O que se compara em cada passo, ou que só o descreve. {@code estadosDosLancamentos} não se compara nos passos com valores próprios
     * ({@link Proprio}) nem nos que aqui dão outra coisa: o lançamento do gespro não é o nosso, que pode ter outro número ou nem existir.
     * O nosso confere-se com as partidas próprias.
     */
    private static final Set<String> COMPARADOS = Set.of("nome", "op", "hora", "diferenca", "recusa", "campos", "impedimentos", "venda", "series", "saldos", "caixas", "sessoesPos", "vendas", "documentos",
        "notasCredito", "notasDebito", "lancamentos", "estadosDosLancamentos", "estornos", "movimentosCaixa", "movimentosStock", "apuramentos", "periodos", "fechos", "reaberturas");
    /** O que aqui não existe, e porquê. */
    private static final Map<String, Razao> SEM_CORRESPONDENCIA = Map.of(
        "periodosCriados", Razao.EXERCICIO, // os meses não se criam
        "devolucoes", Razao.DEVOLUCAO_NUM_PASSO, // o pedido de devolução não se guarda: só a nota e o que ela move
        "configuracao", Razao.INVENTARIO, // o sistema de inventário não se escolhe
        "detalhes", Razao.INVENTARIO, // os produtos sem custo, de uma regularização que não se faz
        "regularizacoesInventario", Razao.INVENTARIO);

    /** O que um passo deu: o código da recusa ou nulo, e os impedimentos se foi por isso. */
    record Resultado(String recusa, List<String> impedimentos) {}

    /** O que é preciso somar a uma conta do gespro para dar a nossa: negativo se só ele lançou. Explica os balancetes que não são iguais. */
    record Acerto(String mes, String conta, BigDecimal debitos, BigDecimal creditos) {}

    record LancamentoDaqui(String cabecalho, String documentoTipo, List<PartidaDaqui> partidas) {}

    record PartidaDaqui(String valores, String historico) {}

    private final Map<String, String> ids = new HashMap<>(), testemunhos = new HashMap<>();
    private final Map<String, JsonNode> facturas = new HashMap<>();
    private final Set<String> vistos = new HashSet<>();
    private final Set<Razao> aceites = new HashSet<>();
    private final Map<String, Integer> series = new TreeMap<>();
    private final Map<String, String> saldos = new TreeMap<>();
    private final Set<String> apurados = new HashSet<>(), fechados = new HashSet<>();
    private final List<Acerto> acertos = new ArrayList<>();
    private JsonNode cenario, referencia;
    private Map<String, Proprio> proprios;
    private String caixaAberto;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        var empresa = ler("fecho-so-16-cenario").get("empresa"); // a mesma nos dois
        licenca.put("validaAte", "2027-12-31T21:59:59Z");
        licenca.put("cliente", Map.of("nome", texto(empresa, "nome"), "nuit", texto(empresa, "nuit")));
    }

    /** A do cenário. */
    @Override
    void loja() {}

    @Test
    void soComVendasA16() {
        correr("fecho-so-16", PROPRIOS_SO_16, Map.of(73, new Resultado("PERIODO_SEGUINTE_FECHADO", List.of()), 74, new Resultado("PERIODO_JA_FECHADO", List.of())), Map.of(73, Razao.SO_O_ULTIMO, 74, Razao.SO_O_ULTIMO));
        assertThat(series).containsEntry("FAT/2026", 8).containsEntry("NC/2026", 5);
        noFim(0, "FECHADO");
        assertThat(aceites).containsExactlyInAnyOrder(Razao.INVENTARIO, Razao.CREDITO_DAS_DEVOLUCOES, Razao.SO_O_ULTIMO, Razao.LANCAMENTO_A_MAO, Razao.DIVERGENCIA, Razao.DEVOLUCAO_NUM_PASSO, Razao.HISTORICO_VAZIO,
            Razao.DOCUMENTO_DO_RECEBIMENTO, Razao.EXERCICIO, Razao.INTEGRIDADE_POR_VERIFICAR, Razao.CODIGOS);
    }

    @Test
    void comVendasIsentas() {
        var feito = new Resultado(null, List.of());
        var porTerminar = new Resultado("PERIODO_POR_TERMINAR", List.of());
        var anterior = new Resultado("PERIODO_COM_IMPEDIMENTOS", List.of("MES_ANTERIOR_ABERTO"));
        correr("fecho-com-isenta", PROPRIOS_COM_ISENTA,
            Map.ofEntries(entry(6, feito), entry(7, feito), entry(9, feito), entry(11, feito), entry(17, feito), entry(18, anterior), entry(24, anterior), entry(26, porTerminar), entry(27, porTerminar), entry(28, feito)),
            Map.ofEntries(entry(6, Razao.PRO_RATA), entry(7, Razao.PRO_RATA), entry(9, Razao.PRO_RATA), entry(11, Razao.PRO_RATA), entry(17, Razao.PRO_RATA), entry(18, Razao.PRO_RATA),
                entry(24, Razao.ANO_ANTERIOR), entry(26, Razao.MES_POR_ACABAR), entry(27, Razao.MES_POR_ACABAR), entry(28, Razao.MES_POR_ACABAR)));
        // Fevereiro fecha aqui, porque se apura. Os outros têm um mês aberto antes, e Fevereiro de 2027 ainda não acabou.
        assertThat(estados()).isEqualTo(Map.of("2026-01", "FECHADO", "2026-02", "FECHADO", "2026-03", "IVA_APURADO", "2026-04", "IVA_APURADO", "2026-05", "IVA_APURADO", "2026-06", "IVA_APURADO",
            "2027-01", "IVA_APURADO", "2027-02", "ABERTO"));
        noFim(1, null);
        assertThat(aceites).containsExactlyInAnyOrder(Razao.EXERCICIO, Razao.PRO_RATA, Razao.ANO_ANTERIOR, Razao.MES_POR_ACABAR, Razao.HISTORICO_VAZIO, Razao.INTEGRIDADE_POR_VERIFICAR, Razao.CODIGOS);
    }

    /** @param aqui o que dá um passo que não dá o mesmo que no gespro, pelo número dele */
    private void correr(String nome, Map<String, Proprio> proprios, Map<Integer, Resultado> aqui, Map<Integer, Razao> porque) {
        cenario = ler(nome + "-cenario");
        referencia = ler(nome + "-4362766");
        this.proprios = proprios;
        preparar();
        assertThat(referencia.get("passos")).hasSameSizeAs(cenario.get("passos"));
        for (int i = 1; i <= cenario.get("passos").size(); i++) {
            var passo = cenario.get("passos").get(i - 1);
            var gespro = referencia.get("passos").get(i - 1);
            var qual = i + ", " + texto(passo, "nome");
            assertThat(texto(gespro, "nome")).isEqualTo(texto(passo, "nome"));
            for (var campo : gespro.propertyNames()) if (!COMPARADOS.contains(campo)) {
                assertThat(SEM_CORRESPONDENCIA).as(qual).containsKey(campo);
                aceites.add(SEM_CORRESPONDENCIA.get(campo));
            }
            irPara(Instant.parse(texto(passo, "hora")));
            var semIgual = SEM_IGUAL.get(texto(passo, "op"));
            if (semIgual != null) {
                aceites.add(semIgual);
                descontar(gespro);
                continue;
            }
            var obtido = fazer(passo);
            if (aqui.containsKey(i)) {
                aceites.add(porque.get(i));
                assertThat(obtido).as(qual).isEqualTo(aqui.get(i));
                comparar(qual, passo, gespro, obtido.recusa() == null, true);
            } else {
                assertThat(obtido).as(qual).isEqualTo(esperado(passo, gespro));
                comparar(qual, passo, gespro, obtido.recusa() == null, false);
            }
        }
    }

    private void preparar() {
        feito(200, pedir("PUT", "/empresa", admin, dados(cenario.get("empresa"), "endereco", "cidade", "provincia", "telefone", "email", "regimeIva")));
        cenario.get("produtos").properties().forEach(p -> registar(p.getKey(), pedir("POST", "/produtos", admin,
            com(dados(p.getValue(), "nome", "precoVenda"), "categoriaIva", categoriaIva(texto(p.getValue(), "taxaIva")), "sku", p.getKey(), "unidadeMedida", "UN"))));
        registar("L1", pedir("POST", "/armazens", admin, Map.of("codigo", "L1", "nome", "Loja")));
        cenario.get("clientes").properties().forEach(c -> registar(c.getKey(), pedir("POST", "/clientes", admin, com(dados(c.getValue(), "nome", "tipo", "nuit", "email", "telefone"), "diasPagamento", 30))));
        registar("T1", pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T1", "nome", "Balcão 1")));
        feito(204, definirArmazem(ids.get("T1"), ids.get("L1")));
        // O Contabilista do cenário também reabre, e aqui só o ADMIN o pode fazer.
        Map.of("Operador", List.of("OPERADOR", "GESTOR", "FINANCEIRO"), "Contabilista", List.of("FINANCEIRO", "ADMIN")).forEach((nome, papeis) ->
            registar(nome, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome.toLowerCase(), "nome", nome, "palavraPasse", PALAVRA_PASSE, "papeis", papeis))));
    }

    private void irPara(Instant hora) {
        var outroDia = testemunhos.isEmpty() || !Maputo.dia(hora).equals(Maputo.dia(relogio.agora));
        relogio.agora = hora;
        if (!outroDia) return;
        admin = entrar("admin");
        for (var p : List.of("Operador", "Contabilista")) testemunhos.put(p, entrar(p.toLowerCase()));
        ligar(testemunhos.get("Operador"), ids.get("T1"));
    }

    private Resultado fazer(JsonNode p) {
        var quem = testemunhos.get(p.has("utilizador") ? texto(p, "utilizador") : "Operador");
        var periodo = p.has("mes") ? "/contabilidade/periodos/" + texto(p, "mes") : null;
        var r = switch (texto(p, "op")) {
            case "entrada" -> pedir("POST", "/stock/entradas", quem, Map.of("id", UUID.randomUUID(), "produto", ids.get(texto(p, "produto")), "armazem", ids.get("L1"), "quantidade", numero(p, "quantidade"),
                "razao", "Manual", "motivo", texto(p, "motivo")));
            case "abrirCaixa" -> pedir("POST", "/caixa/sessoes", quem, Map.of("id", UUID.randomUUID(), "terminal", ids.get("T1"), "fundoInicial", numero(p, "fundo")));
            case "abrirPos" -> abrirSessao(quem, ids.get("T1"));
            case "fecharCaixa" -> pedir("POST", "/caixa/sessoes/" + ids.get(texto(p, "caixa")) + "/fecho", quem, Map.of("contado", numero(p, "contado")));
            case "vender" -> pedir("POST", "/pos/vendas", quem, Map.of("id", UUID.randomUUID(), "sessaoPos", ids.get(texto(p, "pos")), "linhas",
                p.get("linhas").valueStream().map(l -> linha(ids.get(texto(l, "produto")), numero(l, "quantidade"))).toList(),
                "pagamentos", p.get("recebido").valueStream().map(x -> por(texto(x, "tipo"), numero(x, "valor"))).toList()));
            case "fatura" -> pedir("POST", "/faturas", quem, Map.of("id", UUID.randomUUID(), "cliente", ids.get(texto(p, "cliente")), "dataEmissao", texto(p, "data"), "dataVencimento", texto(p, "vencimento"), "linhas", linhas(p)));
            case "notaDebito" -> pedir("POST", "/notas-debito", quem, Map.of("id", UUID.randomUUID(), "cliente", ids.get(texto(p, "cliente")), "fatura", ids.get(texto(p, "fatura")), "natureza", "ACERTO_PRECO",
                "motivo", texto(p, "motivo"), "dataEmissao", texto(p, "data"), "linhas", linhas(p)));
            case "notaCredito" -> pedir("POST", "/notas-credito", quem, Map.of("id", UUID.randomUUID(), "fatura", ids.get(texto(p, "fatura")), "motivo", texto(p, "motivo"), "dataEmissao", texto(p, "data"),
                "linhas", p.get("linhas").valueStream().map(l -> Map.of("ordem", ordem(texto(p, "fatura"), texto(l, "produto")), "quantidade", numero(l, "quantidade"))).toList()));
            case "cancelarNotaCredito", "cancelarNotaDebito" -> pedir("POST", (texto(p, "op").endsWith("Credito") ? "/notas-credito/" : "/notas-debito/") + ids.get(texto(p, "nota")) + "/cancelamento", quem, Map.of("motivo", texto(p, "motivo")));
            case "receber" -> pedir("POST", "/faturas/" + ids.get(texto(p, "fatura")) + "/recebimentos", quem, Map.of("id", UUID.randomUUID(), "valor", numero(p, "valor"), "recebidoEm", texto(p, "data"), "meio", "DINHEIRO",
                "sessaoCaixa", caixaAberto));
            // O número da devolução entra no motivo da nota, e por isso no hash: o nosso pedido leva o texto do gespro.
            case "processarDevolucao" -> devolver(quem, ids.get("V1"), com(parte(0, "1", por("DINHEIRO", "116")), "motivo", "Devolução NDV/2026/00000" + texto(p, "devolucao").substring(1) + ": DEFEITO"));
            case "apurar" -> pedir("POST", periodo + "/iva", quem, null);
            case "estornarApuramento" -> pedir("POST", periodo + "/iva/estorno", quem, Map.of("motivo", texto(p, "motivo")));
            case "declarar" -> pedir("POST", periodo + "/iva/declaracao", quem, Map.of("apuramento", texto(periodo(p).get("apuramento"), "id"), "entregueEm", texto(p, "data").substring(0, 10), "referencia", texto(p, "referencia")));
            case "fechar" -> fechar(quem, periodo);
            case "reabrir" -> pedir("POST", periodo + "/reabertura", quem, Map.of("motivo", texto(p, "motivo")));
            default -> throw new AssertionError("Operação desconhecida: " + p);
        };
        if (r.estado() < 300 && p.has("id")) {
            registar(texto(p, "id"), r);
            facturas.put(texto(p, "id"), p);
            if (texto(p, "op").equals("abrirCaixa")) caixaAberto = r.texto("id");
        }
        if (r.codigo() == null) return new Resultado(null, List.of());
        if (r.corpo().has("campos")) assertThat(r.corpo().get("campos").propertyNames()).as(texto(p, "nome")).containsExactly("motivo");
        return new Resultado(r.codigo().name(), lista(r.corpo(), "impedimentos").stream().map(i -> texto(i, "codigo")).sorted().toList());
    }

    private R fechar(String quem, String periodo) {
        var pedido = Map.of("id", UUID.randomUUID());
        var r = pedir("POST", periodo + "/fecho", quem, pedido);
        if (lista(r.corpo(), "impedimentos").stream().noneMatch(i -> texto(i, "codigo").equals("INTEGRIDADE_POR_VERIFICAR"))) return r;
        aceites.add(Razao.INTEGRIDADE_POR_VERIFICAR);
        assertThat(feito(200, pedir("GET", "/faturas/integridade", admin, null)).corpo().get("falhas")).isEmpty();
        return pedir("POST", periodo + "/fecho", quem, pedido);
    }

    private Resultado esperado(JsonNode passo, JsonNode gespro) {
        if (!gespro.has("recusa")) return new Resultado(null, List.of());
        var recusa = texto(gespro, "recusa");
        if (Set.of("VALIDACAO", "TRANSICAO_INVALIDA", "IMPEDIMENTOS").contains(recusa)) aceites.add(Razao.CODIGOS);
        return switch (recusa) {
            case "VALIDACAO" -> new Resultado("PEDIDO_INVALIDO", List.of());
            case "TRANSICAO_INVALIDA" -> new Resultado(texto(passo, "nome").equals("estornar outra vez") ? "PERIODO_NAO_APURADO" : "IVA_JA_DECLARADO", List.of());
            case "IMPEDIMENTOS" -> {
                var todos = lista(gespro, "impedimentos").stream().map(JsonNode::asString).toList();
                if (todos.stream().anyMatch(DO_INVENTARIO::contains)) aceites.add(Razao.INVENTARIO);
                yield new Resultado("PERIODO_COM_IMPEDIMENTOS", todos.stream().filter(i -> !DO_INVENTARIO.contains(i)).map(IMPEDIMENTOS::get).sorted().toList());
            }
            default -> new Resultado(recusa, List.of());
        };
    }

    /**
     * Tudo o que o passo gravou, e só isso.
     *
     * @param fez     se aqui foi aceite
     * @param diverge se no gespro deu outra coisa: então o que ele gravou não se compara, e entra nos acertos dos balancetes
     */
    private void comparar(String qual, JsonNode passo, JsonNode gespro, boolean fez, boolean diverge) {
        var proprio = fez && texto(passo, "op").equals("apurar") ? proprios.get(texto(passo, "mes")) : null;
        if (diverge || proprio != null) descontar(gespro);

        var documentos = "SELECT d.id::text, concat_ws('|', d.numero, d.emitente_nuit, d.cliente_nuit, d.subtotal, d.iva_total, d.total, d.hash, concat_ws(' ', a.diario, a.periodo, lpad(a.numero::text, 6, '0'))), d.data_emissao FROM %s d JOIN lancamento a ON a.id = d.lancamento";
        var novas = novos(documentos.formatted("fatura"));
        var lancamentos = novosLancamentos();
        if (diverge && passo.has("linhas") && fez) {
            // A factura que no gespro o mês fechado recusou.
            assertThat(novas).as(qual).singleElement().asString().startsWith("FAT/2027/000003|400123456|400000011|100.00|16.00|116.00|");
            assertThat(lancamentos).as(qual).singleElement().satisfies(l -> exigirPartidas(l, List.of("411 DEBITO 116.00", "44331 CREDITO 16.00", "711 CREDITO 100.00"), "2027-02"));
            series.put("FAT/2027", 4);
        } else {
            // O hash leva as linhas todas.
            assertThat(novas).as("%s: documentos", qual).isEqualTo(lista(gespro, "documentos").stream().filter(d -> d.has("hash")).map(d -> documento(d, texto(d, "nuitCliente"))).sorted().toList());
            if (proprio != null) {
                aceites.add(proprio.razao());
                if (proprio.partidas().isEmpty()) assertThat(lancamentos).as(qual).isEmpty();
                else assertThat(lancamentos).as(qual).singleElement().satisfies(l -> {
                    assertThat(l.cabecalho()).isEqualTo("OP|" + texto(passo, "mes") + "|000001|" + fimDoMes(texto(passo, "mes")) + "|AJUSTE|" + texto(passo, "mes") + "|Apuramento IVA " + texto(passo, "mes"));
                    exigirPartidas(l, proprio.partidas(), texto(passo, "mes"));
                });
            } else if (!fez || diverge) assertThat(lancamentos).as(qual).isEmpty();
            else compararLancamentos(qual, gespro, lancamentos);
        }
        assertThat(novos(documentos.formatted("nota_credito").replace("d.cliente_nuit", "d.fatura_numero, d.motivo"))).as("%s: notas de crédito", qual)
            .isEqualTo(lista(gespro, "notasCredito").stream().map(d -> documento(d, texto(d, "documento") + "|" + texto(d, "motivo"))).sorted().toList());
        assertThat(novos(documentos.formatted("nota_debito").replace("d.cliente_nuit", "d.cliente_nuit, d.motivo"))).as("%s: notas de débito", qual)
            .isEqualTo(lista(gespro, "notasDebito").stream().map(d -> documento(d, texto(d, "nuitCliente") + "|" + texto(d, "motivo"))).sorted().toList());

        // A devolução não tem número: a descrição e o motivo são outros.
        var devolucao = texto(passo, "op").equals("processarDevolucao");
        if (devolucao) aceites.add(Razao.DEVOLUCAO_NUM_PASSO);
        assertThat(novos("SELECT m.id::text, concat_ws('|', c.numero, m.tipo, m.valor, CASE WHEN m.tipo <> 'DEVOLUCAO' THEN m.descricao END, u.nome), m.criado_em FROM movimento_caixa m JOIN sessao_caixa c ON c.id = m.sessao JOIN utilizador u ON u.id = m.criado_por"))
            .as("%s: caixa", qual).isEqualTo(lista(gespro, "movimentosCaixa").stream().map(m -> juntar(texto(m, "caixa"), texto(m, "tipo"), texto(m, "valor"), devolucao ? null : texto(m, "descricao"), texto(m, "autor"), instante(m, "data"))).sorted().toList());
        assertThat(novos("SELECT m.id::text, concat_ws('|', m.tipo, p.sku, trim_scale(m.quantidade), CASE WHEN m.documento_tipo = 'Manual' THEN m.motivo END, u.nome), m.criado_em FROM movimento_stock m JOIN produto p ON p.id = m.produto JOIN utilizador u ON u.id = m.criado_por"))
            .as("%s: stock", qual).isEqualTo(lista(gespro, "movimentosStock").stream().map(m -> juntar(texto(m, "tipo"), texto(m, "produto"), curto(m, "quantidade"), m.get("motivo").isNull() ? null : texto(m, "motivo"), texto(m, "autor"), instante(m, "data"))).sorted().toList());
        for (var c : lista(gespro, "caixas")) {
            var aqui = feito(200, pedir("GET", "/caixa/sessoes/" + ids.get(texto(passo, passo.has("caixa") ? "caixa" : "id")), admin, null)).corpo();
            // O gespro só diz o que mudou.
            for (var campo : List.of("numero", "estado", "fundoInicial", "totalEntradas", "totalSaidas", "contado", "diferenca")) if (c.has(campo)) assertThat(campos(aqui, campo)).as("%s: %s do caixa", qual, campo).isEqualTo(nulos(c, campo));
            if (c.has("abertaEm")) assertThat(texto(aqui, "abertaEm")).as(qual).isEqualTo(instante(c, "abertaEm"));
            if (c.has("terminal")) assertThat(List.of(texto(aqui, "terminal"), texto(aqui, "responsavel"))).as(qual).containsExactly(ids.get(texto(c, "terminal")), ids.get(texto(c, "responsavel")));
            assertThat(aqui.has("terminadaEm") ? instante(aqui, "terminadaEm") : null).as(qual).isEqualTo(c.get("fechadaEm").isNull() ? null : instante(c, "fechadaEm"));
        }
        for (var x : lista(gespro, "sessoesPos")) {
            var aqui = bd.fetchSingle("SELECT c.numero, u.nome, p.aberta_em, p.fechada_em FROM sessao_pos p JOIN sessao_caixa c ON c.id = p.sessao_caixa JOIN utilizador u ON u.id = p.operador WHERE p.id = ?::uuid", ids.get(texto(x, "sessao")));
            if (x.has("caixa")) assertThat(juntar(aqui.get(0, String.class), aqui.get(1, String.class), aqui.get(2, Instant.class).toString())).as(qual).isEqualTo(juntar(texto(x, "caixa"), texto(x, "operador"), instante(x, "abertaEm")));
            assertThat(aqui.get(3, Instant.class)).as(qual).isEqualTo(x.get("fechadaEm").isNull() ? null : Instant.parse(texto(x, "fechadaEm")));
            assertThat(texto(x, "estado").equals("FECHADA")).as(qual).isEqualTo(aqui.get(3) != null);
        }
        assertThat(novos("""
            SELECT v.id::text, concat_ws('|', v.numero, f.numero, c.numero, u.nome, f.subtotal, f.iva_total, v.total,
                (SELECT string_agg(concat_ws(' ', p.sku, trim_scale(l.quantidade), fl.preco_unitario, trim_scale(l.desconto_percentagem), trim_scale(fl.taxa_iva), fl.subtotal, fl.iva, fl.total), ';' ORDER BY l.ordem)
                    FROM venda_linha l JOIN produto p ON p.id = l.produto JOIN fatura_linha fl ON fl.fatura = v.fatura AND fl.ordem = l.ordem WHERE l.venda = v.id),
                (SELECT string_agg(concat_ws(' ', meio, valor, troco), ';' ORDER BY ordem) FROM venda_pagamento WHERE venda = v.id)), v.vendida_em
            FROM venda v JOIN fatura f ON f.id = v.fatura JOIN sessao_pos s ON s.id = v.sessao_pos JOIN sessao_caixa c ON c.id = s.sessao_caixa JOIN utilizador u ON u.id = s.operador WHERE v.cliente IS NULL"""))
            .as("%s: vendas", qual).isEqualTo(lista(gespro, "vendas").stream().map(v -> {
                // Aqui uma venda não tem estado: se está na base, concluiu-se. E nestes cenários nenhuma traz cliente.
                assertThat(List.of(texto(v, "estado"), texto(v, "numero"), v.get("cliente").isNull())).containsExactly("CONCLUIDA", texto(gespro, "venda"), true);
                return juntar(texto(v, "numero"), texto(v, "documento"), texto(v, "caixa"), texto(v, "operador"), texto(v, "subtotal"), texto(v, "ivaTotal"), texto(v, "total"),
                    v.get("linhas").valueStream().map(l -> String.join(" ", texto(l, "produto"), curto(l, "quantidade"), texto(l, "precoUnitario"), curto(l, "descontoPercentagem"), curto(l, "taxaIva"), texto(l, "subtotal"),
                        texto(l, "ivaItem"), texto(l, "total"))).collect(Collectors.joining(";")),
                    v.get("pagamentos").valueStream().map(x -> String.join(" ", texto(x, "tipo"), texto(x, "valor"), x.get("troco").isNull() ? "0.00" : texto(x, "troco"))).collect(Collectors.joining(";")), instante(v, "data"));
            }).toList());
        if (gespro.has("saldos")) gespro.get("saldos").properties().forEach(s -> saldos.put(s.getKey(), new BigDecimal(s.getValue().asString()).stripTrailingZeros().toPlainString()));
        assertThat(new TreeMap<>(bd.fetch("SELECT p.sku || ' em ' || a.codigo, trim_scale(s.saldo)::text FROM saldo_stock s JOIN produto p ON p.id = s.produto JOIN armazem a ON a.id = s.armazem")
            .intoMap(r -> r.get(0, String.class), r -> r.get(1, String.class)))).as("%s: saldos", qual).isEqualTo(saldos);
        if (gespro.has("series")) gespro.get("series").properties().forEach(s -> series.put(s.getKey(), s.getValue().asInt()));
        assertThat(seriesDaqui()).as("%s: séries", qual).isEqualTo(series);

        if (proprio != null) {
            var a = periodo(passo).get("apuramento");
            assertThat(List.of(texto(a, "liquidado"), texto(a, "creditoAnterior"), texto(a, "saldo"), texto(a, "versao"))).as(qual).isEqualTo(List.of(proprio.liquidado(), proprio.credito(), proprio.saldo(), "1"));
            assertThat(a.get("linhas").valueStream().map(FechoParidadeTest::linhaDoApuramento)).as(qual).containsExactlyInAnyOrderElementsOf(proprio.linhas());
            assertThat(a.get("linhas")).as(qual).noneMatch(l -> l.has("divergencia"));
        } else if (!diverge) for (var a : lista(gespro, "apuramentos")) compararApuramento(qual, passo, a, gespro);
        if (fez && texto(passo, "op").equals("fechar")) compararFecho(qual, passo, gespro);
        for (var r : lista(gespro, "reaberturas")) if (fez) assertThat(campos(periodo(passo).get("reabertura"), "motivo", "porNome", "em")).as(qual).isEqualTo(List.of(texto(r, "motivo"), texto(r, "por"), instante(r, "em")));
        // Onde aqui dá outra coisa, conta o que se fez aqui.
        if (!diverge) {
            lista(gespro, "periodos").forEach(x -> por(fechados, texto(x, "periodo"), texto(x, "estado").equals("FECHADO")));
            lista(gespro, "apuramentos").forEach(x -> por(apurados, texto(x, "periodo"), !texto(x, "estado").equals("ESTORNADO")));
        } else if (fez && passo.has("mes")) por(texto(passo, "op").equals("fechar") ? fechados : apurados, texto(passo, "mes"), true);
        // No gespro o mês e o apuramento têm cada um o seu estado. Aqui é um só.
        assertThat(estados()).as("%s: estado dos meses", qual).allSatisfy((mes, estado) -> assertThat(estado).as(mes).isEqualTo(fechados.contains(mes) ? "FECHADO" : apurados.contains(mes) ? "IVA_APURADO" : "ABERTO"));
        assertThat(estados().keySet()).as(qual).containsAll(fechados).containsAll(apurados);
    }

    private static void por(Set<String> meses, String mes, boolean esta) {
        if (esta) meses.add(mes);
        else meses.remove(mes);
    }

    private void compararLancamentos(String qual, JsonNode gespro, List<LancamentoDaqui> aqui) {
        var esperados = lista(gespro, "lancamentos");
        assertThat(aqui).as("%s: lançamentos", qual).hasSameSizeAs(esperados);
        for (int i = 0; i < esperados.size(); i++) {
            var l = esperados.get(i);
            var vazios = l.get("partidas").valueStream().allMatch(x -> x.get("historico").isNull());
            if (vazios) {
                aceites.add(Razao.HISTORICO_VAZIO);
                assertThat(aqui.get(i).partidas()).as(qual).allSatisfy(x -> assertThat(x.historico()).isNotBlank());
            }
            if (texto(l, "origem").equals("PAGAMENTO") && texto(l, "documento").startsWith("FAT")) {
                aceites.add(Razao.DOCUMENTO_DO_RECEBIMENTO);
                assertThat(aqui.get(i).documentoTipo()).as(qual).isEqualTo("Recebimento");
            }
            assertThat(aqui.get(i).cabecalho()).as(qual).isEqualTo(juntar(texto(l, "diario"), texto(l, "periodo"), texto(l, "numero"), instante(l, "data"), texto(l, "origem"), texto(l, "documento"),
                // Uma devolução pode sair por vários meios: o nosso histórico não diz por qual.
                texto(l, "historico").replace("Devolução em numerário da", "Devolução da")));
            assertThat(aqui.get(i).partidas().stream().map(x -> x.valores() + (vazios ? "" : " " + x.historico()))).as(qual).containsExactlyInAnyOrderElementsOf(l.get("partidas").valueStream()
                .map(x -> String.join(" ", texto(x, "conta"), texto(x, "tipo"), texto(x, "valor")) + (vazios ? "" : " " + texto(x, "historico"))).toList());
        }
        // Aqui um lançamento está estornado se houver outro que o anule.
        if (gespro.has("estadosDosLancamentos")) gespro.get("estadosDosLancamentos").properties().forEach(e -> assertThat(bd.fetchSingle("""
            SELECT CASE WHEN EXISTS (SELECT FROM lancamento x WHERE x.documento_tipo = 'Lancamento' AND x.documento_id = l.id) THEN 'ESTORNADO' ELSE 'LANCADO' END
            FROM lancamento l WHERE concat_ws(' ', l.diario, l.periodo, lpad(l.numero::text, 6, '0')) = ?""", e.getKey()).get(0)).as("%s: estado de %s", qual, e.getKey()).isEqualTo(e.getValue().asString()));
    }

    private void compararApuramento(String qual, JsonNode passo, JsonNode gespro, JsonNode tudo) {
        if (texto(gespro, "estado").equals("ESTORNADO")) {
            assertThat(periodo(passo).has("apuramento")).as(qual).isFalse();
            assertThat(bd.fetchSingle("SELECT a.versao || ' ' || e.motivo FROM apuramento_iva a JOIN apuramento_iva_estorno e ON e.apuramento = a.id WHERE a.periodo = ? ORDER BY a.versao DESC LIMIT 1", texto(gespro, "periodo")).get(0))
                .as(qual).isEqualTo(texto(gespro, "versao") + " " + texto(tudo.get("estornos").get(0), "motivo"));
            return;
        }
        var a = periodo(passo).get("apuramento");
        assertThat(texto(a, "versao")).as(qual).isEqualTo(texto(gespro, "versao"));
        if (texto(gespro, "estado").equals("DECLARADO")) {
            assertThat(campos(a.get("declaracao"), "entregueEm", "referencia")).as(qual).isEqualTo(List.of(texto(gespro, "declaradoEm").substring(0, 10), texto(gespro, "referencia")));
            assertThat(bd.fetchSingle("SELECT u.nome FROM apuramento_iva_declaracao d JOIN utilizador u ON u.id = d.por WHERE d.apuramento = ?::uuid", texto(a, "id")).get(0)).as(qual).isEqualTo(texto(gespro, "declaradoPor"));
            return;
        }
        assertThat(campos(a, "liquidado", "dedutivel", "regularizacoes", "creditoAnterior", "saldo", "porNome")).as(qual).isEqualTo(campos(gespro, "liquidado", "dedutivel", "regularizacoes", "creditoAnterior", "saldo", "por"));
        assertThat(a.has("lancamento")).as(qual).isEqualTo(!gespro.get("lancamento").isNull());
        assertThat(a.get("linhas").valueStream().map(FechoParidadeTest::linhaDoApuramento)).as(qual).containsExactlyInAnyOrderElementsOf(gespro.get("linhas").valueStream().map(FechoParidadeTest::linhaDoApuramento).toList());
        for (var l : gespro.get("linhas")) if (!l.get("divergencia").isNull()) {
            aceites.add(Razao.DIVERGENCIA);
            // Dez linhas de 0,03, todas sem IVA.
            assertThat(texto(l, "divergencia")).as(qual).isEqualTo("0.05");
        }
        assertThat(a.get("linhas")).as("%s: nos cenários todo o IVA tem documento", qual).noneMatch(l -> l.has("divergencia"));
    }

    /** O do gespro só traz as contas que mexeram no mês, e o saldo dele é a diferença das duas colunas. O nosso traz todas, com o saldo acumulado. */
    private void compararFecho(String qual, JsonNode passo, JsonNode gespro) {
        var mes = texto(passo, "mes");
        var f = periodo(passo).get("fecho");
        var daApi = feito(200, pedir("GET", "/contabilidade/balancete?de=" + mes + "-01&ate=" + java.time.YearMonth.parse(mes).atEndOfMonth(), admin, null)).corpo();
        assertThat(f.get("balancete").valueStream().map(c -> campos(c, "conta", "debitos", "creditos", "saldo"))).as(qual).containsExactlyElementsOf(daApi.get("contas").valueStream().map(c -> campos(c, "codigo", "debitos", "creditos", "saldoActual")).toList());
        if (!gespro.has("fechos")) return; // só fechou aqui: o balancete do mês compara-se no fim
        var esperado = gespro.get("fechos").get(0);
        assertThat(campos(f, "porNome", "em")).as(qual).isEqualTo(List.of(texto(esperado, "por"), instante(esperado, "em")));
        var contas = new TreeMap<String, BigDecimal[]>();
        esperado.get("balancete").forEach(c -> contas.put(texto(c, "codigo"), new BigDecimal[] {valor(c, "totalDebito"), valor(c, "totalCredito")}));
        for (var a : acertos) if (a.mes().equals(mes)) somar(contas.computeIfAbsent(a.conta(), c -> zeros(2)), a);
        contas.values().removeIf(FechoParidadeTest::vazio);
        assertThat(f.get("balancete").valueStream().filter(c -> valor(c, "debitos").signum() + valor(c, "creditos").signum() != 0).map(c -> texto(c, "conta") + " " + texto(c, "debitos") + " " + texto(c, "creditos"))).as(qual)
            .containsExactlyElementsOf(contas.entrySet().stream().map(c -> c.getKey() + " " + c.getValue()[0] + " " + c.getValue()[1]).toList());
    }

    /** Os balancetes que não são iguais têm de o ser depois de tirar os lançamentos que só há lá e juntar os que só há aqui. */
    private void noFim(int documentosAMais, String todosEm) {
        var fim = referencia.get("fim");
        if (todosEm != null) assertThat(estados()).isEqualTo(fim.get("periodos").properties().stream().collect(Collectors.toMap(Map.Entry::getKey, p -> todosEm)));
        var integridade = feito(200, pedir("GET", "/faturas/integridade", admin, null)).corpo();
        assertThat(integridade.get("verificadas").asInt()).isEqualTo(fim.get("integridade").get("documentosVerificados").asInt() + documentosAMais);
        assertThat(integridade.get("falhas")).isEmpty();
        assertThat(acertos).isNotEmpty();
        for (var gespro : fim.get("balancetes")) {
            String de = texto(gespro, "dataInicio"), ate = texto(gespro, "dataFim"), primeiro = de.substring(0, 7), ultimo = ate.substring(0, 7);
            var contas = new TreeMap<String, BigDecimal[]>();
            for (var c : gespro.get("contas")) {
                var n = natureza(texto(c, "codigo"));
                contas.put(texto(c, "codigo"), new BigDecimal[] {valor(c, "debitos"), valor(c, "creditos"), valor(c, "saldoAnterior").multiply(n)});
                assertThat(valor(c, "saldoAnterior").add(valor(c, "debitos").subtract(valor(c, "creditos")).multiply(n))).as("%s %s", de, c).isEqualByComparingTo(valor(c, "saldoAtual"));
            }
            for (var a : acertos) {
                if (a.mes().compareTo(ultimo) > 0) continue;
                var c = contas.computeIfAbsent(a.conta(), x -> zeros(3));
                if (a.mes().compareTo(primeiro) >= 0) somar(c, a);
                else c[2] = c[2].add(a.debitos()).subtract(a.creditos());
            }
            contas.values().removeIf(FechoParidadeTest::vazio);
            var aqui = feito(200, pedir("GET", "/contabilidade/balancete?de=" + de + "&ate=" + ate, admin, null)).corpo();
            assertThat(aqui.get("contas").valueStream().map(c -> String.join(" ", campos(c, "codigo", "saldoAnterior", "debitos", "creditos", "saldoActual"))).filter(c -> !c.endsWith(" 0.00 0.00 0.00 0.00"))).as("%s a %s", de, ate)
                .containsExactlyElementsOf(contas.entrySet().stream().map(c -> {
                    var v = c.getValue();
                    var n = natureza(c.getKey());
                    return String.join(" ", c.getKey(), dinheiro(v[2].multiply(n)), dinheiro(v[0]), dinheiro(v[1]), dinheiro(v[2].add(v[0]).subtract(v[1]).multiply(n)));
                }).toList());
        }
    }

    /** As partidas que o gespro lançou neste passo, e que aqui não há. */
    private void descontar(JsonNode gespro) {
        for (var l : lista(gespro, "lancamentos")) for (var x : l.get("partidas")) acertar(texto(l, "periodo"), texto(x, "conta"), texto(x, "tipo"), valor(x, "valor").negate());
    }

    /** As partidas que só há aqui. */
    private void exigirPartidas(LancamentoDaqui l, List<String> esperadas, String mes) {
        assertThat(l.partidas().stream().map(PartidaDaqui::valores)).containsExactlyInAnyOrderElementsOf(esperadas);
        for (var e : esperadas) {
            var p = e.split(" ");
            acertar(mes, p[0], p[1], new BigDecimal(p[2]));
        }
    }

    private void acertar(String mes, String conta, String lado, BigDecimal valor) {
        var debito = lado.equals("DEBITO");
        acertos.add(new Acerto(mes, conta, debito ? valor : BigDecimal.ZERO, debito ? BigDecimal.ZERO : valor));
    }

    private static void somar(BigDecimal[] colunas, Acerto a) {
        colunas[0] = colunas[0].add(a.debitos());
        colunas[1] = colunas[1].add(a.creditos());
    }

    private static boolean vazio(BigDecimal[] colunas) {
        return Arrays.stream(colunas).allMatch(v -> v.signum() == 0);
    }

    private static BigDecimal[] zeros(int quantos) {
        var v = new BigDecimal[quantos];
        Arrays.fill(v, new BigDecimal("0.00"));
        return v;
    }

    /** 1 se o saldo da conta cresce a débito, −1 se cresce a crédito. */
    private BigDecimal natureza(String conta) {
        return bd.fetchSingle("SELECT natureza FROM conta_pgc WHERE codigo = ?", conta).get(0).equals("DEVEDORA") ? BigDecimal.ONE : BigDecimal.ONE.negate();
    }

    private JsonNode periodo(JsonNode passo) {
        return feito(200, pedir("GET", "/contabilidade/periodos/" + texto(passo, "mes"), admin, null)).corpo();
    }

    private Map<String, String> estados() {
        return feito(200, pedir("GET", "/contabilidade/periodos", admin, null)).corpo().valueStream().collect(Collectors.toMap(p -> texto(p, "mes"), p -> texto(p, "estado")));
    }

    private List<LancamentoDaqui> novosLancamentos() {
        return bd.fetch("""
            SELECT l.id, concat_ws('|', l.diario, l.periodo, lpad(l.numero::text, 6, '0')), l.data, concat_ws('|', l.origem,
                coalesce(f.numero, c.numero, d.numero, a.periodo, rf.numero, concat_ws(' ', o.diario, o.periodo, lpad(o.numero::text, 6, '0'))), l.historico), l.documento_tipo
            FROM lancamento l LEFT JOIN fatura f ON f.id = l.documento_id LEFT JOIN nota_credito c ON c.id = l.documento_id LEFT JOIN nota_debito d ON d.id = l.documento_id
            LEFT JOIN apuramento_iva a ON a.id = l.documento_id LEFT JOIN recebimento r ON r.id = l.documento_id LEFT JOIN fatura rf ON rf.id = r.fatura LEFT JOIN lancamento o ON o.id = l.documento_id
            ORDER BY l.diario, l.periodo, l.numero""").stream().filter(r -> vistos.add("lancamento" + r.get(0))).map(r -> new LancamentoDaqui(r.get(1) + "|" + r.get(2, Instant.class) + "|" + r.get(3), r.get(4, String.class),
                bd.fetch("SELECT concat_ws(' ', conta, lado, valor), historico FROM partida WHERE lancamento = ?", r.get(0)).map(p -> new PartidaDaqui(p.get(0, String.class), p.get(1, String.class))))).toList();
    }

    /** As linhas que ainda não se tinham visto. A primeira coluna é o id, e a última um instante, escrito como na referência. */
    private List<String> novos(String sql) {
        return bd.fetch(sql).stream().filter(r -> vistos.add(sql.hashCode() + r.get(0, String.class))).map(r -> r.get(1, String.class) + "|" + r.get(2, Instant.class)).sorted().toList();
    }

    private static String documento(JsonNode d, String meio) {
        return juntar(texto(d, "numero"), texto(d, "nuitEmitente"), meio, texto(d, "subtotal"), texto(d, "ivaTotal"), texto(d, "total"), texto(d, "hash"), texto(d, "lancamento"), instante(d, "dataEmissao"));
    }

    private static String linhaDoApuramento(JsonNode l) {
        return String.join(" ", texto(l, "conta"), l.hasNonNull("taxa") ? curto(l, "taxa") : "-", l.hasNonNull("base") ? texto(l, "base") : "-", texto(l, "imposto"));
    }

    private List<Map<String, Object>> linhas(JsonNode passo) {
        return passo.get("linhas").valueStream().map(l -> {
            var produto = cenario.get("produtos").get(texto(l, "produto"));
            var isento = new BigDecimal(texto(produto, "taxaIva")).signum() == 0;
            var linha = com(Map.of("desconto", "0", "descricao", texto(produto, "nome"), "quantidade", numero(l, "quantidade"), "precoUnitario", l.has("preco") ? numero(l, "preco") : texto(produto, "precoVenda"),
                "taxaIva", texto(produto, "taxaIva")), "motivoIsencao", isento ? "Isento nos termos do Código do IVA" : null);
            if (texto(passo, "op").equals("fatura")) linha.put("produto", ids.get(texto(l, "produto")));
            return linha;
        }).toList();
    }

    private int ordem(String factura, String produto) {
        return facturas.get(factura).get("linhas").valueStream().map(l -> texto(l, "produto")).toList().indexOf(produto);
    }

    private static String fimDoMes(String mes) {
        return java.time.YearMonth.parse(mes).plusMonths(1).atDay(1).atStartOfDay(Maputo.FUSO).toInstant().minusMillis(1).toString();
    }

    /** Uma série por estrear é o mesmo que nenhuma: o gespro só as cria quando as usa. */
    private Map<String, Integer> seriesDaqui() {
        return new TreeMap<>(bd.fetch("SELECT prefixo || '/' || ano, proximo_numero FROM serie_documento WHERE proximo_numero > 1").intoMap(r -> r.get(0, String.class), r -> r.get(1, Integer.class)));
    }

    private void registar(String nome, R criado) {
        assertThat(criado.estado()).as("%s: %s", nome, criado.corpo()).isBetween(200, 299);
        ids.put(nome, criado.texto("id"));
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

    private static String instante(JsonNode n, String campo) {
        return Instant.parse(texto(n, campo)).toString();
    }

    private static String curto(JsonNode n, String campo) {
        return valor(n, campo).stripTrailingZeros().toPlainString();
    }

    private static List<String> nulos(JsonNode n, String campo) {
        return Arrays.asList(n.get(campo).isNull() ? null : texto(n, campo));
    }

    private static String dinheiro(BigDecimal valor) {
        return valor.setScale(2).toPlainString();
    }

    private static String numero(JsonNode p, String campo) {
        return p.get(campo).decimalValue().toPlainString();
    }

    private static BigDecimal valor(JsonNode n, String campo) {
        return new BigDecimal(texto(n, campo));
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
