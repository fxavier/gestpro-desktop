package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.importacao.FicheiroExcel;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Numa base só sua: os milhares de clientes mudavam os códigos e as páginas com que os outros testes contam. */
@TestPropertySource(properties = "teste.contexto=importacao")
@ExtendWith(OutputCaptureExtension.class)
class ImportacaoTest extends CenarioDaApi {
    @Autowired DSLContext bd;
    @Autowired ClientesNaBase clientes;
    @Autowired PlatformTransactionManager gestor;

    private R importar(String cadastro, String nome, byte[] conteudo, boolean simular) {
        return pedir("POST", "/" + cadastro + "/importacao", admin, Map.of("nomeFicheiro", nome, "conteudo", Base64.getEncoder().encodeToString(conteudo), "simular", simular));
    }

    private R importar(String cadastro, String csv, boolean simular) {
        return importar(cadastro, "dados.csv", csv.getBytes(StandardCharsets.UTF_8), simular);
    }

    private static void aceite(R r, int linhas, int gravadas) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("erros")).as("%s", r.corpo()).isEmpty();
        assertThat(r.corpo().get("linhas").asInt()).isEqualTo(linhas);
        assertThat(r.corpo().get("gravadas").asInt()).isEqualTo(gravadas);
    }

    /** «linha coluna: mensagem». */
    private static List<String> erros(R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("gravadas").asInt()).isZero();
        return r.corpo().get("erros").valueStream().map(e -> e.get("linha").asInt() + " " + (e.has("coluna") ? e.get("coluna").asString() : "-") + ": " + e.get("mensagem").asString()).toList();
    }

    private static String clientes(String... linhas) {
        return "nome;tipo;nuit;dias de pagamento\n" + String.join("\n", linhas);
    }

    private static String[] clientesCertos(int quantos) {
        return IntStream.range(0, quantos).mapToObj(i -> "Cliente " + i + ";empresa;" + unico() + ";30").toArray(String[]::new);
    }

    private String contagens() {
        return List.of("cliente", "fornecedor", "produto", "categoria_produto", "importacao", "registo_auditoria").stream().map(t -> t + "=" + bd.fetchValue("SELECT count(*) FROM " + t)).collect(Collectors.joining(" "));
    }

    @Test
    void umaLinhaErradaEntreMuitasNaoGravaNadaEVemTodosOsErros() {
        var linhas = clientesCertos(300);
        var certas = linhas.clone();
        linhas[10] = "X;empresa;" + unico() + ";30";
        linhas[150] = "Cliente;estado;123;1.234";
        linhas[299] = ";singular;" + unico() + ";400";
        var antes = contagens();
        for (var simular : List.of(true, false)) {
            var r = importar("clientes", clientes(linhas), simular);
            assertThat(r.corpo().get("linhas").asInt()).isEqualTo(300);
            assertThat(erros(r)).containsExactly(
                "12 nome: Use 2 a 200 caracteres, sem o carácter nulo.",
                "152 tipo: Escolha uma destas: empresa, revendedor, singular.",
                "152 dias de pagamento: Número ambíguo. Escreva-o sem separador de milhares, por exemplo 1234 ou 1234,00.",
                "152 nuit: NUIT inválido: são 9 algarismos, não todos iguais.",
                "301 dias de pagamento: Indique um número inteiro de dias, de 0 a 365.",
                "301 nome: É obrigatório.");
            assertThat(contagens()).isEqualTo(antes);
        }
        aceite(importar("clientes", clientes(certas), false), 300, 300);
    }

    @Test
    void simularDuasVezesEDepoisGravar() {
        var csv = clientes(clientesCertos(3));
        var antes = contagens();
        for (int i = 0; i < 2; i++) aceite(importar("clientes", csv, true), 3, 0);
        assertThat(contagens()).isEqualTo(antes);
        aceite(importar("clientes", csv, false), 3, 3);
        for (var simular : List.of(true, false)) assertThat(importar("clientes", csv, simular).codigo()).isEqualTo(IMPORTACAO_REPETIDA);
    }

    @Test
    void oMesmoFicheiroAoMesmoTempoSoEntraUmaVez() throws Exception {
        var csv = clientes(clientesCertos(50));
        var pedidos = aoMesmoTempo(4, i -> importar("clientes", csv, false));
        assertThat(pedidos).filteredOn(r -> r.estado() == 200).singleElement().satisfies(r -> aceite(r, 50, 50));
        assertThat(pedidos).filteredOn(r -> r.estado() != 200).hasSize(3).extracting(R::codigo).containsOnly(IMPORTACAO_REPETIDA);
    }

    /** Dois ficheiros diferentes com os mesmos NUIT por ordem contrária: um entra, o outro recebe os erros por linha. */
    @Test
    void ficheirosComAsMesmasChavesAoMesmoTempoNaoSeImpedem() throws Exception {
        var linhas = clientesCertos(100);
        var contrarias = Arrays.asList(linhas.clone()).reversed().toArray(String[]::new);
        var pedidos = aoMesmoTempo(2, i -> importar("clientes", clientes(i == 0 ? linhas : contrarias), false));
        assertThat(pedidos).extracting(r -> r.corpo().get("gravadas").asInt()).containsExactlyInAnyOrder(100, 0);
        assertThat(pedidos).extracting(r -> r.corpo().get("erros").size()).containsExactlyInAnyOrder(100, 0);
    }

    @Test
    void asChavesNaoSeRepetemNoFicheiroNemNaBase() {
        var r = pedir("POST", "/fornecedores", admin, FornecedoresTest.fornecedor());
        String a = "F" + unico(), b = "F" + unico(), n = unico(), m = unico();
        assertThat(erros(importar("fornecedores", "codigo;nome;tipo;nuit\n" + String.join("\n",
            a + ";Um;empresa;" + n, a + ";Dois;empresa;" + m, b + ";Três;singular;" + n,
            r.texto("codigo") + ";Quatro;empresa;" + unico(), "F" + unico() + ";Cinco;empresa;" + r.texto("nuit")), false))).containsExactly(
                "3 codigo: Repetido: já está na linha 2.", "4 nuit: Repetido: já está na linha 2.",
                "5 codigo: Já existe um fornecedor com esse código ou NUIT.", "6 nuit: Já existe um fornecedor com esse código ou NUIT.");
        var nuit = unico();
        aceite(importar("clientes", clientes("Ana Sitoe;singular;" + nuit + ";0"), false), 1, 1);
        assertThat(erros(importar("clientes", clientes("Outra Ana;singular;" + nuit + ";0"), false))).containsExactly("2 nuit: Já existe um cliente com esse NUIT.");
    }

    @Test
    void gravaTodosOsCamposComoQuemCriaAMao() {
        var nuit = unico();
        aceite(importar("clientes", "dados.CSV", ("NUIT,Nome,Tipo,E-mail,Telefone,Endereço,Cidade,Dias de Pagamento\n"
            + nuit + ",\"José Tembe, Lda\",Revendedor,j@t.co.mz,84 000,Av. 1,Beira,60\n").getBytes(Charset.forName("windows-1252")), false), 1, 1);
        var cliente = pedir("GET", "/clientes?pesquisa=" + nuit, admin, null).corpo().get("itens").get(0);
        assertThat(cliente.get("codigo").asString()).startsWith("CLI-");
        assertThat(List.of("nome", "tipo", "email", "telefone", "endereco", "cidade", "diasPagamento").stream().map(c -> cliente.get(c).asString()))
            .containsExactly("José Tembe, Lda", "REVENDEDOR", "j@t.co.mz", "84 000", "Av. 1", "Beira", "60");
        var factos = pedir("GET", "/auditoria?entidade=cliente&entidadeId=" + cliente.get("id").asString(), admin, null).corpo().get("itens");
        assertThat(factos).singleElement().satisfies(f -> assertThat(f.get("operacao").asString()).isEqualTo("CRIAR"));

        var codigo = "F" + unico();
        var fornecedor = unico();
        aceite(importar("fornecedores", "f.xlsx", FicheiroExcel.com("<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"C1\" t=\"s\"><v>2</v></c><c r=\"D1\" t=\"s\"><v>3</v></c></row>"
            + "<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>" + codigo + "</t></is></c><c r=\"B2\" t=\"s\"><v>4</v></c><c r=\"C2\" t=\"s\"><v>5</v></c><c r=\"D2\"><v>" + fornecedor + "</v></c></row>",
            "<t>código</t>", "<t>nome</t>", "<t>tipo</t>", "<t>NUIT</t>", "<t>Moagem Sol</t>", "<t>empresa</t>"), false), 1, 1);
        var f = pedir("GET", "/fornecedores?pesquisa=" + codigo, admin, null).corpo().get("itens").get(0);
        assertThat(f.get("nuit").asString()).isEqualTo(fornecedor);
        assertThat(f.get("tipo").asString()).isEqualTo("JURIDICA");
        assertThat(f.get("diasPagamento").asInt()).as("sem coluna, os 30 dias do costume").isEqualTo(30);
    }

    /** A mensagem de cada campo tem de ser a de quem cria à mão: é a mesma regra, e não uma cópia. */
    @Test
    void cadaLinhaCumpreAsRegrasDeQuemCriaAMao() {
        var casos = Map.of("nome", "x", "nuit", "111111111", "email", "sem-arroba", "telefone", "1".repeat(21), "endereco", "x".repeat(201), "cidade", "x".repeat(101));
        for (var caso : casos.entrySet()) {
            var manual = pedir("POST", "/fornecedores", admin, com(FornecedoresTest.fornecedor(), caso.getKey(), caso.getValue())).corpo().get("campos").get(caso.getKey()).asString();
            var linha = com(Map.of("codigo", "F" + unico(), "nome", "Moagem", "nuit", unico(), "email", "", "telefone", "", "endereco", "", "cidade", ""), caso.getKey(), caso.getValue());
            var nomes = List.copyOf(linha.keySet());
            assertThat(erros(importar("fornecedores", String.join(";", nomes) + ";tipo\n" + nomes.stream().map(n -> linha.get(n).toString()).collect(Collectors.joining(";")) + ";empresa", true)))
                .containsExactly("2 " + caso.getKey() + ": " + manual);
        }
        assertThat(erros(importar("fornecedores", "codigo;nome;tipo;nuit\nF1;Moagem;revendedor;" + unico(), true))).containsExactly("2 tipo: Escolha uma destas: empresa, singular.");
    }

    @Test
    void oLimiteDeCreditoImportaSeEVazioNaoHa() {
        String com = unico(), sem = unico();
        var cabecalho = "nome;tipo;nuit;limite de crédito\n";
        assertThat(erros(importar("clientes", cabecalho + "Ana Sitoe;singular;" + com + ";-1\nRui Melo;singular;" + sem + ";10,5055", false)))
            .containsExactly("2 limite de credito: Indique um valor com até 2 casas decimais.", "3 limite de credito: Indique um valor com até 2 casas decimais.");
        aceite(importar("clientes", cabecalho + "Ana Sitoe;singular;" + com + ";5.000,5\nRui Melo;singular;" + sem + ";", false), 2, 2);
        assertThat(pedir("GET", "/clientes?pesquisa=" + com, admin, null).corpo().get("itens").get(0).get("limiteCredito").asString()).isEqualTo("5000.50");
        assertThat(pedir("GET", "/clientes?pesquisa=" + sem, admin, null).corpo().get("itens").get(0).has("limiteCredito")).isFalse();
    }

    /** Alguém cria à mão, sem ainda confirmar, um NUIT que o ficheiro também traz: a base recusa a meio e desfaz-se tudo. */
    @Test
    void umaFalhaAoGravarDesfazTudo() throws Exception {
        String livre = unico(), disputado = unico();
        var csv = clientes("Livre;singular;" + livre + ";0", "Disputado;singular;" + disputado + ";0");
        R importado;
        try (var fio = Executors.newSingleThreadExecutor()) {
            importado = new TransactionTemplate(gestor).execute(t -> {
                clientes.criar(new OperacoesDeClientes.DadosDoCliente("À mão", "FISICA", disputado, null, null, null, null, BigDecimal.ZERO, null), UUID.randomUUID());
                var r = fio.submit(() -> importar("clientes", csv, false));
                await().pollInSameThread().until(() -> r.isDone() || bd.fetchValue("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid))").equals(1L));
                return r;
            }).get();
        }
        assertThat(importado.codigo()).isEqualTo(NUIT_EM_USO);
        assertThat(pedir("GET", "/clientes?pesquisa=" + livre, admin, null).corpo().get("total").asInt()).isZero();
        assertThat(erros(importar("clientes", csv, false))).as("o ficheiro não ficou como importado").containsExactly("3 nuit: Já existe um cliente com esse NUIT.");
    }

    @Test
    void oQueNaoSeLeRecusaSeSemEsgotarAMemoria(CapturedOutput registos) {
        var bom = FicheiroExcel.com("<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>nome</t></is></c></row>");
        var bomba = FicheiroExcel.bomba();
        assertThat(bomba.length).isLessThan(200_000);
        var riso = new StringBuilder("<!DOCTYPE x [<!ENTITY a0 \"Zacarias Segredo\">");
        for (int i = 1; i < 30; i++) riso.append("<!ENTITY a").append(i).append(" \"&a").append(i - 1).append(";&a").append(i - 1).append(";\">");
        var casos = Map.of(
            "bomba.xlsx", bomba,
            "entidades.xlsx", FicheiroExcel.comPrologo(riso + "]>", "&a29;"),
            "externa.xlsx", FicheiroExcel.comPrologo("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/hosts\">]>", "&e;"),
            "dtd.xlsx", FicheiroExcel.comPrologo("<!DOCTYPE x>", "nome"),
            "cortado.xlsx", Arrays.copyOf(bom, bom.length - 30),
            "metade.xlsx", Arrays.copyOf(bom, bom.length / 2),
            "texto.xlsx", "nome;Zacarias Segredo".getBytes(StandardCharsets.UTF_8),
            "excel.csv", bom,
            "aspas.csv", "nome\n\"Zacarias Segredo".getBytes(StandardCharsets.UTF_8),
            "vazio.csv", new byte[0]);
        var lidos = casos.entrySet().stream().filter(c -> importar("clientes", c.getKey(), c.getValue(), true).codigo() != FICHEIRO_ILEGIVEL).map(Map.Entry::getKey);
        assertThat(lidos).as("lidos").isEmpty();
        assertThat(importar("clientes", "dados.txt", clientes(clientesCertos(1)).getBytes(StandardCharsets.UTF_8), true).codigo()).isEqualTo(FICHEIRO_ILEGIVEL);
        assertThat(registos.getAll()).doesNotContain("Zacarias", "Segredo");
    }

    /** Um texto grande guardado uma vez e citado em todas as linhas: poucos KB que, repetidos, não cabem na memória. */
    @Test
    void umTextoPartilhadoPorTodasAsLinhasNaoEsgotaAMemoria() {
        var linhas = "<row><c t=\"s\"><v>0</v></c><c t=\"s\"><v>1</v></c><c t=\"s\"><v>2</v></c></row>" + "<row><c t=\"s\"><v>3</v></c><c t=\"s\"><v>4</v></c><c t=\"s\"><v>5</v></c></row>".repeat(20_000);
        for (var grande : List.of("9".repeat(32_767), "9".repeat(32_766) + " ")) {
            var ficheiro = FicheiroExcel.com(linhas, "<t>nome</t>", "<t>tipo</t>", "<t>nuit</t>", "<t>Ana Sitoe</t>", "<t>singular</t>", "<t xml:space=\"preserve\">" + grande + "</t>");
            assertThat(ficheiro.length).isLessThan(20_000);
            assertThat(erros(importar("clientes", "grande.xlsx", ficheiro, true))).hasSize(1000).first().asString().startsWith("2 nuit: ");
        }
    }

    @Test
    void umNumeroEnormeEmTodasAsLinhasNaoEsgotaAMemoria() {
        for (var coluna : List.of("limite de credito", "dias de pagamento")) {
            var linhas = "<row><c t=\"s\"><v>0</v></c><c t=\"s\"><v>1</v></c><c t=\"s\"><v>2</v></c><c t=\"s\"><v>3</v></c></row>"
                + IntStream.range(0, 20_000).mapToObj(i -> "<row><c t=\"s\"><v>4</v></c><c t=\"s\"><v>5</v></c><c><v>" + (100_000_000 + i) + "</v></c><c t=\"s\"><v>6</v></c></row>").collect(Collectors.joining());
            var ficheiro = FicheiroExcel.com(linhas, "<t>nome</t>", "<t>tipo</t>", "<t>nuit</t>", "<t>" + coluna + "</t>", "<t>Ana Sitoe</t>", "<t>singular</t>", "<t>" + "1".repeat(32_765) + ",5</t>");
            assertThat(erros(importar("clientes", "grande.xlsx", ficheiro, true))).hasSize(1000).first().isEqualTo("2 " + coluna + ": Não é um número.");
        }
    }

    /** As recusas e os erros por linha não deixam nos registos quem estava no ficheiro. */
    @Test
    void osRegistosNaoFicamComDadosDoFicheiro(CapturedOutput registos) {
        var nuit = unico();
        var csv = clientes("Zacarias Segredo;singular;" + nuit + ";0");
        erros(importar("clientes", clientes("Zacarias Segredo;singular;" + nuit + ";x"), false));
        aceite(importar("clientes", csv, false), 1, 1);
        assertThat(importar("clientes", csv, false).codigo()).isEqualTo(IMPORTACAO_REPETIDA);
        assertThat(registos.getAll()).doesNotContain("Zacarias", nuit);
    }

    @Test
    void osLimitesDoFicheiroEDoPedido() {
        var linhas = clientesCertos(20_001);
        assertThat(importar("clientes", clientes(linhas), true).codigo()).isEqualTo(FICHEIRO_ILEGIVEL);
        var vinteMil = clientes(Arrays.copyOf(linhas, 20_000));
        aceite(importar("clientes", vinteMil, true), 20_000, 0);
        var inicio = System.nanoTime();
        aceite(importar("clientes", vinteMil, false), 20_000, 20_000);
        System.out.println("20 000 clientes: " + (System.nanoTime() - inicio) / 1_000_000 + " ms");
        var muitos = importar("clientes", "nome;tipo;nuit\n" + "x;y;z\n".repeat(20_000), true);
        assertThat(muitos.corpo().get("erros")).as("no máximo 1000").hasSize(1000);

        // 5 MB certos passam; mais um byte já não. Espaços no fim de uma linha não mudam o que ela diz.
        var csv = clientes(clientesCertos(1)).getBytes(StandardCharsets.UTF_8);
        var cinco = Arrays.copyOf(csv, 5 * 1024 * 1024);
        Arrays.fill(cinco, csv.length, cinco.length, (byte) ' ');
        aceite(importar("clientes", "a.csv", cinco, true), 1, 0);
        var mais = Arrays.copyOf(cinco, cinco.length + 1);
        mais[cinco.length] = ' ';
        assertThat(importar("clientes", "a.csv", mais, true).codigo()).isEqualTo(FICHEIRO_ILEGIVEL);
        // Só a importação: nos outros caminhos o limite é o de sempre.
        assertThat(pedir("POST", "/clientes", admin, com(ClientesTest.cliente(), "endereco", "x".repeat(70_000))).corpo().has("campos")).as("recusado antes de se ler").isFalse();
    }

    private Map<String, String> produto(String sku) {
        var p = pedir("GET", "/produtos?pesquisa=" + sku, admin, null).corpo().get("itens").get(0);
        return p.propertyStream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().asString()));
    }

    @Test
    void osProdutosEntramComTodosOsCamposEACategoriaCriaSeSeFaltar() {
        String a = unico(), b = unico(), barras = "56" + unico(), ha = "Bebidas " + unico(), nova = "Mercearia " + unico();
        var existente = pedir("POST", "/categorias", admin, Map.of("nome", ha)).texto("id");
        var csv = "Código;Nome;Unidade;Preço;IVA;Categoria;Código de barras;Stock mínimo;Controla stock\n"
            + a + ";Sumo;un;1.450,5;normal;" + ha.toUpperCase() + ";" + barras + ";2,5;sim\n"
            + b + ";Entrega;h;100;Isenta;" + nova + ";;;não\n"
            + unico() + ";Sal;kg;30;REDUZIDA;" + nova.toLowerCase() + ";;;\n"
            + unico() + ";Avulso;un;5;normal;;;;";
        var antes = contagens();
        aceite(importar("produtos", csv, true), 4, 0);
        assertThat(contagens()).isEqualTo(antes);
        aceite(importar("produtos", csv, false), 4, 4);

        assertThat(produto(a)).containsAllEntriesOf(Map.of("nome", "Sumo", "unidadeMedida", "un", "precoVenda", "1450.50", "categoriaIva", "NORMAL", "categoria", existente,
            "codigoBarras", barras, "stockMinimo", "2.5000", "controlaStock", "true", "activo", "true"));
        assertThat(produto(b)).containsAllEntriesOf(Map.of("categoriaIva", "ISENTA", "stockMinimo", "0.0000", "controlaStock", "false"));
        var categorias = pedir("GET", "/categorias", admin, null).corpo().get("itens").valueStream().filter(c -> c.get("nome").asString().equalsIgnoreCase(nova)).toList();
        assertThat(categorias).as("uma só, tal como aparece primeiro").singleElement().satisfies(c -> {
            assertThat(c.get("nome").asString()).isEqualTo(nova);
            assertThat(produto(b)).containsEntry("categoria", c.get("id").asString());
            assertThat(pedir("GET", "/auditoria?entidade=categoria_produto&entidadeId=" + c.get("id").asString(), admin, null).corpo().get("total").asInt()).isEqualTo(1);
        });
        assertThat(pedir("GET", "/auditoria?entidade=produto&entidadeId=" + produto(a).get("id"), admin, null).corpo().get("total").asInt()).isEqualTo(1);
        assertThat(importar("produtos", csv, false).codigo()).isEqualTo(IMPORTACAO_REPETIDA);
    }

    /** Numa célula do Excel, 16% é o número 0,16. */
    @Test
    void oIvaTambemSeEscreveComAPercentagemDeHoje() {
        var escritas = Map.of("16", "NORMAL", "16%", "NORMAL", "16,0 %", "NORMAL", "0,16", "NORMAL", "5", "REDUZIDA", "0.05", "REDUZIDA", "0", "ISENTA", "0%", "ISENTA");
        for (var e : escritas.entrySet()) {
            var sku = unico();
            aceite(importar("produtos", "codigo;nome;unidade;preco;iva\n" + sku + ";Sal;kg;30;" + e.getKey(), false), 1, 1);
            assertThat(produto(sku)).as(e.getKey()).containsEntry("categoriaIva", e.getValue());
        }
        assertThat(erros(importar("produtos", "codigo;nome;unidade;preco;iva\nA;Sal;kg;30;17\nB;Sal;kg;30;0,17\nC;Sal;kg;30;-16\nD;Sal;kg;30;alta\nE;Sal;kg;30;\nF;Sal;kg;30;0,16%", true))).containsExactly(
            "2 iva: Não há uma só categoria com essa taxa hoje. Escreva normal, reduzida ou isenta.", "3 iva: Não há uma só categoria com essa taxa hoje. Escreva normal, reduzida ou isenta.",
            "4 iva: Escolha uma destas: isenta, normal, reduzida.", "5 iva: Escolha uma destas: isenta, normal, reduzida.", "6 iva: É obrigatório.",
            "7 iva: Não há uma só categoria com essa taxa hoje. Escreva normal, reduzida ou isenta.");
    }

    /** A categoria decide a conta de vendas: com «Bebidas» e «BEBIDAS» na base, conta a que está escrita tal e qual. */
    @Test
    void oNomeExactoDaCategoriaGanhaAoQueSoDifereEmMaiusculas() {
        var nome = "Bebidas " + unico();
        for (var existente : List.of(nome.toLowerCase(), nome.toUpperCase(), nome)) {
            var categoria = pedir("POST", "/categorias", admin, Map.of("nome", existente)).texto("id");
            var sku = unico();
            aceite(importar("produtos", "codigo;nome;unidade;preco;iva;categoria\n" + sku + ";Sumo;un;30;normal;" + existente, false), 1, 1);
            assertThat(produto(sku)).as(existente).containsEntry("categoria", categoria);
        }
    }

    /** O Excel, ao gravar em CSV, escreve assim um número grande e perde os algarismos do fim. */
    @Test
    void umCodigoEmNotacaoCientificaRecusaSe() {
        var mensagem = ": O Excel encurtou este número. Ponha a coluna em formato Texto e escreva-o por inteiro.";
        assertThat(erros(importar("produtos", "codigo;nome;unidade;preco;iva;codigo de barras\nA1;Sal;kg;30;normal;5,60123E+12\n7.8E+09;Sal;kg;30;normal;\n1E+15;Sal;kg;30;normal;", true)))
            .containsExactly("2 codigo de barras" + mensagem, "3 codigo" + mensagem, "4 codigo" + mensagem);
    }

    /** Uma escolha enorme citada em todas as linhas ocupava o servidor mais de um minuto. */
    @Test
    void umaEscolhaEnormeEmTodasAsLinhasNaoOcupaOServidor() {
        var linhas = "<row><c t=\"s\"><v>0</v></c><c t=\"s\"><v>1</v></c><c t=\"s\"><v>2</v></c></row>"
            + "<row><c t=\"s\"><v>3</v></c><c t=\"s\"><v>4</v></c><c><v>123456789</v></c></row>".repeat(20_000);
        var ficheiro = FicheiroExcel.com(linhas, "<t>nome</t>", "<t>tipo</t>", "<t>nuit</t>", "<t>Ana Sitoe</t>", "<t>" + "é".repeat(32_766) + "</t>");
        var inicio = System.nanoTime();
        assertThat(erros(importar("clientes", "grande.xlsx", ficheiro, true))).hasSize(1000).first().isEqualTo("2 tipo: Escolha uma destas: empresa, revendedor, singular.");
        assertThat((System.nanoTime() - inicio) / 1_000_000_000).as("segundos").isLessThan(20);
    }

    @Test
    void osErrosDosProdutosVemTodosEASChavesNaoSeRepetem() {
        String sku = unico(), barras = "56" + unico(), livre = "57" + unico();
        assertThat(pedir("POST", "/produtos", admin, Map.of("sku", sku, "nome", "Sal", "unidadeMedida", "kg", "precoVenda", "30", "categoriaIva", "NORMAL", "codigoBarras", barras)).estado()).isEqualTo(201);
        var antes = contagens();
        assertThat(erros(importar("produtos", "codigo;nome;unidade;preco;iva;categoria;codigo de barras;stock minimo;controla stock\n" + String.join("\n",
            "X1;Sal;kg;30;normal;;" + livre + ";;", "X1;Sal;kg;30;normal;;" + livre + ";;", sku + ";Sal;kg;30;normal;;;;", "X2;Sal;kg;30;normal;;" + barras + ";;",
            "X3;;" + "u".repeat(21) + ";10,5055;normal;" + "c".repeat(101) + ";;-1;talvez"), false))).containsExactlyInAnyOrder(
                "3 codigo: Repetido: já está na linha 2.", "3 codigo de barras: Repetido: já está na linha 2.",
                "4 codigo: " + SKU_EM_USO.mensagem(), "5 codigo de barras: " + CODIGO_BARRAS_EM_USO.mensagem(),
                "6 nome: É obrigatório.", "6 unidade: No máximo 20 caracteres, sem o carácter nulo.", "6 preco: Indique um valor com ponto decimal e até 2 casas.",
                "6 categoria: No máximo 100 caracteres, sem o carácter nulo.", "6 stock minimo: Indique uma quantidade com ponto decimal e até 4 casas.", "6 controla stock: Escreva sim ou não.");
        assertThat(contagens()).isEqualTo(antes);
    }

    @Test
    void vinteMilProdutosEntramDeUmaVez() {
        var csv = "codigo;nome;unidade;preco;iva;categoria\n" + IntStream.range(0, 20_000).mapToObj(i -> "V" + i + ";Produto " + i + ";un;10;16;Familia " + i % 50).collect(Collectors.joining("\n"));
        var inicio = System.nanoTime();
        aceite(importar("produtos", csv, false), 20_000, 20_000);
        System.out.println("20 000 produtos: " + (System.nanoTime() - inicio) / 1_000_000 + " ms");
    }

    @Test
    void oPedidoTambemSeValida() {
        for (var campo : List.of("nomeFicheiro", "conteudo", "simular"))
            recusaOCampo("POST", "/clientes/importacao", com(Map.of("nomeFicheiro", "a.csv", "conteudo", "bm9tZQ==", "simular", true), campo, null), campo);
        recusaOCampo("POST", "/clientes/importacao", Map.of("nomeFicheiro", "x".repeat(201), "conteudo", "bm9tZQ==", "simular", true), "nomeFicheiro");
        assertThat(pedir("POST", "/clientes/importacao", admin, Map.of("nomeFicheiro", "a.csv", "conteudo", "não é base64", "simular", true)).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void importarExigeAPermissaoDeCriar() {
        var pedido = Map.of("nomeFicheiro", "a.csv", "conteudo", "bm9tZQ==", "simular", true);
        var leitura = entrarComo("LEITURA");
        for (var cadastro : List.of("clientes", "fornecedores", "produtos")) assertThat(pedir("POST", "/" + cadastro + "/importacao", leitura, pedido).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("POST", "/clientes/importacao", null, pedido).codigo()).isEqualTo(CodigoErro.SESSAO_INVALIDA);
    }
}
