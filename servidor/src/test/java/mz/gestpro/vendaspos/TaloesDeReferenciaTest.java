package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.nucleo.TalaoLido;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Prova 1 do desenho. Cada talão está guardado em {@code src/test/resources/taloes}: o {@code .bin} compara-se octeto a octeto e o
 * {@code .txt} ao lado é o mesmo papel, para se ler. Mudar o talão é correr com {@code GRAVAR_TALOES=1} e rever os {@code .txt}.
 */
@TestPropertySource(properties = "teste.contexto=taloes") // os números das séries fazem parte do papel
class TaloesDeReferenciaTest extends CenarioDoPos {
    private static final Path PASTA = Path.of("src/test/resources/taloes");
    private static final Map<String, Integer> PAGINAS = new LinkedHashMap<>(Map.of("windows-1252", 16, "IBM00858", 19, "IBM860", 3, "IBM850", 2));
    private static final boolean GRAVAR = System.getenv("GRAVAR_TALOES") != null;

    private final List<String> comparados = new ArrayList<>();

    /** Sempre a primeira via: diz-se que falhou, e a seguinte volta a ser a primeira. */
    private byte[] primeiraVia(String documento, int colunas, String pagina) {
        return primeiraVia(admin, documento, colunas, pagina);
    }

    /** De outro Posto que não o do Terminal da venda, o talão não leva a gaveta. */
    private byte[] primeiraVia(String quem, String documento, int colunas, String pagina) {
        var id = UUID.randomUUID();
        var r = feito(201, pedir("POST", documento + "/impressoes", quem, Map.of("id", id, "colunas", colunas, "paginaDeCodigo", Map.of("nome", pagina, "numero", PAGINAS.get(pagina)))));
        assertThat(r.corpo().get("segundaVia").asBoolean()).isFalse();
        feito(204, pedir("PUT", "/impressoes/" + id + "/resultado", quem, Map.of("resultado", "FALHOU")));
        return Base64.getDecoder().decode(r.texto("conteudo"));
    }

    private void comparar(String nome, byte[] octetos, int colunas, String pagina) throws Exception {
        var ficheiro = nome + "-" + colunas + "-" + pagina;
        var lido = TalaoLido.de(octetos, pagina);
        assertThat(lido.maiorLinha()).as(ficheiro).isEqualTo(colunas);
        assertThat(lido.cortes()).as(ficheiro).isEqualTo(1);
        assertThat(lido.paginas()).as(ficheiro).containsExactly(PAGINAS.get(pagina));
        if (GRAVAR) {
            Files.createDirectories(PASTA);
            Files.write(PASTA.resolve(ficheiro + ".bin"), octetos);
            Files.writeString(PASTA.resolve(ficheiro + ".txt"), lido.legivel() + "\n");
        }
        assertThat(lido.legivel() + "\n").as(ficheiro).isEqualTo(Files.readString(PASTA.resolve(ficheiro + ".txt")));
        assertThat(octetos).as(ficheiro).isEqualTo(Files.readAllBytes(PASTA.resolve(ficheiro + ".bin")));
        comparados.add(ficheiro);
    }

    private String faturaRecibo() {
        var b = balcaoDe(admin, "500");
        var arroz = comStock("50", "nome", "Arroz agulha «Chókwè» – 5 kg");
        var queijo = comStock("50", "nome", "Queijo flamengo fatiado à unidade, embalagem económica", "precoVenda", "1250.75");
        var livro = comStock("50", "nome", "Livro escolar da 5.ª classe", "precoVenda", "350", "categoriaIva", "ISENTA");
        var total = "963.04";
        return vendida(b, venda(b, List.of(linha(arroz, "2"), linha(queijo, "0.335"), linha(livro, "0.7")), Map.of("meio", "DINHEIRO", "valor", total, "recebido", "1000"))).texto("fatura");
    }

    private String fatura(String cliente, Object linhas, Object... mudancas) {
        return feito(201, pedir("POST", "/faturas", admin, com(Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", INICIO, "dataVencimento", INICIO.plusSeconds(30 * 86_400), "linhas", linhas), mudancas))).texto("id");
    }

    @Test
    void osTaloesSaoOsDeReferencia() throws Exception {
        feito(200, pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "telefone", "+258 84 000 0000", "email", "loja@exemplo.co.mz", "regimeIva", "NORMAL")));
        var cliente = cliente("nome", "Mercearia São João & Irmãos", "nuit", "400000011", "endereco", "Rua da Resistência, 12", "cidade", "Matola");
        var recibo = "/faturas/" + faturaRecibo();
        var fatura = fatura(cliente, List.of(Map.of("descricao", "Cimento 50 kg", "quantidade", "10", "precoUnitario", "4850.50", "desconto", "5", "taxaIva", "0.16"),
            Map.of("descricao", "Livro escolar", "quantidade", "3", "precoUnitario", "250", "taxaIva", "0", "motivoIsencao", "Isento nos termos do Código do IVA")), "observacoes", "Entregar de manhã.\nPortão das traseiras.");
        var credito = "/notas-credito/" + feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura, "motivo", "Dois sacos molhados", "dataEmissao", INICIO,
            "linhas", List.of(Map.of("ordem", 0, "quantidade", "2"))))).texto("id");
        var debito = "/notas-debito/" + feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "fatura", fatura, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias",
            "dataEmissao", INICIO, "linhas", List.of(Map.of("descricao", "Juros de mora", "quantidade", "1", "precoUnitario", "120", "desconto", "0", "taxaIva", "0.16"))))).texto("id");

        var avulsa = "/notas-debito/" + feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Portes",
            "dataEmissao", INICIO, "linhas", List.of(Map.of("descricao", "Portes", "quantidade", "1", "precoUnitario", "50", "desconto", "0", "taxaIva", "0.16"))))).texto("id");

        var b = balcao();
        var mista = "/faturas/" + vendida(b, com(venda(b, List.of(linha(comStock("5", "nome", "Azeite 1 L"), "1")), por("CARTAO", "10"), com(por("DINHEIRO", "56"), "recebido", "100"), por("CREDITO", "50")),
            "cliente", cliente)).texto("fatura");

        for (int colunas : List.of(32, 42, 48)) {
            comparar("venda-mista", primeiraVia(b.quem(), mista, colunas, "windows-1252"), colunas, "windows-1252");
            for (var pagina : PAGINAS.keySet()) comparar("factura-recibo", primeiraVia(recibo, colunas, pagina), colunas, pagina);
            comparar("factura", primeiraVia("/faturas/" + fatura, colunas, "windows-1252"), colunas, "windows-1252");
            comparar("nota-de-credito", primeiraVia(credito, colunas, "windows-1252"), colunas, "windows-1252");
            comparar("nota-de-debito-sem-factura", primeiraVia(avulsa, colunas, "windows-1252"), colunas, "windows-1252");
            comparar("nota-de-debito", primeiraVia(debito, colunas, "windows-1252"), colunas, "windows-1252");
        }
        var configuracao = Map.of("colunas", 42, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16));
        feito(201, pedir("POST", recibo + "/impressoes", admin, com(configuracao, "id", UUID.randomUUID())));
        comparar("factura-recibo-2via", Base64.getDecoder().decode(feito(201, pedir("POST", recibo + "/impressoes", admin, com(configuracao, "id", UUID.randomUUID()))).texto("conteudo")), 42, "windows-1252");
        try (var ficheiros = Files.list(PASTA)) {
            assertThat(ficheiros.map(f -> f.getFileName().toString()).filter(f -> f.endsWith(".bin")).map(f -> f.replace(".bin", ""))).as("nenhuma referência ficou esquecida").containsExactlyInAnyOrderElementsOf(comparados);
        }

        for (var documento : List.of(recibo, "/faturas/" + fatura, credito, debito)) levaTudoOQueOPdfLeva(documento);
        // A única diferença (servidor.md): o PDF diz o líquido, 66,00, e o talão o entregue e o troco, 10,00 + 100,00 - 44,00.
        levaTudoOQueOPdfLeva(mista, "66,00");
        assertThat(TalaoLido.de(primeiraOuSegunda(mista), "windows-1252").linhas()).filteredOn(l -> l.matches("(Recebido|Troco|A crédito).*")).extracting(l -> l.replaceAll(" +", " "))
            .containsExactly("Recebido (Cartão) MZN 10,00", "Recebido (Dinheiro) MZN 100,00", "Troco MZN 44,00", "A crédito MZN 50,00");
    }

    /** O talão é o documento fiscal: cada palavra e cada valor do PDF está também nele. */
    private void levaTudoOQueOPdfLeva(String documento, String... soNoPdf) throws Exception {
        String pdf;
        try (var d = Loader.loadPDF(pedirBytes(documento + "/pdf", admin).corpo())) {
            pdf = Normalizer.normalize(new PDFTextStripper().getText(d), Normalizer.Form.NFC);
        }
        var talao = TalaoLido.de(primeiraOuSegunda(documento), "windows-1252");
        var palavras = palavras(talao.corrido());
        var junto = String.join("", talao.linhas()).replaceAll("\\s", "");
        // Os títulos das colunas não existem num talão. A quantidade sai com as casas que tem, e um desconto de zero não sai.
        var soDaFolha = List.of("Linhas", "Descrição", "Qtd", "Preço", "Desc", "Taxa", "Incidência", "Valor", "Total", "DOCUMENTO", "ADQUIRENTE", "MOTIVO", "OBSERVAÇÕES", "HASH", "DE", "INTEGRIDADE", "0,00", "1/1", "2.ª", "via", "·");
        for (var p : soNoPdf) {
            assertThat(palavras(pdf)).as(documento).contains(p);
            assertThat(palavras).as(documento).doesNotContain(p);
        }
        assertThat(palavras(pdf)).as(documento).filteredOn(p -> !soDaFolha.contains(p) && !List.of(soNoPdf).contains(p)).isNotEmpty().allSatisfy(p -> assertThat(palavras.contains(p) || junto.contains(p)).as(p).isTrue());
        var hash = pdf.lines().filter(l -> l.strip().matches("[0-9a-f]{64}")).findFirst().orElseThrow().strip();
        assertThat(junto).as("o mesmo hash").contains(hash);
    }

    private byte[] primeiraOuSegunda(String documento) {
        return Base64.getDecoder().decode(feito(201, pedir("POST", documento + "/impressoes", admin,
            Map.of("id", UUID.randomUUID(), "colunas", 48, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16)))).texto("conteudo"));
    }

    private static List<String> palavras(String texto) {
        return List.of(texto.replace('\u00a0', ' ').split("\\s+")).stream().map(p -> p.replaceAll("^[(]|[.,;:)]+$", "")).filter(p -> !p.isEmpty()).distinct().collect(Collectors.toList());
    }

    /** Nomes de 200 letras, 200 linhas e valores no limite, na impressora mais estreita e na mais larga. */
    @Test
    void noLimiteNadaPassaDaLarguraNemSePerde() throws Exception {
        var cliente = cliente("nome", "Ñ".repeat(200));
        var linhas = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 8; i++) linhas.add(Map.of("descricao", "W".repeat(200), "quantidade", "1", "precoUnitario", "999999999999.99", "taxaIva", "0.16"));
        linhas.add(Map.of("descricao", "W".repeat(200), "quantidade", "9999999999.9999", "precoUnitario", "0.01", "desconto", "99999999.99", "taxaIva", "0", "motivoIsencao", "M".repeat(500)));
        linhas.addAll(Collections.nCopies(191, Map.of("descricao", "W".repeat(200), "quantidade", "1", "precoUnitario", "0.01", "taxaIva", "0", "motivoIsencao", "M".repeat(500))));
        var f = "/faturas/" + fatura(cliente, linhas, "observacoes", "ã".repeat(1000));
        for (int colunas : List.of(32, 48))
            for (var pagina : PAGINAS.keySet()) {
                var octetos = primeiraVia(f, colunas, pagina);
                var lido = TalaoLido.de(octetos, pagina);
                assertThat(octetos.length).as("o limite da ligação nativa").isLessThan(1 << 20);
                assertThat(lido.maiorLinha()).isEqualTo(colunas);
                var tudo = String.join("", lido.linhas());
                assertThat(tudo.chars().filter(c -> c == 'W').count()).isEqualTo(200 * 200);
                assertThat(tudo.chars().filter(c -> c == 'M').count()).as("192 motivos, o «MZN» e o «Moeda», o «Moçambique», o «Maputo»").isGreaterThanOrEqualTo(192 * 500);
                assertThat(tudo.chars().filter(c -> c == 'ã').count()).isGreaterThanOrEqualTo(1000);
                assertThat(tudo.chars().filter(c -> c == 'Ñ').count()).isEqualTo(200);
                assertThat(lido.linhas()).as("um valor nunca se parte").anyMatch(l -> l.endsWith(" 1 159 999 999 999,99")).anyMatch(l -> l.startsWith("9 999 999 999,9999 x 0,01"));
                assertThat(lido.linhas()).anyMatch(l -> l.matches("TOTAL +MZN 9 279 999 999 999,9[0-9]|TOTAL +MZN 9 280 000 000 00[0-9],[0-9]{2}"));
            }
    }
}
