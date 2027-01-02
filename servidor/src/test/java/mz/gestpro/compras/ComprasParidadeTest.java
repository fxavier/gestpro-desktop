package mz.gestpro.compras;

import static java.util.Map.entry;
import static mz.gestpro.compras.ComprasParidadeTest.Diferenca.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.dividas.PagamentoSemPermissaoDoMeio;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corre o cenário de Compras do gespro (compras-cenario.json) pela API, do primeiro ao último passo, e compara com o que ele deu
 * (compras-4362766.json).
 *
 * <p>Depois de cada passo põe-se tudo o que está gravado aqui na forma do retrato do gespro, um valor por caminho, e compara-se com o
 * que o gespro tem nesse momento, também no que o passo não devia ter mudado. Onde se faz de outra maneira de propósito, uma
 * {@link Diferenca} diz que valor tem de estar aqui em vez do dele: não basta ser diferente. Tudo o resto junta-se e falha no fim,
 * com o passo, o caminho e os dois valores.
 */
@Import(PagamentoSemPermissaoDoMeio.class)
@TestPropertySource(properties = {"teste.contexto=compras-paridade", "teste.inicio=2026-05-04T06:00:00Z"})
class ComprasParidadeTest extends CenarioDeRecepcoes {
    /** O que se faz de outra maneira de propósito, e onde está decidido: uma secção de compras.md, ou uma linha de paridade.md. */
    enum Diferenca {
        // As que o cenário assinala no passo.
        MOTIVO_A_PARTE("Motivo de cancelar um documento de compra", "compras.md, 8"),
        CONVERSAO("Linhas e preços de um pedido convertido", "compras.md, 6, Conversão, e 9, n.º 1"),
        VENCIMENTO("Vencimento da dívida de uma recepção", "compras.md, 6, Vencimento, e 9, n.º 1"),
        CONTA_DEBITADA("Conta debitada por uma recepção", "compras.md, 2: reconhecer lança D 211"),
        ISENTO("Conta a pagar sem IVA à taxa normal", "compras.md, 6, Conta à mão"),
        NIVEL_CORRENTE("Decidir num nível que já passou", "compras.md, 6, Aprovação, e 10, n.º 12"),
        CANCELAR_EM_APROVACAO("Cancelar uma requisição em aprovação", "compras.md, 8, Estados aceites"),
        TOTAL_DA_REQUISICAO("Total de uma requisição", "V30: a soma das linhas"),
        NIVEL_SALTADO("Nível que não é o seguinte", "compras.md, 6, Aprovação"),
        PEDIDO_POR_APROVAR("Pedido com circuito activo", "compras.md, 6, Pedido com circuito, e 9, n.º 1"),
        COTACAO_VENCIDA("Cotação com a validade passada", "compras.md, 8, Estados aceites"),
        CONTA_VENCIDA("Conta a pagar vencida", "compras.md, 1 e 6, Vencimento"),
        IVA_SEM_DOCUMENTO("IVA de uma conta a pagar sem documento", "compras.md, 8: iva exige documento"),
        UMA_CONVERSAO("Converter duas vezes a mesma cotação", "compras.md, 10, n.º 11"),
        DESCONTO("Desconto maior do que a linha de um pedido", "compras.md, 7"),
        CASAS("Casas a mais no preço", "compras.md, 8, Corpos"),
        NUMERO_PERDIDO("Número de um pedido que falha", "compras.md, 3: nenhum número se perde"),
        UM_ARMAZEM("Armazéns de uma recepção", "compras.md, 9, n.º 6"),
        // As que vieram depois do cenário, ou que o tempo traz: aparecem também em passos que ele não assinala.
        COTACAO_INCOMPLETA("Adjudicar a quem não deu preço a tudo", "compras.md, 6, Conversão"),
        IVA_EM_44311("IVA de uma conta a pagar à mão", "compras.md, 4, n.º 4"),
        IVA_POR_TAXA("IVA de cada taxa numa dívida", "compras.md, 6, IVA por taxa"),
        FOTOGRAFIA("Níveis de aprovação por decidir", "compras.md, 6, Aprovação"),
        PAGAMENTO_FORNECEDOR("Documento de um pagamento a fornecedor", "compras.md, 6, Pagar"),
        CODIGO("Códigos das recusas de Compras", "compras.md, 7"),
        HISTORICO("Histórico das partidas de uma dívida ou de um pagamento", "o coordenador, em 2027-01-02"),
        MOTIVO_DO_ESTORNO("Motivo de cancelar uma conta a pagar", "o coordenador, em 2027-01-02: fica em conta_pagar_cancelamento"),
        SAIDAS_DO_CAIXA_ABERTO("Total de saídas de um caixa aberto", "o coordenador, em 2027-01-02: a bancada lê a coluna, que o gespro só escreve ao fechar"),
        SEM_CONTA("Conta a pagar sem conta a debitar", "compras.md, 7"),
        // As que o cenário não traz: prova-as outro teste.
        MES_FECHADO("Factura de um mês fechado", "compras.md, 6, Conta à mão", "nucleo.dividas.DividasComMesFechadoTest.umaFacturaQueChegaDepoisDoFechoGuardaASuaDataELancaHoje"),
        IVA_CONFERIDO("IVA de uma conta à mão contra a taxa", "compras.md, 10, n.º 16", "nucleo.dividas.ContasAMaoTest.oIvaConfereSeComATaxaComUmMeticalDeFolga"),
        DOCUMENTO_REPETIDO("Mesmo documento do mesmo fornecedor", "compras.md, 6, Conta à mão", "nucleo.dividas.ContasAMaoTest.oMesmoDocumentoDoMesmoFornecedorSoEntraUmaVezPorAno"),
        CONTAS_A_DEBITAR("Contas a debitar numa conta à mão", "compras.md, 10, n.º 14", "nucleo.dividas.ContasAMaoTest.haContasQueNaoServemParaUmaDespesa"),
        PERMISSAO_DO_MEIO("Permissão do meio ao pagar a um fornecedor", "compras.md, 5", "nucleo.dividas.PagamentosTest.semAPermissaoDoMeioNaoSePaga"),
        FORNECEDOR_DESACTIVADO("Enviar um pedido a um fornecedor desactivado", "compras.md, 8, Estados aceites", "compras.RecepcoesTest.umFornecedorDesactivadoSoNaoRecebePedidosNovos");

        final String linha;
        /** Nulo: é o cenário que a prova. */
        final String teste;

        Diferenca(String linha, String decidida) {
            this(linha, decidida, null);
        }

        Diferenca(String linha, String decidida, String teste) {
            this.linha = linha;
            this.teste = teste;
            assert !decidida.isBlank();
        }
    }

    private static final Set<Diferenca> SEM_AVISO = EnumSet.of(MOTIVO_A_PARTE, CONTA_VENCIDA, COTACAO_INCOMPLETA, IVA_EM_44311, IVA_POR_TAXA, FOTOGRAFIA, PAGAMENTO_FORNECEDOR, CODIGO,
        HISTORICO, MOTIVO_DO_ESTORNO, SAIDAS_DO_CAIXA_ABERTO, SEM_CONTA);

    /** Campos do gespro sem par aqui, porque lá têm sempre este valor (compras.md, 1, e «Estado da fatura; tipo e estado do lançamento»). Com outro, é uma diferença. */
    private static final Map<String, String> SEMPRE = Map.of("contasPagar tipoDocumento", "FACTURA", "pedidos entregaReal", "null", "pagamentos estado", "CONCLUIDO", "lancamentos observacoes", "null");

    /** O mesmo motivo de recusa, com o nome que tem aqui: compras.md, 7. */
    private static final Map<String, String> CODIGOS = Map.ofEntries(entry("TRANSICAO_INVALIDA", "DOCUMENTO_NOUTRO_ESTADO"), entry("ESTADO_INVALIDO", "DOCUMENTO_NOUTRO_ESTADO"),
        entry("WORKFLOW_DUPLICADO", "CIRCUITO_EM_USO"), entry("WORKFLOW_ACTIVO_DUPLICADO", "CIRCUITO_ACTIVO_REPETIDO"), entry("MOTIVO_OBRIGATORIO", "PEDIDO_INVALIDO"), entry("VALIDACAO", "PEDIDO_INVALIDO"),
        entry("ITEM_FORA_DA_COTACAO", "PEDIDO_INVALIDO"), entry("LOCALIZACAO_INATIVA", "ARMAZEM_INACTIVO"), entry("DOCUMENTO_FORNECEDOR_INCOMPLETO", "PEDIDO_INVALIDO"),
        entry("CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO", "PEDIDO_INVALIDO"), entry("PARTIDAS_DESEQUILIBRADAS", "IVA_NAO_BATE"), entry("CONTA_PAGAR_DE_RECEPCAO", "CONTA_DE_RECEPCAO"),
        entry("PAGAMENTO_EXCEDIDO", "PAGAMENTO_EXCEDE_SALDO"), entry("CONTA_BANCARIA_INCOMPATIVEL", "CONTA_BANCARIA_INVALIDA"), entry("SESSAO_CAIXA_NECESSARIA", "SESSAO_CAIXA_FECHADA"));
    /** Onde o mesmo código do gespro tem aqui outro, conforme o que se pediu. */
    private static final Map<String, String> CODIGOS_DO_PASSO = Map.ofEntries(entry("decide quem não é aprovador", "APROVACAO_ENCERRADA"), entry("o mesmo aprovador outra vez", "APROVACAO_ENCERRADA"),
        entry("vencimento antes da emissão", "VENCIMENTO_ANTERIOR_A_EMISSAO"), entry("cancelar outra vez", "CONTA_A_PAGAR_TERMINADA"), entry("cheque sem conta bancária", "CONTA_BANCARIA_INVALIDA"),
        entry("pagar o que já está pago", "CONTA_A_PAGAR_TERMINADA"), entry("pagar uma conta cancelada", "CONTA_A_PAGAR_TERMINADA"));
    /** O que o gespro aceita e aqui se recusa, ou ao contrário, ou se recusa por outra razão: vazio é aceitar. */
    private static final Map<String, Map.Entry<String, Diferenca>> DECISAO_CONTRARIA = Map.ofEntries(
        entry("o nível 1 decide outra vez", entry("APROVACAO_ENCERRADA", NIVEL_CORRENTE)), entry("cancelar em aprovação", entry("", CANCELAR_EM_APROVACAO)),
        entry("Q6: adjudicar", entry("COTACAO_INCOMPLETA", COTACAO_INCOMPLETA)), entry("confirmar sem aprovação", entry("PEDIDO_EM_APROVACAO", PEDIDO_POR_APROVAR)),
        entry("adjudicar cinco dias depois da validade", entry("COTACAO_VENCIDA", COTACAO_VENCIDA)), entry("base e IVA que não somam o total, sem tipo", entry("PEDIDO_INVALIDO", IVA_SEM_DOCUMENTO)),
        entry("sem conta de gasto", entry("PEDIDO_INVALIDO", SEM_CONTA)),
        // Já não se chegou a adjudicar.
        entry("converter com uma linha sem preço do vencedor", entry("DOCUMENTO_NOUTRO_ESTADO", COTACAO_INCOMPLETA)), entry("converter a mesma cotação com outra requisição", entry("COTACAO_JA_CONVERTIDA", UMA_CONVERSAO)),
        entry("desconto maior do que a linha", entry("DESCONTO_EXCEDE_A_LINHA", DESCONTO)), entry("preço com três casas", entry("PEDIDO_INVALIDO", CASAS)),
        entry("pedido a um fornecedor que não existe: o número perde-se", entry("NAO_ENCONTRADO", NUMERO_PERDIDO)), entry("dois armazéns na mesma recepção", entry("PEDIDO_INVALIDO", UM_ARMAZEM)));
    /** O campo que a recusa aponta. Vazio: não é de um campo só. */
    private static final Map<String, String> CAMPOS = Map.of("justificativa", "justificacao", "itens", "linhas", "itens.0", "", "motivo", "motivo", "valorOriginal", "valor");

    private static final Map<String, String> MEIOS = Map.of("TRANSFERENCIA_BANCARIA", "TRANSFERENCIA", "M-PESA", "MPESA", "NUMERARIO", "DINHEIRO", "CHEQUE", "CHEQUE");
    private static final Set<String> CONHECIDOS = Set.of("nome", "op", "hora", "diferenca", "recusa", "campos", "series", "saldos", "circuitos", "requisicoes", "cotacoes", "pedidos", "recepcoes", "contasPagar",
        "pagamentos", "lancamentos", "caixas", "movimentosCaixa", "movimentosStock");
    private static final String NADA = "(não há)", NULO = "null", INEXISTENTE = "00000000-0000-4000-8000-000000000000";

    @Autowired PagamentoSemPermissaoDoMeio semPermissao;

    private final JsonNode cenario = ler("compras-cenario"), referencia = ler("compras-4362766");
    /** O nome do cenário, ou o número, de cada coisa criada; e o contrário. */
    private final Map<String, String> ids = new HashMap<>(), nomes = new HashMap<>(), sessoes = new HashMap<>();
    /** A ordem de cada linha de uma cotação ou de um pedido, pela descrição. */
    private final Map<String, Map<String, Integer>> ordens = new HashMap<>();

    /** O que o gespro tem, passo a passo, e o que aqui fica em vez disso. */
    private final TreeMap<String, String> gespro = new TreeMap<>();
    private final Map<String, Troca> trocas = new LinkedHashMap<>();
    private Map<String, String> devido = new TreeMap<>();
    /** As diferenças deste momento, e quem as explica. */
    private Map<String, Map.Entry<String, Diferenca>> marcas = new HashMap<>();
    private final Set<String> jaDitas = new HashSet<>();
    private final List<String> porExplicar = new ArrayList<>();

    /** Vale enquanto o gespro não mudar este valor outra vez. */
    private record Troca(String noGespro, String aqui, Diferenca porque) {}

    @Test
    void asMesmasComprasDaoOMesmoQueNoGespro() {
        preparar();
        assertThat(referencia.get("passos")).hasSameSizeAs(cenario.get("passos")).hasSize(192);
        int iguais = 0, soPosteriores = 0, assinalados = 0;
        var passosDe = new EnumMap<Diferenca, Integer>(Diferenca.class);
        for (int i = 0; i < cenario.get("passos").size(); i++) {
            var passo = cenario.get("passos").get(i);
            var deles = referencia.get("passos").get(i);
            var nome = texto(passo, "nome");
            assertThat(texto(deles, "nome")).isEqualTo(nome);
            assertThat(CONHECIDOS).as(nome).containsAll(deles.propertyNames());

            irPara(Instant.parse(texto(passo, "hora")));
            var antes = retrato();
            var r = fazer(passo);
            var vistas = EnumSet.noneOf(Diferenca.class);
            compararRecusa(nome, deles, r, vistas);
            if (r.codigo() != null && !retrato().equals(antes)) porExplicar.add(nome + " | recusou e deixou rasto");

            juntar(deles);
            trocar(nome, passo, deles);
            vistas.addAll(calcularDevido());
            comparar(nome, aqui());

            if (passo.has("diferenca")) {
                // Também as que já vinham de trás, neste documento.
                deles.properties().stream().filter(t -> t.getValue().isArray() && t.getValue().path(0).isObject()).map(t -> t.getKey() + "/" + t.getValue().get(0).valueStream().findFirst().orElseThrow().asString() + "/")
                    .forEach(d -> marcas.forEach((k, m) -> { if (k.startsWith(d)) vistas.add(m.getValue()); }));
                assertThat(vistas.stream().anyMatch(d -> !EnumSet.of(CODIGO, FOTOGRAFIA, IVA_POR_TAXA, IVA_EM_44311, PAGAMENTO_FORNECEDOR, HISTORICO).contains(d))).as("%s: o cenário assinala uma diferença", nome).isTrue();
                assinalados++;
            } else {
                assertThat(SEM_AVISO).as("%s: o cenário não assinala a diferença", nome).containsAll(vistas);
                if (vistas.isEmpty()) iguais++;
                else soPosteriores++;
            }
            vistas.forEach(d -> passosDe.merge(d, 1, Integer::sum));
        }
        noFim();
        assertThat(porExplicar).as("diferenças que nenhum contrato declara: passo | caminho | gespro | aqui").isEmpty();
        // Uma diferença decidida que deixe de aparecer também se nota.
        assertThat(passosDe.keySet()).containsExactlyInAnyOrderElementsOf(Stream.of(Diferenca.values()).filter(d -> d.teste == null).toList());
        assertThat(List.of(iguais, soPosteriores, assinalados)).as("passos iguais, só com diferenças que o cenário não assinala, e assinalados").containsExactly(105, 54, 33);
    }

    @Test
    void oQueOCenarioNaoTrazTemOutroTeste() throws Exception {
        for (var d : Diferenca.values()) if (d.teste != null) {
            var ponto = d.teste.lastIndexOf('.');
            var classe = Class.forName("mz.gestpro." + d.teste.substring(0, ponto), false, getClass().getClassLoader());
            assertThat(classe.getDeclaredMethods()).as(d.linha).extracting(Method::getName).contains(d.teste.substring(ponto + 1));
        }
    }

    /** Uma diferença sem linha em paridade.md, ou uma linha que já não é de nenhuma. */
    @Test
    void asDiferencasSaoAsDeParidade() throws Exception {
        var texto = Files.readString(Path.of("../docs/contratos/paridade.md"));
        var titulo = "\n## Diferenças esperadas de Compras\n";
        assertThat(texto).contains(titulo);
        var seccao = texto.substring(texto.indexOf(titulo) + titulo.length()).split("\n## ")[0];
        // As duas primeiras linhas são o cabeçalho.
        assertThat(seccao.lines().filter(l -> l.startsWith("| ")).skip(2).map(l -> l.substring(2, l.indexOf(" | ", 2))))
            .containsExactlyInAnyOrderElementsOf(Stream.of(Diferenca.values()).map(d -> d.linha).toList());
    }

    private void preparar() {
        cenario.get("produtos").properties().forEach(p -> registar(p.getKey(), criado("/produtos", Map.of("sku", p.getKey(), "nome", texto(p.getValue(), "nome"), "unidadeMedida", "UN",
            "precoVenda", texto(p.getValue(), "precoVenda"), "categoriaIva", categoriaIva(texto(p.getValue(), "taxaIva"))))));
        cenario.get("armazens").properties().forEach(a -> {
            registar(a.getKey(), criado("/armazens", Map.of("codigo", a.getKey(), "nome", texto(a.getValue(), "nome"))));
            if (a.getValue().has("ativa")) feito(204, pedir("DELETE", "/armazens/" + ids.get(a.getKey()) + "/activacao", admin, null));
        });
        cenario.get("fornecedores").properties().forEach(f -> registar(f.getKey(), criado("/fornecedores", Map.of("codigo", f.getKey(), "tipo", "JURIDICA", "nome", texto(f.getValue(), "nome"),
            "nuit", texto(f.getValue(), "nuit"), "email", texto(f.getValue(), "email"), "diasPagamento", f.getValue().get("diasPagamento").asInt()))));
        cenario.get("contasBancarias").properties().forEach(c -> registar(c.getKey(), criado("/contas-bancarias", Map.of("nome", c.getKey(), "conta", texto(c.getValue(), "conta"),
            "tipo", texto(c.getValue(), "tipoConta").equals("CARTEIRA_MOVEL") ? "CARTEIRA_MOVEL" : "BANCO"))));
        cenario.get("terminais").properties().forEach(t -> registar(t.getKey(), criado("/terminais-pos", Map.of("codigo", t.getKey(), "nome", texto(t.getValue(), "nome")))));
        // O gespro não vê aqui as permissões: a bancada chama os serviços. GESTOR tem todas as do cenário.
        for (var u : cenario.get("utilizadores")) registar(u.asString(), criado("/utilizadores", Map.of("nomeUtilizador", entrada(u.asString()), "nome", u.asString(), "palavraPasse", PALAVRA_PASSE, "papeis", List.of("GESTOR"))));
    }

    private static String entrada(String nome) {
        return nome.toLowerCase().replace(" ", "");
    }

    private void irPara(Instant hora) {
        var outroDia = sessoes.isEmpty() || !Maputo.dia(hora).equals(Maputo.dia(relogio.agora));
        relogio.agora = hora;
        if (!outroDia) return;
        admin = entrar("admin");
        for (var u : cenario.get("utilizadores")) sessoes.put(u.asString(), entrar(entrada(u.asString())));
    }

    // ─── Os passos ───────────────────────────────────────────────────────────

    private R fazer(JsonNode p) {
        var quem = sessoes.get(p.has("utilizador") ? texto(p, "utilizador") : "Comprador");
        var hora = texto(p, "hora");
        return switch (texto(p, "op")) {
            case "criarCircuito" -> criar(p, pedir("POST", "/compras/circuitos", quem, com(circuito(p), "id", novo(), "tipo", texto(p, "tipo"))));
            case "editarCircuito" -> pedir("PUT", "/compras/circuitos/" + id(p, "circuito"), quem, circuito(p));
            case "desactivarCircuito" -> pedir("POST", "/compras/circuitos/" + id(p, "circuito") + "/activacao", quem, Map.of("activo", false));
            case "criarRequisicao" -> criar(p, pedir("POST", "/compras/requisicoes", quem, com(Map.of("id", novo(), "data", hora, "departamento", "Obras", "linhas", linhas(p, "itens")),
                "justificacao", texto(p, "justificativa"), "observacoes", opcional(p, "observacoes"))));
            case "submeterRequisicao" -> pedir("POST", "/compras/requisicoes/" + id(p, "requisicao") + "/submissao", quem, null);
            case "cancelarRequisicao" -> pedir("POST", "/compras/requisicoes/" + id(p, "requisicao") + "/cancelamento", quem, Map.of("motivo", texto(p, "motivo")));
            case "decidir" -> pedir("POST", "/compras/requisicoes/" + id(p, "requisicao") + "/decisao", quem, com(Map.of("nivel", p.get("nivel").asInt(), "aprovada", texto(p, "decisao").equals("APROVADO")),
                "observacoes", opcional(p, "observacoes")));
            case "criarCotacao" -> criar(p, pedir("POST", "/compras/cotacoes", quem, com(Map.of("id", novo(), "validaAte", texto(p, "validade").substring(0, 10), "linhas", linhas(p, "itens"),
                "fornecedores", p.get("fornecedores").valueStream().map(f -> ids.get(f.asString())).toList()), "requisicao", p.has("requisicao") && !p.get("requisicao").isNull() ? id(p, "requisicao") : null)));
            case "enviarCotacao" -> pedir("POST", "/compras/cotacoes/" + id(p, "cotacao") + "/envio", quem, null);
            case "responderCotacao" -> pedir("PUT", "/compras/cotacoes/" + id(p, "cotacao") + "/respostas/" + id(p, "fornecedor"), quem, com(Map.of("prazoEntregaDias", p.get("prazo").asInt(),
                "linhas", p.get("respostas").valueStream().map(l -> com(Map.of("ordem", ordem(p, "cotacao", l), "precoUnitario", numero(l, "precoUnitario")), "marca", opcional(l, "marca"))).toList()),
                "condicoesPagamento", opcional(p, "condicoes")));
            case "adjudicar" -> pedir("POST", "/compras/cotacoes/" + id(p, "cotacao") + "/adjudicacao", quem, Map.of("fornecedor", id(p, "fornecedor")));
            case "cancelarCotacao" -> pedir("POST", "/compras/cotacoes/" + id(p, "cotacao") + "/cancelamento", quem, Map.of("motivo", texto(p, "motivo")));
            case "converter" -> criar(p, pedir("POST", "/compras/pedidos/conversao", quem, Map.of("id", novo(), "requisicao", id(p, "requisicao"), "cotacao", id(p, "cotacao"))));
            case "criarPedido" -> criar(p, pedir("POST", "/compras/pedidos", quem, com(Map.of("id", novo(), "fornecedor", id(p, "fornecedor"), "data", hora, "condicoesPagamento", texto(p, "condicoes"),
                "prazoEntregaDias", p.get("prazo").asInt(), "entregaPrevista", Maputo.dia(Instant.parse(hora).plus(Duration.ofDays(p.get("prazo").asInt()))).toString(), "enderecoEntrega", "Estaleiro da Matola",
                "linhas", linhas(p, "linhas")))));
            case "enviarPedido" -> doPedido(p, quem, "envio");
            case "confirmarPedido" -> doPedido(p, quem, "confirmacao");
            case "pedidoEmTransito" -> doPedido(p, quem, "transito");
            case "cancelarPedido" -> doPedido(p, quem, "cancelamento");
            case "fecharEmFalta" -> doPedido(p, quem, "fecho-em-falta");
            case "receber" -> pedir("POST", "/compras/pedidos/" + id(p, "pedido") + "/recepcoes", quem, recepcao(p));
            case "criarContaPagar" -> criar(p, pedir("POST", "/contas-a-pagar", quem, conta(p)));
            case "cancelarContaPagar" -> pedir("POST", "/contas-a-pagar/" + id(p, "contaPagar") + "/cancelamento", quem, Map.of("motivo", texto(p, "motivo")));
            case "pagar" -> pagar(p, quem);
            case "abrirCaixa" -> {
                feito(204, pedir("PUT", "/terminais-pos/" + id(p, "terminal") + "/posto", admin, Map.of("posto", postoDe(quem))));
                yield criar(p, pedir("POST", "/caixa/sessoes", quem, Map.of("id", novo(), "terminal", id(p, "terminal"), "fundoInicial", numero(p, "fundo"))));
            }
            case "fecharCaixa" -> pedir("POST", "/caixa/sessoes/" + id(p, "caixa") + "/fecho", quem, Map.of("contado", numero(p, "contado")));
            default -> throw new AssertionError("Operação desconhecida: " + p);
        };
    }

    private R criar(JsonNode p, R r) {
        if (r.codigo() != null) return r;
        ids.put(texto(p, "id"), r.texto("id"));
        if (r.corpo().has("numero")) registar(r.texto("numero"), r);
        if (r.corpo().has("linhas")) ordens.put(r.texto("id"), r.corpo().get("linhas").valueStream().collect(Collectors.toMap(l -> texto(l, "descricao"), l -> l.get("ordem").asInt())));
        return r;
    }

    private R doPedido(JsonNode p, String quem, String mudanca) {
        return pedir("POST", "/compras/pedidos/" + id(p, "pedido") + "/" + mudanca, quem, p.has("motivo") ? Map.of("motivo", texto(p, "motivo")) : null);
    }

    private Map<String, Object> circuito(JsonNode p) {
        return Map.of("nome", texto(p, "nomeCircuito"), "activo", true, "niveis", p.get("niveis").valueStream().map(n -> Map.of("nivel", n.get("nivel").asInt(), "nome", texto(n, "nome"),
            "minimo", numero(n, "valorMinimo"), "maximo", numero(n, "valorMaximo"), "quorum", texto(n, "tipoAprovacao"), "aprovadores", n.get("aprovadores").valueStream().map(a -> ids.get(a.asString())).toList())).toList());
    }

    /** A taxa de uma linha com produto é a dele: só se manda nas outras. */
    private List<Map<String, Object>> linhas(JsonNode p, String campo) {
        return p.get(campo).valueStream().map(l -> {
            Map<String, Object> m = new HashMap<>(Map.of("descricao", texto(l, "descricao"), "unidadeMedida", "UN", "quantidade", numero(l, "quantidade")));
            if (l.has("produto")) m.put("produto", id(l, "produto"));
            else if (l.has("taxaIva")) m.put("taxaIva", numero(l, "taxaIva"));
            for (var c : List.of("precoEstimado", "precoUnitario", "desconto")) if (l.has(c)) m.put(c, numero(l, c));
            return m;
        }).toList();
    }

    /** O armazém é um só. Com dois, manda-se o de cada linha, que é o que o gespro aceita. */
    private Map<String, Object> recepcao(JsonNode p) {
        var armazens = p.get("linhas").valueStream().map(l -> texto(l, "armazem")).distinct().toList();
        return com(Map.of("id", novo(), "data", texto(p, "hora"), "linhas", p.get("linhas").valueStream().map(l -> {
            var m = com(Map.of("pedidoLinha", ordem(p, "pedido", l), "recebida", numero(l, "recebida"), "aceite", numero(l, "aceite"), "rejeitada", numero(l, "rejeitada")), "motivoRejeicao", opcional(l, "motivo"));
            return armazens.size() == 1 ? m : com(m, "armazem", id(l, "armazem"));
        }).toList()), "armazem", armazens.size() == 1 ? ids.getOrDefault(armazens.getFirst(), INEXISTENTE) : null, "guia", opcional(p, "guia"), "observacoes", opcional(p, "observacoes"));
    }

    private Map<String, Object> conta(JsonNode p) {
        var m = com(Map.of("id", novo(), "fornecedor", id(p, "fornecedor"), "descricao", texto(p, "descricao"), "valor", numero(p, "valor"), "emitidaEm", texto(p, "hora"), "venceEm", texto(p, "vencimento")),
            "contaDebito", opcional(p, "conta"), "observacoes", opcional(p, "observacoes"));
        if (p.has("documento")) m.put("documento", Map.of("numero", texto(p, "documento"), "data", texto(p, "dataDocumento")));
        if (p.has("base")) m.put("iva", com(Map.of("linhas", List.of(Map.of("taxa", numero(p, "taxa"), "base", numero(p, "base"), "iva", numero(p, "iva")))), "tipoAquisicao", opcional(p, "tipoAquisicao")));
        if (p.has("pedido")) m.put("pedido", id(p, "pedido"));
        return m;
    }

    private R pagar(JsonNode p, String quem) {
        if (texto(p, "nome").equals("numerário sem permissão")) {
            var codigo = semPermissao.pagar(UUID.fromString(id(p, "contaPagar")), numero(p, "valor"), relogio.agora, UUID.fromString(ids.get("Comprador")), UUID.fromString(postoDe(quem)));
            return codigo == null ? new R(201, null) : new R(403, JsonMapper.shared().valueToTree(Map.of("codigo", codigo.name())));
        }
        return pedir("POST", "/contas-a-pagar/" + id(p, "contaPagar") + "/pagamentos", quem, com(Map.of("id", novo(), "valor", numero(p, "valor"), "pagoEm", texto(p, "hora"), "meio", MEIOS.get(texto(p, "forma"))),
            "contaBancaria", p.has("contaBancaria") ? id(p, "contaBancaria") : null, "sessaoCaixa", texto(p, "forma").equals("NUMERARIO") ? ids.get("CX1") : null,
            "referencia", opcional(p, "referencia"), "observacoes", opcional(p, "observacoes")));
    }

    private void compararRecusa(String nome, JsonNode deles, R r, Set<Diferenca> vistas) {
        var codigo = r.codigo() == null ? "" : r.codigo().name();
        var recusa = deles.has("recusa") ? texto(deles, "recusa") : "";
        var contraria = DECISAO_CONTRARIA.get(nome);
        var esperado = contraria != null ? contraria.getKey() : CODIGOS_DO_PASSO.getOrDefault(nome, CODIGOS.getOrDefault(recusa, recusa));
        if (contraria != null) vistas.add(contraria.getValue());
        else if (!esperado.equals(recusa)) vistas.add(CODIGO);
        if (codigo.equals("PEDIDO_INVALIDO") && nome.equals("sem conta de gasto")) assertThat(r.corpo().path("campos").propertyNames()).as(nome).containsExactly("contaDebito");
        if (!codigo.equals(esperado)) porExplicar.add(String.join(" | ", nome, "recusa", recusa + (esperado.equals(recusa) ? "" : ", que aqui seria " + esperado), codigo.isEmpty() ? "aceite" : r.corpo().toString()));
        if (deles.has("campos") && codigo.equals("PEDIDO_INVALIDO")) {
            var campos = deles.get("campos").valueStream().map(c -> CAMPOS.get(c.asString())).filter(c -> !c.isEmpty()).toList();
            assertThat(r.corpo().path("campos").propertyNames()).as("%s: campos", nome).containsExactlyInAnyOrderElementsOf(campos);
        }
    }

    // ─── O que o gespro tem, e o que aqui fica em vez disso ──────────────────

    /** Do que mudou, a referência traz o primeiro campo, que o identifica, e os campos que mudaram. */
    private void juntar(JsonNode deles) {
        for (var tabela : deles.properties()) {
            if (tabela.getValue().isArray()) {
                if (!tabela.getKey().equals("campos")) for (var linha : tabela.getValue()) por(gespro, tabela.getKey(), linha);
            } else if (tabela.getValue().isObject()) tabela.getValue().properties().forEach(v -> gespro.put(tabela.getKey() + "/" + v.getKey(), v.getValue().asString()));
        }
    }

    private static void por(Map<String, String> estado, String tabela, JsonNode linha) {
        String chave;
        if (tabela.startsWith("movimentos")) { // nunca mudam: o que os identifica é o que dizem
            var base = tabela + "/" + linha.valueStream().map(JsonNode::asString).collect(Collectors.joining(" "));
            int n = 1;
            while (estado.containsKey(base + " #" + n)) n++;
            estado.put(base + " #" + n, "existe");
            return;
        }
        chave = tabela + "/" + linha.valueStream().findFirst().orElseThrow().asString();
        for (var campo : linha.properties()) {
            var caminho = chave + "/" + campo.getKey();
            estado.keySet().removeIf(k -> k.startsWith(caminho + "/"));
            valores(estado, caminho, campo.getKey(), campo.getValue());
        }
    }

    private static void valores(Map<String, String> estado, String caminho, String campo, JsonNode v) {
        if (v.isArray()) {
            for (int i = 0; i < v.size(); i++) {
                var item = v.get(i);
                // Os que têm identidade dizem-se por ela: ver-se um nível a mais não desloca os outros.
                var chave = switch (campo) {
                    case "aprovacoes" -> texto(item, "nivel") + " " + texto(item, "aprovador");
                    case "fornecedores" -> texto(item, "fornecedor");
                    default -> String.valueOf(i);
                };
                if (estado.keySet().stream().anyMatch((caminho + "/" + chave + "/estado")::equals)) chave += " repetida";
                valores(estado, caminho + "/" + chave, "", item);
            }
        } else if (v.isObject()) v.properties().forEach(x -> valores(estado, caminho + "/" + x.getKey(), x.getKey(), x.getValue()));
        // Aqui as previsões são um dia de Maputo, e não um instante: compras.md, 8.
        else estado.put(caminho, v.isNull() ? NULO : campo.equals("validade") || campo.equals("entregaPrevista") ? Maputo.dia(Instant.parse(v.asString())).toString() : v.asString());
    }

    private void troca(String caminho, String aqui, Diferenca porque) {
        trocas.put(caminho, new Troca(gespro.getOrDefault(caminho, NADA), aqui, porque));
    }

    private void naoHa(String parte, Diferenca porque) {
        for (var k : gespro.keySet()) if (k.contains(parte)) troca(k, NADA, porque);
    }

    private void pendente(String documento, String nivelEAprovador, Diferenca porque) {
        var caminho = documento + "/aprovacoes/" + nivelEAprovador + "/";
        troca(caminho + "nivel", nivelEAprovador.substring(0, 1), porque);
        troca(caminho + "aprovador", nivelEAprovador.substring(2), porque);
        troca(caminho + "estado", "PENDENTE", porque);
        troca(caminho + "data", NULO, porque);
        troca(caminho + "observacoes", NULO, porque);
    }

    private void semPedido(String numero, String requisicao, Diferenca porque) {
        naoHa("pedidos/" + numero + "/", porque);
        troca("series/PC/2026", "12", porque);
        if (requisicao != null) troca("requisicoes/" + requisicao + "/estado", "APROVADA", porque);
    }

    /** Passo a passo, os valores que aqui são outros. */
    private void trocar(String nome, JsonNode passo, JsonNode deles) {
        trocas.entrySet().removeIf(t -> !gespro.getOrDefault(t.getKey(), NADA).equals(t.getValue().noGespro()));
        var req = "requisicoes/REQ/2026/";
        var pc = "pedidos/PC/2026/";
        switch (nome) {
            case "cancelar uma aprovada", "cancelar apaga as observações" -> motivo("requisicoes", "motivoFim", "", passo, deles);
            case "cancelar a cotação" -> motivo("cotacoes", "motivoFim", "Cancelada: ", passo, deles);
            case "cancelar o pedido: a requisição fica convertida" -> motivo("pedidos", "motivoFecho", "Cancelado: ", passo, deles);
            // O gespro só cria o nível seguinte quando lá chega.
            case "submeter: começa no nível 1" -> List.of("2 Director", "2 Financeiro").forEach(a -> pendente(req + "000003", a, FOTOGRAFIA));
            case "submeter a dos dois níveis" -> List.of("2 Director", "2 Financeiro").forEach(a -> pendente(req + "000006", a, FOTOGRAFIA));
            case "submeter a dos níveis 1 e 3" -> List.of("3 Director", "3 Financeiro").forEach(a -> pendente(req + "000013", a, FOTOGRAFIA));
            case "converter, com preços cotados diferentes dos estimados" -> trocas(pc + "000002/", CONVERSAO, "subtotal 1800.00", "iva 288.00", "total 2088.00", "linhas/0/precoUnitario 90.00", "linhas/0/subtotal 2088.00");
            case "converter, com quantidades cotadas diferentes das pedidas" -> trocas(pc + "000009/", CONVERSAO, "subtotal 739.98", "iva 86.40", "total 826.38", "linhas/0/quantidade 6.0000", "linhas/0/precoUnitario 90.00",
                "linhas/0/subtotal 626.40", "linhas/1/quantidade 6.0000", "linhas/1/precoUnitario 33.33", "linhas/1/subtotal 199.98");
            case "documento isento: uma partida a zero" -> {
                trocas("contasPagar/CP/2026/000013/", ISENTO, "baseIva null", "valorIva null");
                naoHa("lancamentos/CP 2026-05 000014/partidas/2/", ISENTO);
                trocas("lancamentos/CP 2026-05 000014/partidas/1/", ISENTO, "conta 421", "tipo CREDITO", "valor 200.00");
            }
            case "o nível 1 decide outra vez" -> {
                pendente(req + "000006", "1 Chefe B", NIVEL_CORRENTE);
                naoHa("000006/aprovacoes/2 Director repetida/", NIVEL_CORRENTE);
                naoHa("000006/aprovacoes/2 Financeiro repetida/", NIVEL_CORRENTE);
            }
            case "o Director aprova" -> naoHa("000006/aprovacoes/2 Director repetida/", NIVEL_CORRENTE);
            case "o Financeiro aprova e não chega" -> troca(req + "000006/estado", "APROVADA", NIVEL_CORRENTE);
            // Somado aqui à medida; lá só ao fechar.
            case "numerário com o caixa aberto" -> troca("caixas/CXS/2026/000001/totalSaidas", "300.00", SAIDAS_DO_CAIXA_ABERTO);
            case "cancelar em aprovação" -> trocas(req + "000007/", CANCELAR_EM_APROVACAO, "estado CANCELADA", "motivoFim Obra suspensa");
            case "Q6: adjudicar" -> trocas("cotacoes/RFQ/2026/000007/", COTACAO_INCOMPLETA, "estado RESPONDIDA", "vencedor null");
            case "o total não é a soma das linhas" -> troca(req + "000012/total", "30.04", TOTAL_DA_REQUISICAO);
            case "o nível 3 é saltado" -> troca(req + "000013/estado", "EM_APROVACAO", NIVEL_SALTADO);
            case "enviar não pede aprovação" -> pendente(pc + "000008", "1 Director", PEDIDO_POR_APROVAR);
            case "confirmar sem aprovação" -> troca(pc + "000008/estado", "ENVIADO", PEDIDO_POR_APROVAR);
            case "adjudicar cinco dias depois da validade" -> trocas("cotacoes/RFQ/2026/000004/", COTACAO_VENCIDA, "estado RESPONDIDA", "vencedor null");
            case "base e IVA que não somam o total, sem tipo" -> {
                naoHa("contasPagar/CP/2026/000016/", IVA_SEM_DOCUMENTO);
                naoHa("lancamentos/CP 2026-07 000001/", IVA_SEM_DOCUMENTO);
                troca("series/CP/2026", "16", IVA_SEM_DOCUMENTO);
            }
            case "converter com uma linha sem preço do vencedor" -> semPedido("PC/2026/000012", "REQ/2026/000011", COTACAO_INCOMPLETA);
            case "converter a mesma cotação com outra requisição" -> semPedido("PC/2026/000013", "REQ/2026/000010", UMA_CONVERSAO);
            case "desconto maior do que a linha" -> semPedido("PC/2026/000014", null, DESCONTO);
            case "preço com três casas" -> semPedido("PC/2026/000015", null, CASAS);
            case "pedido a um fornecedor que não existe: o número perde-se" -> troca("series/PC/2026", "12", NUMERO_PERDIDO);
            case "dois armazéns na mesma recepção" -> {
                trocas(pc + "000011/", UM_ARMAZEM, "estado EM_TRANSITO", "linhas/0/recebida 0.0000");
                naoHa("PC/2026/000011 recepção 1", UM_ARMAZEM);
                naoHa("contasPagar/CP/2026/000017/", UM_ARMAZEM);
                naoHa("lancamentos/CP 2026-07 000002/", UM_ARMAZEM);
                troca("series/CP/2026", "16", UM_ARMAZEM);
                troca("saldos/A em L1", "20.25", UM_ARMAZEM);
                troca("saldos/A em L2", NADA, UM_ARMAZEM);
            }
            default -> { }
        }
    }

    private void trocas(String documento, Diferenca porque, String... camposEValores) {
        for (var c : camposEValores) troca(documento + c.substring(0, c.indexOf(' ')), c.substring(c.indexOf(' ') + 1), porque);
    }

    /** O gespro escreve o motivo por cima das observações. */
    private void motivo(String tabela, String campo, String prefixo, JsonNode passo, JsonNode deles) {
        var documento = tabela + "/" + texto(deles.get(tabela).get(0), "numero") + "/";
        assertThat(gespro).containsEntry(documento + "observacoes", prefixo + texto(passo, "motivo"));
        troca(documento + "observacoes", devido.get(documento + "observacoes"), MOTIVO_A_PARTE);
        troca(documento + campo, texto(passo, "motivo"), MOTIVO_A_PARTE);
    }

    /** As trocas de cada passo, e por cima as que valem para todos os documentos. Devolve as diferenças que apareceram agora. */
    private Set<Diferenca> calcularDevido() {
        var d = new TreeMap<>(gespro);
        var agora = new HashMap<String, Map.Entry<String, Diferenca>>();
        trocas.forEach((k, t) -> mudar(d, agora, k, t.aqui(), t.porque()));
        for (var k : gespro.keySet()) {
            var tabela = k.substring(0, k.indexOf('/'));
            var campo = k.substring(k.lastIndexOf('/') + 1);
            if (!d.containsKey(k)) continue;
            var v = d.get(k);
            var documento = k.substring(0, k.lastIndexOf('/') + 1);
            if (v.equals(SEMPRE.get(tabela + " " + campo))) d.remove(k);
            if (tabela.equals("contasPagar") && campo.equals("dataVencimento") && !d.get(documento + "recepcao").equals(NULO))
                mudar(d, agora, k, instante(Instant.parse(d.get(documento + "dataEmissao")).plus(Duration.ofDays(cenario.get("fornecedores").get(d.get(documento + "fornecedor")).get("diasPagamento").asInt()))), VENCIMENTO);
            if (tabela.equals("contasPagar") && campo.equals("contaGasto") && !d.get(documento + "recepcao").equals(NULO)) mudar(d, agora, k, "211", CONTA_DEBITADA);
            if (tabela.equals("lancamentos") && campo.equals("conta") && v.startsWith("4432")) mudar(d, agora, k, "44311", IVA_EM_44311);
            if (tabela.equals("lancamentos") && campo.equals("documentoTipo") && v.equals("Pagamento")) mudar(d, agora, k, "PagamentoFornecedor", PAGAMENTO_FORNECEDOR);
            if (tabela.equals("lancamentos") && campo.equals("historico") && k.contains("/partidas/")) {
                // O do lançamento; num estorno, o do lançamento que se estorna.
                var lancamento = k.substring(0, k.indexOf("/partidas/"));
                var original = gespro.get(lancamento + "/estorna");
                mudar(d, agora, k, gespro.get((original.equals(NULO) ? lancamento : "lancamentos/" + original) + "/historico"), HISTORICO);
            }
            // O motivo está também na conta, e aqui só lá: compara-se em motivoCancelamento.
            if (tabela.equals("lancamentos") && campo.equals("observacoes") && v.equals("Cancelamento " + gespro.get("lancamentos/" + gespro.get(documento + "estorna") + "/documento") + ": Factura trocada")) mudar(d, agora, k, NADA, MOTIVO_DO_ESTORNO);
            if (tabela.equals("requisicoes") && campo.equals("estado") && v.equals("REJEITADA") && k.indexOf("/aprovacoes/") < 0)
                mudar(d, agora, documento + "motivoFim", gespro.entrySet().stream().filter(a -> a.getKey().startsWith(documento + "aprovacoes/") && a.getValue().equals("REJEITADO"))
                    .map(a -> gespro.get(a.getKey().replaceAll("estado$", "observacoes"))).findFirst().orElseThrow(), MOTIVO_A_PARTE);
        }
        for (var k : gespro.keySet()) if (k.startsWith("contasPagar/") && k.endsWith("/numero") && d.containsKey(k)) {
            var c = k.substring(0, k.lastIndexOf('/') + 1);
            // Os dias de Maputo, e mesmo paga em parte.
            if (List.of("ABERTA", "PARCIALMENTE_PAGA").contains(d.get(c + "estado")) && Maputo.dia(Instant.parse(d.get(c + "dataVencimento"))).isBefore(Maputo.dia(relogio.agora))) mudar(d, agora, c + "estado", "VENCIDA", CONTA_VENCIDA);
            var porTaxa = switch (d.get(c + "numero")) {
                // 3/10 de 950,00 a 16% e 33,33 isento.
                case "CP/2026/000001" -> "0.16 285.00 45.60; 0 33.33 0.00";
                // 4/10 de 950,00 e o transporte, 500,00, a 16%; 66,66 isento.
                case "CP/2026/000003" -> "0.16 880.00 140.80; 0 66.66 0.00";
                default -> gespro.get(c + "taxaIva").equals(NULO) ? "" : curto(gespro.get(c + "taxaIva")) + " " + gespro.get(c + "baseIva") + " " + gespro.get(c + "valorIva");
            };
            if (!porTaxa.isEmpty()) mudar(d, agora, c + "ivaPorTaxa", porTaxa, IVA_POR_TAXA);
        }
        var novas = EnumSet.noneOf(Diferenca.class);
        agora.forEach((k, m) -> {
            if (!m.equals(marcas.get(k))) novas.add(m.getValue());
        });
        marcas = agora;
        devido = d;
        return novas;
    }

    private static void mudar(Map<String, String> d, Map<String, Map.Entry<String, Diferenca>> marcas, String caminho, String aqui, Diferenca porque) {
        if (d.getOrDefault(caminho, NADA).equals(aqui)) return;
        if (aqui.equals(NADA)) d.remove(caminho);
        else d.put(caminho, aqui);
        marcas.put(caminho, entry(aqui, porque));
    }

    private void comparar(String nome, Map<String, String> aqui) {
        var todos = new HashSet<>(aqui.keySet());
        todos.addAll(devido.keySet());
        todos.stream().sorted().forEach(k -> {
            var a = aqui.getOrDefault(k, NADA);
            var d = devido.getOrDefault(k, NADA);
            // Diz-se no passo em que aparece, e não em todos os que vêm depois.
            if (a.equals(d) || !jaDitas.add(k + d + a)) return;
            porExplicar.add(String.join(" | ", nome, k, gespro.getOrDefault(k, NADA) + (d.equals(gespro.getOrDefault(k, NADA)) ? "" : ", que aqui seria " + d), a));
        });
    }

    // ─── O que está aqui, na forma do retrato do gespro ──────────────────────

    /** O que se leu pela API na última vez, e o que estava na base nesse momento. */
    private final Map<String, Map.Entry<String, List<Map<String, Object>>>> lidos = new HashMap<>();

    private Map<String, String> aqui() {
        var base = retrato();
        var tudo = new LinkedHashMap<String, List<Map<String, Object>>>();
        tudo.put("circuitos", ler(base, "circuitos", List.of("circuito_"), () -> feito(200, pedir("GET", "/compras/circuitos", admin, null)).corpo().valueStream().map(this::circuitoDaqui).toList()));
        tudo.put("requisicoes", ler(base, "requisicoes", List.of("requisicao_", "aprovacao_"), () -> documentos("requisicao_compra", "/compras/requisicoes/").stream().map(this::requisicaoDaqui).toList()));
        tudo.put("cotacoes", ler(base, "cotacoes", List.of("cotacao_"), () -> documentos("cotacao_compra", "/compras/cotacoes/").stream().map(this::cotacaoDaqui).toList()));
        tudo.put("pedidos", ler(base, "pedidos", List.of("pedido_", "recepcao_", "aprovacao_"), () -> documentos("pedido_compra", "/compras/pedidos/").stream().map(this::pedidoDaqui).toList()));
        tudo.put("recepcoes", ler(base, "recepcoes", List.of("pedido_", "recepcao_"), () -> documentos("pedido_compra", "/compras/pedidos/").stream().flatMap(p -> recepcoesDaqui(p).stream()).toList()));
        nomesDosLancamentos();
        // A situação muda com o dia, sem se gravar nada.
        base.put("conta_dia", Maputo.dia(relogio.agora).toString());
        tudo.put("contasPagar", ler(base, "contasPagar", List.of("conta_", "pagamento_"), () -> documentos("conta_pagar", "/contas-a-pagar/").stream().map(this::contaDaqui).toList()));
        tudo.put("pagamentos", ler(base, "pagamentos", List.of("conta_", "pagamento_"), () -> documentos("conta_pagar", "/contas-a-pagar/").stream().flatMap(c -> c.get("pagamentos").valueStream().map(x -> pagamentoDaqui(c, x))).toList()));
        tudo.put("caixas", ler(base, "caixas", List.of("sessao_caixa", "movimento_caixa"), () -> documentos("sessao_caixa", "/caixa/sessoes/").stream().map(this::caixaDaqui).toList()));
        tudo.put("lancamentos", lancamentosDaqui());
        tudo.put("movimentosCaixa", bd.fetch("SELECT m.*, c.numero, u.nome FROM movimento_caixa m JOIN sessao_caixa c ON c.id = m.sessao JOIN utilizador u ON u.id = m.criado_por ORDER BY m.criado_em")
            .map(m -> campos("caixa", m.get("numero"), "tipo", m.get("tipo"), "valor", m.get("valor"), "descricao", m.get("descricao"), "documento", nomeDe(m.get("documento_id")), "autor", m.get("nome"), "data", m.get("criado_em", Instant.class))));
        tudo.put("movimentosStock", bd.fetch("SELECT m.*, p.sku, a.codigo, u.nome FROM movimento_stock m JOIN produto p ON p.id = m.produto JOIN armazem a ON a.id = m.armazem JOIN utilizador u ON u.id = m.criado_por ORDER BY m.criado_em")
            .map(m -> {
                var entra = m.get("tipo", String.class).endsWith("ENTRADA");
                return campos("tipo", m.get("tipo"), "produto", m.get("sku"), "quantidade", casas(m.get("quantidade", BigDecimal.class), 2), "de", entra ? null : m.get("codigo"), "para", entra ? m.get("codigo") : null,
                    "documentoTipo", m.get("documento_tipo"), "documento", nomeDe(m.get("documento_id")), "motivo", m.get("motivo"), "autor", m.get("nome"), "data", m.get("criado_em", Instant.class));
            }));
        var estado = new TreeMap<String, String>();
        tudo.forEach((tabela, linhas) -> linhas.forEach(l -> por(estado, tabela, JsonMapper.shared().valueToTree(l))));
        saldosDaqui().forEach((k, v) -> estado.put("saldos/" + k, v));
        seriesDaqui().forEach((k, v) -> estado.put("series/" + k, v));
        return estado;
    }

    private List<Map<String, Object>> ler(Map<String, String> base, String que, List<String> tabelas, Supplier<List<Map<String, Object>>> pelaApi) {
        var agora = base.entrySet().stream().filter(t -> tabelas.stream().anyMatch(t.getKey()::startsWith)).map(Object::toString).collect(Collectors.joining());
        var antes = lidos.get(que);
        if (antes == null || !antes.getKey().equals(agora)) lidos.put(que, antes = entry(agora, pelaApi.get()));
        return antes.getValue();
    }

    private List<JsonNode> documentos(String tabela, String caminho) {
        return colunas("SELECT id::text FROM " + tabela + " ORDER BY numero").stream().map(id -> {
            var d = feito(200, pedir("GET", caminho + id, admin, null));
            registar(d.texto("numero"), d);
            return d.corpo();
        }).toList();
    }

    private Map<String, Object> circuitoDaqui(JsonNode c) {
        return campos("nome", c.get("nome"), "tipo", c.get("tipo"), "activo", c.get("activo"), "niveis", c.get("niveis").valueStream().map(n -> campos("nivel", n.get("nivel"), "nome", n.get("nome"), "valorMinimo", n.get("minimo"),
            "valorMaximo", n.get("maximo"), "quorum", n.get("quorum"), "aprovadores", n.get("aprovadores").valueStream().map(a -> texto(a, "nome")).sorted().toList())).toList());
    }

    private Map<String, Object> requisicaoDaqui(JsonNode r) {
        var m = campos("numero", r.get("numero"), "estado", r.get("estado"), "data", instante(r, "data"), "solicitante", nomeDe(texto(r, "solicitante")), "solicitanteNome", r.get("solicitanteNome"), "departamento", r.get("departamento"),
            "prioridade", r.get("prioridade"), "justificativa", r.get("justificacao"), "observacoes", r.get("observacoes"), "total", r.get("total"),
            "itens", r.get("linhas").valueStream().map(l -> campos("produto", nomeDe(l.path("produto").asString(null)), "descricao", l.get("descricao"), "quantidade", casas(l, "quantidade", 4), "precoEstimado", l.get("precoEstimado"), "subtotal", l.get("subtotal"))).toList(),
            "aprovacoes", aprovacoes(r));
        if (r.hasNonNull("motivoFim")) m.put("motivoFim", r.get("motivoFim"));
        return m;
    }

    private List<Map<String, Object>> aprovacoes(JsonNode documento) {
        return documento.get("niveis").valueStream().flatMap(n -> n.get("aprovadores").valueStream().map(a -> {
            var decisao = n.get("decisoes").valueStream().filter(x -> x.get("por").equals(a.get("id"))).findFirst().orElse(null);
            return campos("nivel", n.get("nivel"), "aprovador", a.get("nome"), "estado", decisao == null ? "PENDENTE" : decisao.get("aprovada").asBoolean() ? "APROVADO" : "REJEITADO",
                "data", decisao == null ? null : instante(decisao, "em"), "observacoes", decisao == null ? null : decisao.get("observacoes"));
        })).toList();
    }

    private Map<String, Object> cotacaoDaqui(JsonNode c) {
        var descricoes = c.get("linhas").valueStream().collect(Collectors.toMap(l -> l.get("ordem").asInt(), l -> texto(l, "descricao")));
        var m = campos("numero", c.get("numero"), "estado", c.get("estado"), "data", instante(c, "data"), "validade", texto(c, "validaAte") + "T00:00:00Z", "requisicao", c.path("requisicao").get("numero"), "vencedor", nomeDe(c.path("vencedor").asString(null)),
            "observacoes", c.get("observacoes"), "itens", c.get("linhas").valueStream().map(l -> campos("produto", nomeDe(l.path("produto").asString(null)), "descricao", l.get("descricao"), "quantidade", casas(l, "quantidade", 4))).toList(),
            "fornecedores", c.get("convidados").valueStream().map(f -> campos("fornecedor", nomeDe(texto(f, "fornecedor")), "estado", f.hasNonNull("respondidaEm") ? "RESPONDIDA" : "PENDENTE", "respondeuEm", instante(f, "respondidaEm"),
                "valorTotal", f.get("total"), "prazoEntregaDias", f.get("prazoEntregaDias"), "condicoesPagamento", f.get("condicoesPagamento"), "respostas", f.path("linhas").valueStream().map(l -> campos("descricao", descricoes.get(l.get("ordem").asInt()),
                    "precoUnitario", l.get("precoUnitario"), "subtotal", l.get("subtotal"), "prazoEntregaDias", l.get("prazoEntregaDias"), "marca", l.get("marca"))).toList())).toList());
        if (c.hasNonNull("motivoFim")) m.put("motivoFim", c.get("motivoFim"));
        return m;
    }

    private Map<String, Object> pedidoDaqui(JsonNode p) {
        return campos("numero", p.get("numero"), "estado", p.get("estado"), "data", instante(p, "data"), "fornecedor", nomeDe(texto(p, "fornecedor")), "requisicao", p.path("requisicao").get("numero"), "cotacao", p.path("cotacao").get("numero"),
            "subtotal", p.get("subtotal"), "desconto", p.get("desconto"), "iva", p.get("iva"), "total", p.get("total"), "condicoesPagamento", p.get("condicoesPagamento"), "prazoEntregaDias", p.get("prazoEntregaDias"),
            "entregaPrevista", texto(p, "entregaPrevista") + "T00:00:00Z", "enderecoEntrega", p.get("enderecoEntrega"), "observacoes", p.get("observacoes"), "motivoFecho", p.get("motivoFim"),
            "linhas", p.get("linhas").valueStream().map(l -> campos("produto", nomeDe(l.path("produto").asString(null)), "descricao", l.get("descricao"), "quantidade", casas(l, "quantidade", 4), "recebida", casas(l, "recebida", 4),
                "precoUnitario", l.get("precoUnitario"), "desconto", l.get("desconto"), "taxaIva", casas(l, "taxaIva", 6), "subtotal", l.get("total"))).toList(),
            "aprovacoes", aprovacoes(p));
    }

    private List<Map<String, Object>> recepcoesDaqui(JsonNode p) {
        return IntStream.range(0, p.get("recepcoes").size()).mapToObj(i -> {
            var r = p.get("recepcoes").get(i);
            var nome = texto(p, "numero") + " recepção " + (i + 1);
            nomes.put(texto(r, "id"), nome);
            return campos("recepcao", nome, "estado", r.get("comDivergencia").asBoolean() ? "COM_DIVERGENCIA" : "COMPLETO", "data", instante(r, "data"), "guia", r.get("guia"), "responsavel", nomeDe(texto(r, "responsavel")),
                "responsavelNome", r.get("responsavelNome"), "observacoes", r.get("observacoes"), "itens", r.get("linhas").valueStream().map(l -> campos("descricao", p.get("linhas").get(l.get("pedidoLinha").asInt() - 1).get("descricao"),
                    "recebida", casas(l, "recebida", 4), "aceite", casas(l, "aceite", 4), "rejeitada", casas(l, "rejeitada", 4), "motivoRejeicao", l.get("motivoRejeicao"))).toList());
        }).toList();
    }

    private Map<String, Object> contaDaqui(JsonNode c) {
        var recepcao = nomeDe(c.path("recepcao").asString(null));
        var porTaxa = c.get("ivaPorTaxa").valueStream().toList();
        var m = campos("numero", c.get("numero"), "estado", c.get("situacao"), "fornecedor", nomeDe(texto(c, "fornecedor")), "pedido", c.path("pedido").get("numero"), "recepcao", recepcao,
            "descricao", c.get("descricao"), "dataEmissao", instante(c, "emitidaEm"), "dataVencimento", instante(c, "venceEm"), "valorOriginal", c.get("valor"), "valorPago", c.get("pago"), "valorRestante", c.get("emFalta"),
            "contaGasto", c.get("contaDebito"), "nuitFornecedor", c.get("fornecedorNuit"), "numeroDocumento", c.path("documento").get("numero"), "dataDocumento", c.has("documento") ? instante(c.get("documento"), "data") : null,
            "baseIva", c.get("base"), "taxaIva", porTaxa.size() == 1 ? casas(porTaxa.getFirst(), "taxa", 6) : null, "valorIva", c.get("iva"), "tipoAquisicao", c.get("tipoAquisicao"), "observacoes", c.get("observacoes"),
            "motivoCancelamento", c.path("cancelamento").get("motivo"), "lancamento", nomeDe(texto(c, "lancamento")));
        if (!porTaxa.isEmpty()) m.put("ivaPorTaxa", porTaxa.stream().map(l -> String.join(" ", texto(l, "taxa"), texto(l, "base"), texto(l, "iva"))).collect(Collectors.joining("; ")));
        return m;
    }

    private Map<String, Object> pagamentoDaqui(JsonNode conta, JsonNode x) {
        nomes.put(texto(x, "id"), texto(x, "numero"));
        return campos("numero", x.get("numero"), "contaPagar", conta.get("numero"), "data", instante(x, "pagoEm"), "valor", x.get("valor"),
            "forma", MEIOS.entrySet().stream().filter(f -> f.getValue().equals(texto(x, "meio"))).findFirst().orElseThrow().getKey(), "referencia", x.get("referencia"), "observacoes", x.get("observacoes"), "lancamento", nomeDe(texto(x, "lancamento")));
    }

    private Map<String, Object> caixaDaqui(JsonNode c) {
        return campos("numero", c.get("numero"), "responsavel", nomeDe(texto(c, "responsavel")), "estado", c.get("estado"), "fundoInicial", c.get("fundoInicial"), "contado", c.get("contado"), "totalEntradas", c.get("totalEntradas"),
            "totalSaidas", c.get("totalSaidas"), "diferenca", c.get("diferenca"));
    }

    private void nomesDosLancamentos() {
        bd.fetch("SELECT id::text, concat_ws(' ', diario, periodo, lpad(numero::text, 6, '0')) FROM lancamento").forEach(l -> nomes.put(l.get(0, String.class), l.get(1, String.class)));
    }

    /** O tipo e o estado não se gravam: um estorno é o lançamento cujo documento é outro lançamento. */
    private List<Map<String, Object>> lancamentosDaqui() {
        var partidas = bd.fetch("SELECT * FROM partida ORDER BY ordem").intoGroups(p -> p.get("lancamento").toString(), p -> campos("conta", p.get("conta"), "tipo", p.get("lado"), "valor", p.get("valor"), "historico", p.get("historico")));
        return bd.fetch("SELECT l.*, EXISTS (SELECT FROM lancamento e WHERE e.documento_tipo = 'Lancamento' AND e.documento_id = l.id) AS estornado FROM lancamento l ORDER BY periodo, diario, numero").map(l -> {
            var estorno = l.get("documento_tipo").equals("Lancamento");
            return campos("lancamento", nomeDe(l.get("id")), "diario", l.get("diario"), "numero", "%06d".formatted(l.get("numero", Integer.class)), "periodo", l.get("periodo"), "data", l.get("data", Instant.class),
                "tipo", estorno ? "ESTORNO" : "AUTOMATICO", "estado", l.get("estornado", Boolean.class) ? "ESTORNADO" : "LANCADO", "origem", l.get("origem"), "documentoTipo", l.get("documento_tipo"), "documento", nomeDe(l.get("documento_id")),
                "estorna", estorno ? nomeDe(l.get("documento_id")) : null, "historico", l.get("historico"), "valorTotal", l.get("valor_total"), "partidas", partidas.get(l.get("id").toString()));
        });
    }

    private Map<String, String> saldosDaqui() {
        return new TreeMap<>(bd.fetch("SELECT p.sku || ' em ' || a.codigo, s.saldo FROM saldo_stock s JOIN produto p ON p.id = s.produto JOIN armazem a ON a.id = s.armazem")
            .intoMap(r -> r.get(0, String.class), r -> casas(r.get(1, BigDecimal.class), 2)));
    }

    /** Uma série por estrear é o mesmo que nenhuma: «Série do ano seguinte» em paridade.md. */
    private Map<String, String> seriesDaqui() {
        return new TreeMap<>(bd.fetch("SELECT prefixo || '/' || ano, proximo_numero FROM serie_documento WHERE proximo_numero > 1").intoMap(r -> r.get(0, String.class), r -> r.get(1, String.class)));
    }

    // ─── O fim ───────────────────────────────────────────────────────────────

    private void noFim() {
        var fim = referencia.get("fim");
        assertThat(fim.propertyNames()).containsExactlyInAnyOrder("series", "saldos", "saldosDosMovimentos", "balancetes");
        Map<String, String> somados = new TreeMap<>(bd.fetch("""
            SELECT p.sku || ' em ' || a.codigo, sum(CASE WHEN m.tipo LIKE '%ENTRADA' THEN m.quantidade ELSE -m.quantidade END)
            FROM movimento_stock m JOIN produto p ON p.id = m.produto JOIN armazem a ON a.id = m.armazem GROUP BY 1""").intoMap(r -> r.get(0, String.class), r -> casas(r.get(1, BigDecimal.class), 2)));
        Map.of("series", seriesDaqui(), "saldos", saldosDaqui(), "saldosDosMovimentos", somados).forEach((onde, valores) -> {
            var esperado = new TreeMap<String, String>();
            fim.get(onde).properties().stream().filter(v -> !onde.equals("series") || v.getValue().asInt() > 1).forEach(v -> esperado.put(v.getKey(), v.getValue().asString()));
            // O que o cenário diz que aqui acaba de outra maneira, e mais nada.
            for (var x : cenario.get("diferencasFim")) if (texto(x.get("onde").get(0), null).equals(onde)) {
                var chave = texto(x.get("onde").get(1), null);
                assertThat(esperado).containsEntry(chave, texto(x, "gespro"));
                if (x.get("aqui").isNull()) esperado.remove(chave);
                else esperado.put(chave, texto(x, "aqui"));
            }
            if (!valores.equals(esperado)) porExplicar.add("fim | " + onde + " | " + esperado + " | " + valores);
        });
        assertThat(fim.get("balancetes")).hasSize(3);
        for (var deles : fim.get("balancetes")) {
            var nosso = feito(200, pedir("GET", "/contabilidade/balancete?de=" + texto(deles, "dataInicio") + "&ate=" + texto(deles, "dataFim"), admin, null)).corpo();
            var esperado = contas(deles, "saldoAtual");
            // IVA_EM_44311: o de 44321 e 44323 está todo em 44311.
            for (var conta : List.of("44321", "44323")) {
                var valores = esperado.remove(conta);
                if (valores != null) esperado.merge("44311", valores, (a, b) -> IntStream.range(0, a.size()).mapToObj(i -> i == 0 ? a.get(0) : new BigDecimal(a.get(i)).add(new BigDecimal(b.get(i))).toPlainString()).toList());
            }
            var obtido = contas(nosso, "saldoActual");
            if (!obtido.equals(esperado)) porExplicar.add("fim | balancete desde " + texto(deles, "dataInicio") + " | " + esperado + " | " + obtido);
            for (var t : List.of("totalDebitos", "totalCreditos")) if (!texto(nosso, t).equals(texto(deles, t))) porExplicar.add("fim | " + t + " desde " + texto(deles, "dataInicio") + " | " + texto(deles, t) + " | " + texto(nosso, t));
        }
    }

    /** Nome, saldo anterior, débitos, créditos e saldo de cada conta. */
    private static Map<String, List<String>> contas(JsonNode balancete, String saldo) {
        return balancete.get("contas").valueStream().collect(Collectors.toMap(c -> texto(c, "codigo"), c -> List.of(texto(c, "nome"), texto(c, "saldoAnterior"), texto(c, "debitos"), texto(c, "creditos"), texto(c, saldo)), (a, b) -> a, TreeMap::new));
    }

    // ─── Peças ───────────────────────────────────────────────────────────────

    private void registar(String nome, R criado) {
        ids.put(nome, criado.texto("id"));
        nomes.put(criado.texto("id"), nome);
    }

    /** Um id sem nome sai como está, e não se confunde com nada do gespro. */
    private String nomeDe(Object id) {
        return id == null ? null : nomes.getOrDefault(id.toString(), id.toString());
    }

    /** O que o cenário refere e não existe tem um id que ninguém usa. */
    private String id(JsonNode p, String campo) {
        return ids.getOrDefault(texto(p, campo), INEXISTENTE);
    }

    private int ordem(JsonNode p, String documento, JsonNode linha) {
        return ordens.get(id(p, documento)).get(texto(linha, "descricao"));
    }

    private static String novo() {
        return UUID.randomUUID().toString();
    }

    private static Map<String, Object> campos(Object... nomesEValores) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < nomesEValores.length; i += 2) m.put((String) nomesEValores[i], nomesEValores[i + 1] instanceof Instant x ? instante(x) : nomesEValores[i + 1]);
        return m;
    }

    /** Como a referência o escreve, com os milissegundos. */
    private static String instante(Instant i) {
        assertThat(i.getNano()).as("o cenário não tem milissegundos").isZero();
        return i.toString().replace("Z", ".000Z");
    }

    private static String instante(JsonNode n, String campo) {
        return n.hasNonNull(campo) ? instante(Instant.parse(texto(n, campo))) : null;
    }

    private static String casas(BigDecimal valor, int casas) {
        return valor.setScale(casas).toPlainString(); // falha se perder algarismos
    }

    private static String casas(JsonNode n, String campo, int casas) {
        return casas(new BigDecimal(texto(n, campo)), casas);
    }

    private static String curto(String valor) {
        return new BigDecimal(valor).stripTrailingZeros().toPlainString();
    }

    private static String numero(JsonNode p, String campo) {
        return p.get(campo).decimalValue().toPlainString();
    }

    private static String opcional(JsonNode n, String campo) {
        return n.hasNonNull(campo) ? texto(n, campo) : null;
    }

    private static String texto(JsonNode n, String campo) {
        return (campo == null ? n : n.get(campo)).asString();
    }

    private static JsonNode ler(String nome) {
        try {
            return JsonMapper.shared().readTree(new ClassPathResource("paridade/" + nome + ".json").getContentAsString(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
