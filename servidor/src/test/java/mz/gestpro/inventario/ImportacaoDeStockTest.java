package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.nucleo.importacao.FicheiroExcel;
import org.junit.jupiter.api.Test;

class ImportacaoDeStockTest extends CenarioDeInventario {
    private R importar(String nome, byte[] conteudo, boolean simular) {
        return pedir("POST", "/stock/importacao", admin, Map.of("nomeFicheiro", nome, "conteudo", Base64.getEncoder().encodeToString(conteudo), "simular", simular));
    }

    private R importar(String csv, boolean simular) {
        return importar("stock.csv", csv.getBytes(StandardCharsets.UTF_8), simular);
    }

    private String sku(String produto) {
        return pedir("GET", "/produtos/" + produto, admin, null).texto("sku");
    }

    private String codigo(String armazem) {
        return pedir("GET", "/armazens", admin, null).corpo().get("itens").valueStream().filter(a -> a.get("id").asString().equals(armazem)).findFirst().orElseThrow().get("codigo").asString();
    }

    private static List<String> erros(R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("gravadas").asInt()).isZero();
        return r.corpo().get("erros").valueStream().map(e -> e.get("linha").asInt() + " " + e.get("coluna").asString() + ": " + e.get("mensagem").asString()).toList();
    }

    private void aceite(R r, int gravadas) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("erros")).as("%s", r.corpo()).isEmpty();
        assertThat(r.corpo().get("gravadas").asInt()).isEqualTo(gravadas);
    }

    @Test
    void entraComoStockInicialEComOCustoSemLancamento() {
        var novo = criarProduto();
        var comSaldo = comStock("2");
        var outro = criarArmazem();
        var lancamentos = bd.fetchValue("SELECT count(*) FROM lancamento");
        var csv = "Código;Armazém;Quantidade;Custo unitário\n" + sku(novo) + ";" + codigo(armazem) + ";1.234,5;10,123456\n" + sku(comSaldo) + ";" + codigo(outro) + ";3;\n";
        for (int i = 0; i < 2; i++) aceite(importar(csv, true), 0);
        assertThat(movimentos(novo)).as("simular não grava").isEmpty();
        aceite(importar(csv, false), 2);
        assertThat(importar(csv, false).codigo()).isEqualTo(IMPORTACAO_REPETIDA);

        assertThat(saldo(novo)).isEqualTo("1234.5000");
        assertThat(movimentos(novo)).containsExactly("ENTRADA 1234.5000 StockInicial");
        assertThat(saldo(comSaldo)).isEqualTo("2.0000");
        assertThat(saldo(comSaldo, outro)).isEqualTo("3.0000");
        assertThat(bd.fetchValue("SELECT custo_unitario FROM movimento_stock WHERE produto = ?", id(novo))).isEqualTo(new BigDecimal("10.123456"));
        assertThat(bd.fetchValue("SELECT count(*) FROM saldo_stock WHERE produto = ?", id(novo))).as("só o armazém que o ficheiro diz").isEqualTo(1L);
        assertThat(bd.fetchValue("SELECT count(*) FROM lancamento")).isEqualTo(lancamentos);
        // O movimento diz de que importação veio.
        assertThat(bd.fetchValue("SELECT count(*) FROM movimento_stock WHERE pedido = (SELECT pedido FROM movimento_stock WHERE produto = ?)", id(novo))).isEqualTo(2L);
    }

    /** Voltar a gravar o Excel muda o ficheiro e não o que lá está: o stock não pode entrar a dobrar. */
    @Test
    void oStockInicialDeUmProdutoSoEntraUmaVezEmCadaArmazem() {
        var produto = criarProduto();
        var csv = "codigo;armazem;quantidade\n" + sku(produto) + ";" + codigo(armazem) + ";5";
        aceite(importar(csv, false), 1);
        for (boolean simular : new boolean[] {true, false})
            assertThat(erros(importar(csv + "\n", simular))).containsExactly("2 codigo: Este produto já tem stock inicial neste armazém. Para o corrigir, faça uma contagem.");
        assertThat(saldo(produto)).isEqualTo("5.0000");
        aceite(importar("codigo;armazem;quantidade\n" + sku(produto) + ";" + codigo(criarArmazem()) + ";2", false), 1);
    }

    /** À mão e por ficheiro ao mesmo tempo: um só ganha, e o pedido repetido de quem ganhou continua a ser aceite. */
    @Test
    void oStockInicialAMaoEPorFicheiroAoMesmoTempoSoEntraUmaVez() throws Exception {
        for (int volta = 0; volta < 10; volta++) {
            var produto = criarProduto();
            var csv = "codigo;armazem;quantidade\n" + sku(produto) + ";" + codigo(armazem) + ";5";
            var entradas = IntStream.range(0, 4).mapToObj(i -> entrada(produto, "5", "razao", "StockInicial", "motivo", "Abertura")).toList();
            var r = aoMesmoTempo(8, i -> i % 2 == 0 ? importar(csv + "\n".repeat(i), false) : pedir("POST", "/stock/entradas", admin, entradas.get(i / 2)));
            assertThat(saldo(produto)).as("volta " + volta).isEqualTo("5.0000");
            for (int i = 1; i < 8; i += 2) {
                var repetido = pedir("POST", "/stock/entradas", admin, entradas.get(i / 2));
                if (r.get(i).estado() == 201) assertThat(repetido.estado()).isEqualTo(201);
                else assertThat(List.of(r.get(i).codigo(), repetido.codigo())).containsOnly(STOCK_INICIAL_REPETIDO);
            }
            assertThat(saldo(produto)).isEqualTo("5.0000");
        }
    }

    @Test
    void numExcelOsNumerosLeemSePeloValor() {
        var produto = criarProduto();
        aceite(importar("stock.xlsx", FicheiroExcel.com("<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"C1\" t=\"s\"><v>2</v></c></row>"
            + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>3</v></c><c r=\"B2\" t=\"s\"><v>4</v></c><c r=\"C2\"><v>1.234</v></c></row>",
            "<t>codigo</t>", "<t>armazem</t>", "<t>quantidade</t>", "<t>" + sku(produto) + "</t>", "<t>" + codigo(armazem) + "</t>"), false), 1);
        assertThat(saldo(produto)).isEqualTo("1.2340");
    }

    @Test
    void todosOsErrosPorLinhaENadaEntra() {
        var certo = criarProduto();
        var servico = criarProduto("controlaStock", false);
        var fechado = criarArmazem();
        assertThat(pedir("DELETE", "/armazens/" + fechado + "/activacao", admin, null).estado()).isEqualTo(204);
        String c = sku(certo), a = codigo(armazem);
        assertThat(erros(importar("codigo;armazem;quantidade;custo unitario\n" + String.join("\n", c + ";" + a + ";5;", "NAOHA;" + a + ";5;", sku(servico) + ";" + a + ";5;",
            c + ";NAOHA;5;", c + ";" + codigo(fechado) + ";0;", c + ";" + a + ";1.234;-1", ";;;1"), false))).containsExactly(
                "3 codigo: Não existe um produto com este código.",
                "4 codigo: Este produto não controla stock.",
                "5 armazem: Não existe um armazém com este código.",
                "6 armazem: O armazém está desactivado.", "6 quantidade: Indique uma quantidade maior do que zero, com até 4 casas decimais.",
                "7 quantidade: Número ambíguo. Escreva-o sem separador de milhares, por exemplo 1234 ou 1234,00.",
                "7 custo unitario: Indique um valor com até 6 casas decimais.",
                "7 codigo: Repetido: já está na linha 2.",
                "8 armazem: É obrigatório.", "8 codigo: É obrigatório.", "8 quantidade: É obrigatório.");
        assertThat(movimentos(certo)).isEmpty();
    }

    /** Vendas com os produtos por ordens diferentes, enquanto entram ficheiros dos mesmos produtos: ninguém se impede e nada se perde. */
    @Test
    void importarEnquantoSeVendeNaoPerdeStock() throws Exception {
        var produtos = IntStream.range(0, 60).mapToObj(i -> comStock("1000")).toList();
        var skus = produtos.stream().map(this::sku).toList();
        var codigo = codigo(armazem);
        var outros = IntStream.range(0, 4).mapToObj(i -> codigo(criarArmazem())).toList();
        var r = aoMesmoTempo(12, i -> {
            if (i % 3 == 0) {
                var ordem = new ArrayList<>(skus);
                Collections.shuffle(ordem, new java.util.Random(i));
                // Cada ficheiro traz os produtos todos, e um quarto deles para o armazém onde se vende.
                return importar("codigo;armazem;quantidade\n" + ordem.stream().map(s -> s + ";" + (skus.indexOf(s) % 4 == i / 3 ? codigo : outros.get(i / 3)) + ";10").collect(Collectors.joining("\n")), false).corpo().get("gravadas").asInt();
            }
            for (int n = 0; n < 20; n++) {
                var ordem = new ArrayList<>(produtos);
                Collections.shuffle(ordem, new java.util.Random(i * 100L + n));
                vender(ordem.stream().limit(20).flatMap(p -> java.util.stream.Stream.of(p, "1")).toArray());
            }
            return -1;
        });
        assertThat(r).filteredOn(g -> g >= 0).containsOnly(60).hasSize(4);
        // 60 × 1000 iniciais, 60 × 10 dos ficheiros, menos 8 vendedores × 20 vendas × 20 produtos.
        assertThat(produtos.stream().map(p -> new BigDecimal(saldo(p))).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("57400");
    }

    @Test
    void vinteMilLinhas() {
        var lojas = IntStream.range(0, 100).mapToObj(i -> criado("/armazens", Map.of("codigo", "A" + unico(), "nome", "Loja")).texto("codigo")).toList();
        var skus = IntStream.range(0, 200).mapToObj(i -> sku(criarProduto())).toList();
        var csv = "codigo;armazem;quantidade\n" + skus.stream().flatMap(s -> lojas.stream().map(l -> s + ";" + l + ";1")).collect(Collectors.joining("\n"));
        var inicio = System.nanoTime();
        aceite(importar(csv, false), 20_000);
        System.out.println("20 000 linhas de stock: " + (System.nanoTime() - inicio) / 1_000_000 + " ms");
    }

    @Test
    void importarExigeAPermissaoDeMovimentar() {
        assertThat(pedir("POST", "/stock/importacao", entrarComo("LEITURA"), Map.of("nomeFicheiro", "a.csv", "conteudo", "bm9tZQ==", "simular", true)).codigo()).isEqualTo(SEM_PERMISSAO);
    }
}
