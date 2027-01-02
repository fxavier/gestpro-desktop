package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Cada operação ESCRITA, MANUTENCAO ou ENCERRAMENTO do contrato deixa rasto de quem a fez, ou está aqui nas excepções com a razão.
 * Uma operação nova faz falhar este teste até se decidir qual dos dois.
 */
@TestPropertySource(properties = "teste.contexto=auditoria-das-operacoes")
class AuditoriaDasOperacoesTest extends CenarioDaApi {
    private static final String PIN = "739158";
    private static final String STOCK = "O movimento de stock é imutável e diz quem o fez";
    private static final String CAIXA = "O movimento de caixa diz quem o fez, e a sessão quem a abriu";
    private static final String DINHEIRO = "Documento imutável que diz quem o registou";
    private static final String IMPRESSAO = "O registo de impressões só aceita acréscimos e diz quem a pediu, e quem disse o resultado";

    /** Só documentos fiscais e movimentos, que já dizem quem os fez, e o que cada um só pode fazer a si. Configuração e cadastros nunca entram aqui. */
    private static final Map<String, String> EXCEPCOES = Map.ofEntries(
        Map.entry("registarEntradaDeStock", STOCK), Map.entry("registarSaidaDeStock", STOCK), Map.entry("transferirStock", STOCK),
        Map.entry("importarStockInicial", STOCK + "; a importação também"),
        Map.entry("abrirContagem", "A contagem diz quem a abriu"), Map.entry("reconciliarContagem", "A contagem diz quem a reconciliou, e os ajustes são movimentos"),
        Map.entry("abrirCaixa", CAIXA), Map.entry("reforcarCaixa", CAIXA), Map.entry("sangrarCaixa", CAIXA),
        Map.entry("receberFatura", DINHEIRO), Map.entry("receberNotaDeDebito", DINHEIRO), Map.entry("liquidarNotaDeCredito", DINHEIRO),
        Map.entry("imprimirDocumento", IMPRESSAO), Map.entry("imprimirNotaDeCredito", IMPRESSAO), Map.entry("imprimirNotaDeDebito", IMPRESSAO), Map.entry("registarResultado", IMPRESSAO),
        Map.entry("descarregarFatura", IMPRESSAO), Map.entry("descarregarNotaDeCredito", IMPRESSAO), Map.entry("descarregarNotaDeDebito", IMPRESSAO),
        Map.entry("iniciarPeriodoProvisorio", "Fica na auditoria, mas só existe com uma cópia reposta noutro computador: prova-se em PeriodoProvisorioTest"),
        Map.entry("decidirRequisicao", "A decisão diz quem a tomou"), Map.entry("decidirPedidoDeCompra", "A decisão diz quem a tomou"),
        Map.entry("abrirSessaoPos", "A sessão POS diz de que operador é; não muda configuração nem cadastro"),
        Map.entry("fecharSessaoPos", "Só o próprio operador a fecha (SESSAO_POS_DE_OUTRO), e a sessão diz quem é"));

    @TempDir static Path DESTINO;

    @DynamicPropertySource
    static void comDestino(DynamicPropertyRegistry propriedades) {
        propriedades.add("gestpro.copias.destino", DESTINO::toString);
        propriedades.add("gestpro.copias.verificar-cada", () -> "1000h");
    }

    @Autowired DSLContext bd;
    @Autowired EmissorDeTaxas emissorDeTaxas;
    private final Set<String> provadas = new LinkedHashSet<>();
    /** O que nunca pode aparecer na auditoria. */
    private final List<String> segredos = new ArrayList<>(List.of(PALAVRA_PASSE, "outra palavra-passe", PIN));

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("modulos", List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS", "COMPRAS"));
    }

    @Test
    void todasAsEscritasDeixamRastoDeQuemAsFez() {
        // Feito antes de cada teste, pelo cenário.
        assertThat(contar("SELECT count(*) FROM registo_acesso WHERE accao = 'ADMINISTRADOR_CRIADO'")).isPositive();
        provadas.add("criarPrimeiroAdministrador");

        identidade();
        configuracao();
        copias();
        audita("exportarTudo", "exportacao", "EXPORTAR", () -> assertThat(pedirBytes("/exportacao", admin).estado()).isEqualTo(200));
        cadastros();
        armazensEContagens();
        terminais();
        documentos();
        compras();
        periodos();
        series();

        var doContrato = OperacaoDoContrato.todas().stream().filter(o -> !o.porConstruir() && Set.of("ESCRITA", "MANUTENCAO", "ENCERRAMENTO").contains(o.classe())).map(OperacaoDoContrato::id).toList();
        assertThat(doContrato).as("Operação sem rasto provado: grave-a na auditoria e prove-a aqui; só documentos fiscais e movimentos vão para EXCEPCOES")
            .allSatisfy(o -> assertThat(provadas.contains(o) || EXCEPCOES.containsKey(o)).as(o).isTrue());
        assertThat(doContrato).as("Excepções ou provas de operações que já não há").containsAll(EXCEPCOES.keySet()).containsAll(provadas);
        assertThat(provadas).doesNotContainAnyElementsOf(EXCEPCOES.keySet());

        var auditado = String.join("\n", bd.fetch("SELECT concat(antes::text, depois::text, entidade_id) FROM registo_auditoria").getValues(0, String.class));
        assertThat(auditado).doesNotContain(segredos.toArray(String[]::new));
    }

    private void identidade() {
        var segredo = PostosDeTeste.principal(dados);
        var quemSou = bd.fetchOne("SELECT id::text FROM utilizador WHERE nome_utilizador = 'admin'").get(0, String.class);
        acesso("entrar", "ENTRADA", quemSou, () -> admin = entrar("admin"));
        var nome = "u" + unico();
        var id = new String[1];
        audita("criarUtilizador", "utilizador", "CRIAR", () -> id[0] = feito(201, pedir("POST", "/utilizadores", admin,
            Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR")))).texto("id"));
        audita("desactivarUtilizador", "utilizador", "DESACTIVAR", () -> feito(204, pedir("DELETE", "/utilizadores/" + id[0] + "/activacao", admin, null)));
        audita("activarUtilizador", "utilizador", "ACTIVAR", () -> feito(204, pedir("PUT", "/utilizadores/" + id[0] + "/activacao", admin, null)));
        var operador = new String[] {entrar(nome)};
        acesso("definirPin", "PIN_DEFINIDO", id[0], () -> feito(204, pedir("PUT", "/sessao/pin", operador[0], Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN))));
        var entrou = operador[0];
        acesso("entrarComPin", "ENTRADA_POR_PIN", id[0], () -> operador[0] = feito(201, pedir("POST", "/sessao/pin", operador[0], Map.of("utilizador", id[0], "pin", PIN))).texto("testemunho"));
        PostosDeTeste.abriu(operador[0], PostosDeTeste.da(entrou, dados));
        acesso("apagarPin", "PIN_APAGADO", quemSou, () -> feito(204, pedir("DELETE", "/utilizadores/" + id[0] + "/pin", admin, null)));
        var outro = entrar(nome);
        acesso("mudarPalavraPasse", "PALAVRA_PASSE_MUDADA", id[0], () -> feito(204, pedir("PUT", "/sessao/palavra-passe", outro, Map.of("actual", PALAVRA_PASSE, "nova", "outra palavra-passe"))));
        acesso("sair", "SAIDA", id[0], () -> feito(204, pedir("DELETE", "/sessao", outro, null)));
        acesso("gerarCodigoDeRecuperacao", "CODIGO_RECUPERACAO_GERADO", quemSou, () -> {
            var codigo = feito(201, pedir("POST", "/recuperacao/codigo", admin, Map.of("palavraPasse", PALAVRA_PASSE))).texto("codigoRecuperacao");
            RECUPERACAO.put(dados, codigo);
            segredos.add(codigo);
        });
        acesso("recuperarAdministrador", "ACESSO_RECUPERADO", null, () -> {
            feito(200, recuperar(segredo, codigoDeRecuperacao()));
            segredos.add(codigoDeRecuperacao());
        });
        admin = entrar("admin");

        var codigo = new String[1];
        audita("gerarCodigoDeEmparelhamento", "codigo_emparelhamento", "GERAR", () -> codigo[0] = codigoDeEmparelhamento(admin));
        var posto = new String[1];
        var novo = PostosDeTeste.novoSegredo();
        audita("emparelharPosto", "posto", "EMPARELHAR", () -> posto[0] = feito(201, pedirDe(novo, "POST", "/postos", null, Map.of("codigo", codigo[0], "nome", "Armazém de trás"))).texto("id"));
        segredos.add(codigo[0]);
        segredos.add(novo);
        audita("desactivarPosto", "posto", "DESACTIVAR", () -> feito(204, pedir("DELETE", "/postos/" + posto[0] + "/activacao", admin, null)));
    }

    private void configuracao() {
        audita("preencherEmpresa", "empresa", "ALTERAR", () -> feito(200, pedir("PUT", "/empresa", admin,
            Map.of("endereco", "Av. " + unico(), "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL"))));
        audita("desligarModulo", "modulo_desligado", "DESLIGAR", () -> feito(204, pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null)));
        audita("ligarModulo", "modulo_desligado", "LIGAR", () -> feito(204, pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null)));
        audita("importarLicenca", "licenca_revisao", "IMPORTAR", () -> feito(200, pedir("PUT", "/licenca", admin,
            Map.of("ficheiro", emissor.licenca(instalacao, 2, relogio.inicio, relogio.inicio.plusSeconds(200 * 86_400), this::alterarLicenca)))));
        audita("importarDesbloqueio", "relogio", "DESBLOQUEAR", () -> feito(204, pedir("PUT", "/licenca/desbloqueio", admin,
            Map.of("ficheiro", emissor.desbloqueio(instalacao, relogio.agora)))));
        audita("importarTaxas", "pacote_taxas", "IMPORTAR", () -> feito(200, pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(1, EmissorDeTaxas.tabela(null))))));
    }

    /** Uma cópia a sério: sem ela não há contra o que experimentar o código. */
    private void copias() {
        try {
            Files.writeString(DESTINO.resolve("gestpro-destino.txt"), instalacao.id());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        segredos.add(DESTINO.getFileName().toString());
        audita("escolherChaveDoFornecedor", "copia_config", "CRIAR", () -> feito(204, pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", false))));
        audita("copiarAgora", "copia", "PEDIR", () -> feito(202, pedir("POST", "/copias", admin, null)));
        var fim = System.nanoTime() + 60_000_000_000L;
        while (pedir("GET", "/copias", admin, null).corpo().get("emCurso").asBoolean() && System.nanoTime() < fim) Thread.onSpinWait();
        var estado = pedir("GET", "/copias", admin, null).corpo();
        assertThat(estado.has("ultimaCopia")).as("%s", estado).isTrue();
        audita("confirmarCodigo", "chave_das_copias", "EXPERIMENTAR_CODIGO", () -> assertThat(feito(200, pedir("POST", "/recuperacao/codigo/confirmacao", admin,
            Map.of("codigoRecuperacao", codigoDeRecuperacao()))).corpo().get("abre").asBoolean()).isTrue());
    }

    private void cadastros() {
        var cliente = Map.<String, Object>of("nome", "Cliente " + unico(), "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
        ficha("Cliente", "cliente", "/clientes", cliente, com(cliente, "limiteCredito", "500"));
        var fornecedor = Map.<String, Object>of("codigo", "F" + unico(), "nome", "Fornecedor", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
        ficha("Fornecedor", "fornecedor", "/fornecedores", fornecedor, com(fornecedor, "nome", "Outro nome"));
        var produto = Map.<String, Object>of("sku", "P" + unico(), "nome", "Arroz", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL");
        ficha("Produto", "produto", "/produtos", produto, com(produto, "precoVenda", "120"));
        var categoria = ficha("Categoria", "categoria_produto", "/categorias", Map.of("nome", "Cat " + unico()), Map.of("nome", "Cat " + unico()));
        audita("definirContaDeVendas", "categoria_produto", "ALTERAR", () -> feito(200, pedir("PUT", "/categorias/" + categoria + "/conta-vendas", admin, Map.of("conta", "712"))));
        var banco = Map.<String, Object>of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121");
        ficha("ContaBancaria", "conta_bancaria", "/contas-bancarias", banco, com(banco, "nome", "Banco " + unico()));

        audita("importarProdutos", "produto", "CRIAR", () -> importar("/produtos", "codigo;nome;unidade;preco;iva\nIMP-1;Importado;un;10;normal\n"));
        audita("importarClientes", "cliente", "CRIAR", () -> importar("/clientes", "nome;tipo;nuit\nImportado;singular;" + unico() + "\n"));
        audita("importarFornecedores", "fornecedor", "CRIAR", () -> importar("/fornecedores", "codigo;nome;tipo;nuit\nIMP-F;Importado;empresa;" + unico() + "\n"));
    }

    private void importar(String recurso, String csv) {
        var r = feito(200, pedir("POST", recurso + "/importacao", admin, Map.of("nomeFicheiro", "a.csv",
            "conteudo", Base64.getEncoder().encodeToString(csv.getBytes(StandardCharsets.UTF_8)), "simular", false)));
        assertThat(r.corpo().get("erros")).as("%s", r.corpo()).isEmpty();
    }

    private String ficha(String operacao, String entidade, String caminho, Map<String, Object> dados, Map<String, Object> mudados) {
        var id = new String[1];
        audita("criar" + operacao, entidade, "CRIAR", () -> id[0] = feito(201, pedir("POST", caminho, admin, dados)).texto("id"));
        audita("alterar" + operacao, entidade, "ALTERAR", () -> feito(200, pedir("PUT", caminho + "/" + id[0], admin, mudados)));
        audita("desactivar" + operacao, entidade, "DESACTIVAR", () -> feito(204, pedir("DELETE", caminho + "/" + id[0] + "/activacao", admin, null)));
        audita("activar" + operacao, entidade, "ACTIVAR", () -> feito(204, pedir("PUT", caminho + "/" + id[0] + "/activacao", admin, null)));
        return id[0];
    }

    private void armazensEContagens() {
        var dados = Map.<String, Object>of("codigo", "A" + unico(), "nome", "Loja");
        var armazem = ficha("Armazem", "armazem", "/armazens", dados, com(dados, "nome", "Loja da baixa"));
        var produto = feito(201, pedir("POST", "/produtos", admin, Map.of("sku", "P" + unico(), "nome", "Feijão", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL"))).texto("id");
        feito(201, pedir("POST", "/stock/entradas", admin, Map.of("id", UUID.randomUUID(), "produto", produto, "armazem", armazem, "quantidade", "10", "razao", "Manual")));
        var contagem = feito(201, pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false))).texto("id");
        var item = "/contagens/" + contagem + "/itens/" + produto;
        audita("contarItem", "contagem_stock_item", "CONTAR", () -> feito(200, pedir("PUT", item, admin, Map.of("id", UUID.randomUUID(), "quantidade", "9"))));
        audita("justificarItem", "contagem_stock_item", "JUSTIFICAR", () -> feito(200, pedir("PUT", item + "/justificacao", admin, Map.of("justificacao", "Uma unidade partida"))));
        feito(200, pedir("POST", "/contagens/" + contagem + "/reconciliacao", admin, null));
        audita("concluirContagem", "contagem_stock", "CONCLUIR", () -> feito(200, pedir("POST", "/contagens/" + contagem + "/conclusao", admin, null)));
        var outra = feito(201, pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false))).texto("id");
        audita("cancelarContagem", "contagem_stock", "CANCELAR", () -> feito(200, pedir("POST", "/contagens/" + outra + "/cancelamento", admin, Map.of("motivo", "Aberta por engano"))));
        assertThat(contar("SELECT count(*) FROM registo_auditoria WHERE entidade_id = ? AND depois ->> 'motivo' = 'Aberta por engano'", outra)).isOne();
    }

    private void terminais() {
        var dados = Map.<String, Object>of("codigo", "T" + unico(), "nome", "Balcão");
        var terminal = ficha("Terminal", "terminal_pos", "/terminais-pos", dados, com(dados, "nome", "Balcão 2"));
        var armazem = feito(201, pedir("POST", "/armazens", admin, Map.of("codigo", "A" + unico(), "nome", "Loja"))).texto("id");
        audita("definirArmazemDoTerminal", "terminal_armazem", "DEFINIR", () -> feito(204, pedir("PUT", "/pos/terminais/" + terminal + "/armazem", admin, Map.of("armazem", armazem))));
        audita("ligarTerminalAoPosto", "terminal_pos", "LIGAR", () -> feito(204, pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(admin)))));
        var caixa = abrirCaixa(terminal);
        audita("fecharCaixa", "sessao_caixa", "FECHAR", () -> feito(200, pedir("POST", "/caixa/sessoes/" + caixa + "/fecho", admin, Map.of("contado", "0"))));
        var segunda = abrirCaixa(terminal);
        audita("cancelarCaixa", "sessao_caixa", "CANCELAR", () -> feito(200, pedir("POST", "/caixa/sessoes/" + segunda + "/cancelamento", admin, Map.of("motivo", "Aberta por engano"))));
    }

    private String abrirCaixa(String terminal) {
        return feito(201, pedir("POST", "/caixa/sessoes", admin, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", "0"))).texto("id");
    }

    private void documentos() {
        var cliente = feito(201, pedir("POST", "/clientes", admin, Map.of("nome", "Devedor", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30))).texto("id");
        var fatura = feito(201, pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", relogio.agora, "dataVencimento", relogio.agora,
            "linhas", List.of(Map.of("descricao", "Serviço", "quantidade", "2", "precoUnitario", "100", "taxaIva", "0.16"))))).texto("id");
        audita("registarFaturaDeContingencia", "fatura", "REGISTAR_CONTINGENCIA", () -> feito(201, pedir("POST", "/faturas/contingencia", admin, Map.of("id", UUID.randomUUID(), "numero", "A/" + unico(), "cliente", cliente,
            "dataEmissao", "2027-01-10", "dataVencimento", "2027-01-10", "total", "116", "linhas", List.of(Map.of("descricao", "Serviço", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16"))))));
        var banco = feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121"))).texto("id");
        var recebimento = feito(201, pedir("POST", "/faturas/" + fatura + "/recebimentos", admin,
            Map.of("id", UUID.randomUUID(), "valor", "10", "recebidoEm", relogio.agora, "meio", "TRANSFERENCIA", "contaBancaria", banco))).texto("id");
        audita("anularRecebimento", "recebimento", "ANULAR", () -> feito(200, pedir("POST", "/recebimentos/" + recebimento + "/anulacao", admin, Map.of("motivo", "Engano no valor"))));
        var credito = feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura, "motivo", "Artigo com defeito", "dataEmissao", relogio.agora,
            "linhas", List.of(Map.of("ordem", 0, "quantidade", "1"))))).texto("id");
        audita("cancelarNotaDeCredito", "nota_credito", "CANCELAR", () -> feito(200, pedir("POST", "/notas-credito/" + credito + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"))));
        var debito = feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Atraso", "dataEmissao", relogio.agora,
            "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16"))))).texto("id");
        audita("cancelarNotaDeDebito", "nota_debito", "CANCELAR", () -> feito(200, pedir("POST", "/notas-debito/" + debito + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"))));
        var fornecedor = feito(201, pedir("POST", "/fornecedores", admin, Map.of("codigo", "F" + unico(), "nome", "Credor", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30))).texto("id");
        var divida = feito(201, pedir("POST", "/contas-a-pagar", admin, Map.of("id", UUID.randomUUID(), "fornecedor", fornecedor, "descricao", "Renda", "valor", "400", "contaDebito", "63232",
            "emitidaEm", relogio.agora, "venceEm", relogio.agora))).texto("id");
        audita("cancelarContaAPagar", "conta_pagar", "CANCELAR", () -> feito(200, pedir("POST", "/contas-a-pagar/" + divida + "/cancelamento", admin, Map.of("motivo", "Registada por engano"))));
    }

    private void compras() {
        var eu = bd.fetchOne("SELECT id::text FROM utilizador WHERE nome_utilizador = 'admin'").get(0, String.class);
        var niveis = List.of(Map.of("nivel", 1, "nome", "Gerência", "minimo", "0", "maximo", "1000", "quorum", "TODOS", "aprovadores", List.of(eu)));
        var id = UUID.randomUUID();
        audita("criarCircuito", "circuito_aprovacao", "CRIAR", () -> feito(201, pedir("POST", "/compras/circuitos", admin, Map.of("id", id, "tipo", "REQUISICAO_COMPRA", "nome", "Requisições", "activo", false, "niveis", niveis))));
        audita("alterarCircuito", "circuito_aprovacao", "ALTERAR", () -> feito(200, pedir("PUT", "/compras/circuitos/" + id, admin, Map.of("nome", "Gerência", "activo", false, "niveis", niveis))));
        audita("activarCircuito", "circuito_aprovacao", "ACTIVAR", () -> feito(200, pedir("POST", "/compras/circuitos/" + id + "/activacao", admin, Map.of("activo", true))));

        var requisicao = UUID.randomUUID();
        Map<String, Object> cabecalho = Map.of("data", relogio.agora.toString(), "departamento", "Loja", "justificacao", "Acabou o papel da loja");
        feito(201, pedir("POST", "/compras/requisicoes", admin, com(cabecalho, "id", requisicao, "linhas", List.of(Map.of("descricao", "Papel", "unidadeMedida", "resma", "quantidade", "1", "precoEstimado", "1")))));
        audita("alterarRequisicao", "requisicao_compra", "ALTERAR", () -> feito(200, pedir("PUT", "/compras/requisicoes/" + requisicao, admin, com(cabecalho, "departamento", "Armazém"))));
        audita("submeterRequisicao", "requisicao_compra", "SUBMETER", () -> feito(200, pedir("POST", "/compras/requisicoes/" + requisicao + "/submissao", admin, null)));
        audita("cancelarRequisicao", "requisicao_compra", "CANCELAR", () -> feito(200, pedir("POST", "/compras/requisicoes/" + requisicao + "/cancelamento", admin, Map.of("motivo", "Já há papel"))));

        var fornecedor = feito(201, pedir("POST", "/fornecedores", admin, Map.of("codigo", "F" + unico(), "nome", "Papelaria", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30))).texto("id");
        var cotacoes = new String[2];
        for (int i = 0; i < 2; i++) cotacoes[i] = "/compras/cotacoes/" + feito(201, pedir("POST", "/compras/cotacoes", admin, Map.of("id", UUID.randomUUID(), "validaAte", "2100-01-01", "fornecedores", List.of(fornecedor),
            "linhas", List.of(Map.of("descricao", "Papel", "unidadeMedida", "resma", "quantidade", "1"))))).texto("id");
        audita("enviarCotacao", "cotacao_compra", "ENVIAR", () -> feito(200, pedir("POST", cotacoes[0] + "/envio", admin, null)));
        audita("registarRespostaDaCotacao", "cotacao_compra", "RESPONDER", () -> feito(200, pedir("PUT", cotacoes[0] + "/respostas/" + fornecedor, admin,
            Map.of("prazoEntregaDias", 7, "linhas", List.of(Map.of("ordem", 1, "precoUnitario", "1"))))));
        audita("adjudicarCotacao", "cotacao_compra", "ADJUDICAR", () -> feito(200, pedir("POST", cotacoes[0] + "/adjudicacao", admin, Map.of("fornecedor", fornecedor))));
        audita("cancelarCotacao", "cotacao_compra", "CANCELAR", () -> feito(200, pedir("POST", cotacoes[1] + "/cancelamento", admin, Map.of("motivo", "Engano"))));

        Map<String, Object> entrega = Map.of("condicoesPagamento", "30 dias", "prazoEntregaDias", 7, "entregaPrevista", "2100-01-01", "enderecoEntrega", "Loja");
        var pedidos = new String[2];
        for (int i = 0; i < 2; i++) pedidos[i] = "/compras/pedidos/" + feito(201, pedir("POST", "/compras/pedidos", admin, com(entrega, "id", UUID.randomUUID(), "fornecedor", fornecedor, "data", relogio.agora,
            "linhas", List.of(Map.of("descricao", "Papel", "unidadeMedida", "resma", "quantidade", "2", "precoUnitario", "1", "taxaIva", "0.16"))))).texto("id");
        audita("alterarPedidoDeCompra", "pedido_compra", "ALTERAR", () -> feito(200, pedir("PUT", pedidos[0], admin, com(entrega, "enderecoEntrega", "Armazém"))));
        audita("enviarPedidoDeCompra", "pedido_compra", "ENVIAR", () -> feito(200, pedir("POST", pedidos[0] + "/envio", admin, null)));
        audita("confirmarPedidoDeCompra", "pedido_compra", "CONFIRMAR", () -> feito(200, pedir("POST", pedidos[0] + "/confirmacao", admin, null)));
        audita("porPedidoDeCompraEmTransito", "pedido_compra", "POR_EM_TRANSITO", () -> feito(200, pedir("POST", pedidos[0] + "/transito", admin, null)));
        feito(201, pedir("POST", pedidos[0] + "/recepcoes", admin, Map.of("id", UUID.randomUUID(), "data", relogio.agora, "linhas", List.of(Map.of("pedidoLinha", 1, "recebida", "1", "aceite", "1", "rejeitada", "0")))));
        audita("fecharPedidoDeCompraEmFalta", "pedido_compra", "FECHAR_EM_FALTA", () -> feito(200, pedir("POST", pedidos[0] + "/fecho-em-falta", admin, Map.of("motivo", "Já não há"))));
        audita("cancelarPedidoDeCompra", "pedido_compra", "CANCELAR", () -> feito(200, pedir("POST", pedidos[1] + "/cancelamento", admin, Map.of("motivo", "Engano"))));
    }

    /** Dezembro não teve movimento: apura-se na mesma, a zero. */
    private void periodos() {
        var mes = "/contabilidade/periodos/2026-12";
        var motivo = Map.of("motivo", "Um engano no apuramento");
        audita("apurarIva", "apuramento_iva", "APURAR", () -> feito(201, pedir("POST", mes + "/iva", admin, null)));
        audita("estornarApuramentoDoIva", "apuramento_iva", "ESTORNAR", () -> feito(200, pedir("POST", mes + "/iva/estorno", admin, motivo)));
        feito(201, pedir("POST", mes + "/iva", admin, null));
        feito(200, pedir("GET", "/faturas/integridade", admin, null));
        audita("fecharPeriodo", "fecho_periodo", "FECHAR", () -> feito(201, pedir("POST", mes + "/fecho", admin, Map.of("id", UUID.randomUUID()))));
        audita("reabrirPeriodo", "fecho_periodo", "REABRIR", () -> feito(200, pedir("POST", mes + "/reabertura", admin, motivo)));
        var apuramento = feito(200, pedir("GET", mes, admin, null)).corpo().get("apuramento").get("id").asString();
        audita("declararIva", "apuramento_iva", "DECLARAR", () -> feito(200, pedir("POST", mes + "/iva/declaracao", admin, Map.of("apuramento", apuramento, "entregueEm", "2027-01-10", "referencia", "AT-1"))));
    }

    /** No fim: sem o ficheiro do registo, só encerrando as séries. */
    private void series() {
        ficheiros.apagar("series/registo.json");
        audita("decidirSeries", "serie_documento", "ENCERRAR", () -> feito(204, pedir("POST", "/series/decisao", admin, Map.of("decisao", "ENCERRAR"))));
    }

    private R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    private int contar(String sql, Object... valores) {
        return bd.fetchOne(sql, valores).get(0, Integer.class);
    }

    /** Uma linha nova na auditoria, desta entidade e operação, com o administrador como autor. */
    private void audita(String operacao, String entidade, String accao, Runnable pedido) {
        var sql = "SELECT count(*) FROM registo_auditoria WHERE entidade = ? AND operacao = ? AND autor = (SELECT id FROM utilizador WHERE nome_utilizador = 'admin')";
        var antes = contar(sql, entidade, accao);
        pedido.run();
        assertThat(contar(sql, entidade, accao)).as("%s na auditoria, como %s %s", operacao, accao, entidade).isGreaterThan(antes);
        provadas.add(operacao);
    }

    /** Uma linha nova no trilho de acessos, com quem o fez. Sem sessão não há autor: conta a conta visada. */
    private void acesso(String operacao, String accao, String autor, Runnable pedido) {
        var sql = "SELECT count(*) FROM registo_acesso WHERE accao = ? AND " + (autor == null ? "utilizador IS NOT NULL AND autor IS NULL" : "autor = '" + UUID.fromString(autor) + "'");
        var antes = contar(sql, accao);
        pedido.run();
        assertThat(contar(sql, accao)).as("%s no trilho de acessos, como %s", operacao, accao).isGreaterThan(antes);
        provadas.add(operacao);
    }
}
