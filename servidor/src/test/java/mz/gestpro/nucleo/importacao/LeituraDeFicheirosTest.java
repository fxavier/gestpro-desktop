package mz.gestpro.nucleo.importacao;

import static mz.gestpro.nucleo.importacao.FicheiroExcel.linha;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.validation.Validation;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.nucleo.Importacoes.Coluna;
import mz.gestpro.nucleo.Importacoes.Erro;
import mz.gestpro.nucleo.Importacoes.Linha;
import org.junit.jupiter.api.Test;

/** O que se lê de cada formato, antes de saber de que cadastro é. */
class LeituraDeFicheirosTest {
    private static final List<Coluna> COLUNAS = List.of(new Coluna("codigo", true), new Coluna("nome", false), new Coluna("preco", false));

    private static Grelha csv(byte[] conteudo) throws Exception {
        var grelha = new Grelha(COLUNAS, Validation.buildDefaultValidatorFactory().getValidator());
        LeitorDeCsv.ler(conteudo, grelha);
        return grelha;
    }

    private static Grelha csv(String conteudo) throws Exception {
        return csv(conteudo.getBytes(StandardCharsets.UTF_8));
    }

    private static Grelha excel(byte[] conteudo) throws Exception {
        var grelha = new Grelha(COLUNAS, Validation.buildDefaultValidatorFactory().getValidator());
        LeitorDeXlsx.ler(conteudo, grelha);
        return grelha;
    }

    /** «linha: codigo|nome|preco», com o preço lido como número. */
    private static List<String> lido(Grelha g) {
        var linhas = g.linhas().stream().map(l -> l.numero() + ": " + Stream.of(l.texto("codigo"), l.texto("nome"), l.decimal("preco")).map(String::valueOf).collect(Collectors.joining("|"))).toList();
        assertThat(g.erros()).isEmpty();
        return linhas;
    }

    @Test
    void csvEmUtf8ComESemBomEEmWindows1252() throws Exception {
        var texto = "\"Código\";NOME;Preço\nA1;José Conceição – €;1,5\n";
        for (var bytes : List.of(texto.getBytes(StandardCharsets.UTF_8), ("\uFEFF" + texto).getBytes(StandardCharsets.UTF_8), texto.getBytes(Charset.forName("windows-1252"))))
            assertThat(lido(csv(bytes))).containsExactly("2: A1|José Conceição – €|1.5");
    }

    @Test
    void oSeparadorSaiDoCabecalho() throws Exception {
        assertThat(lido(csv("codigo;nome;preco\na,b;c\td;1"))).containsExactly("2: a,b|c\td|1");
        assertThat(lido(csv("codigo,nome,preco\na;b,c\td,1"))).containsExactly("2: a;b|c\td|1");
        assertThat(lido(csv("codigo\tnome\tpreco\na;b\tc,d\t1"))).containsExactly("2: a;b|c,d|1");
        assertThat(lido(csv("codigo\nA1"))).containsExactly("2: A1|null|null");
    }

    @Test
    void camposEntreAspasComSeparadorAspasEMudancasDeLinha() throws Exception {
        for (var mudanca : List.of("\n", "\r\n", "\r")) {
            var texto = "\"codigo\";nome;preco\n\"A;1\";\"Tubo de 2\"\" e\nmeia\";\"3\"\n\nA2;Cano 2\" de ferro;4\nA3;\"\";5".replace("\n", mudanca);
            assertThat(lido(csv(texto))).containsExactly("2: A;1|Tubo de 2\" e" + mudanca + "meia|3", "5: A2|Cano 2\" de ferro|4", "6: A3|null|5");
        }
    }

    @Test
    void umCsvCortadoOuDeOutroFormatoNaoSeLe() {
        assertThatThrownBy(() -> csv("codigo;nome\nA1;\"por fechar\nA2;b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> csv("codigo;nome\nA1;b".getBytes(StandardCharsets.UTF_16LE))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void oCabecalhoNaoDependeDaOrdemNemDaEscrita() throws Exception {
        assertThat(lido(csv(" PREÇO ;Nome.;có di-go\n1;b;A1"))).containsExactly("2: A1|b|1");
        for (var caso : Map.of("nome;cor\nb;c", "Faltam colunas: codigo. Colunas desconhecidas: cor.", "codigo;nome;NOME\na;b;c", "Colunas repetidas: nome.").entrySet()) {
            var g = csv(caso.getKey());
            assertThat(g.erros()).containsExactly(new Erro(1, null, caso.getValue()));
            assertThat(g.total()).isEqualTo(1);
        }
        assertThat(csv("codigo\n\n;;\n").erros()).containsExactly(new Erro(1, null, "O ficheiro não tem linhas com dados."));
        assertThat(csv("codigo\nA1;extra").erros()).containsExactly(new Erro(2, null, "Há dados fora das colunas do cabeçalho."));
    }

    private static List<Linha> precos(String... valores) throws Exception {
        return csv("codigo;preco\n" + Arrays.stream(valores).map(v -> "a;" + v).collect(Collectors.joining("\n"))).linhas();
    }

    @Test
    void oUltimoDePontoEVirgulaEODecimal() throws Exception {
        var casos = Map.ofEntries(Map.entry("1234", "1234"), Map.entry("1234.5", "1234.5"), Map.entry("1234,50", "1234.50"), Map.entry("1.234,56", "1234.56"),
            Map.entry("1,234.56", "1234.56"), Map.entry("1.234.567", "1234567"), Map.entry("1.234.567,8", "1234567.8"), Map.entry("1 234,5", "1234.5"),
            Map.entry("1\u00a0234", "1234"), Map.entry("0.125", "0.125"), Map.entry("1234.567", "1234.567"), Map.entry("-3,5", "-3.5"), Map.entry("007", "007"));
        for (var c : casos.entrySet()) assertThat(precos(c.getKey()).getFirst().decimal("preco")).as(c.getKey()).isEqualTo(c.getValue());
    }

    @Test
    void umNumeroAmbiguoOuErradoRecusaSe() throws Exception {
        for (var ambiguo : List.of("1.234", "1,234", "12.345", "-1.234")) assertThat(erroNoPreco(ambiguo)).as(ambiguo).startsWith("Número ambíguo");
        for (var errado : List.of("abc", "1.2.3", "1,23,456", "1.234,", "1.234.56", "1 2", "1e5", "5 MT", "1.234 567")) assertThat(erroNoPreco(errado)).as(errado).isEqualTo("Não é um número.");
    }

    private static String erroNoPreco(String valor) throws Exception {
        var g = csv("codigo;preco\na;\"" + valor + "\"");
        assertThat(g.linhas().getFirst().decimal("preco")).isNull();
        assertThat(g.erros()).singleElement().satisfies(e -> assertThat(e.linha() + e.coluna()).isEqualTo("2preco"));
        return g.erros().getFirst().mensagem();
    }

    @Test
    void simOuNaoEEscolhas() throws Exception {
        var lidos = new ArrayList<Boolean>();
        for (var l : precos("sim", "S", "1", "Não", "nao", "N", "0", "", "talvez")) lidos.add(l.simOuNao("preco"));
        assertThat(lidos).containsExactly(true, true, true, false, false, false, false, null, null);
        assertThat(precos("Pública").getFirst().escolha("preco", Map.of("publica", "P"))).isEqualTo("P");
        var g = csv("codigo;preco\na;x");
        assertThat(g.linhas().getFirst().escolha("preco", Map.of("b", "B", "a", "A"))).isNull();
        assertThat(g.erros()).containsExactly(new Erro(2, "preco", "Escolha uma destas: a, b."));
    }

    @Test
    void excelComTextosPartilhadosEmLinhaFormulasENumeros() throws Exception {
        var linhas = """
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="inlineStr"><is><t>Preço</t></is></c></row>
            <row r="3" spans="1:3"><c r="A3" t="inlineStr"><is><r><t>A</t></r><r><rPr><b/></rPr><t>3</t></r></is></c><c r="B3" t="s"><v>2</v></c><c r="C3" s="4"><v>16.100000000000001</v></c></row>
            <row r="4"><c r="A4"><v>400000011</v></c><c r="C4"><f>B1*2</f><v>1.234</v></c></row>
            <row r="5"/><row r="6"><c r="A6" s="1"/></row>
            <row r="7"><c r="A7" t="str"><f>"A"&amp;"7"</f><v>A7</v></c><c r="B7" t="b"><v>1</v></c><c r="C7"><v>1.5E3</v></c></row>""";
        var g = excel(FicheiroExcel.com(linhas, "<t>Código</t>", "<t>Nome</t>", "<r><t xml:space=\"preserve\">Sal </t></r><r><t>&amp; açúcar</t></r><rPh sb=\"0\" eb=\"1\"><t>fonética</t></rPh>"));
        assertThat(lido(g)).containsExactly("3: A3|Sal & açúcar|16.1", "4: 400000011|null|1.234", "7: A7|1|1500");
    }

    /** Escrever 1.5 num Excel em português dá 1 de Maio: a célula fica com o número do dia e não com o que se escreveu. */
    @Test
    void umaDataDoExcelNaoPassaPorNumeroNemPorTexto() throws Exception {
        var estilos = """
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <numFmts count="6"><numFmt numFmtId="164" formatCode="dd\\-mmm"/><numFmt numFmtId="165" formatCode="#,##0.00\\ &quot;MT de dia&quot;;[Red]\\-#,##0.00"/><numFmt numFmtId="166" formatCode="[$-816]d/m/yy"/>
            <numFmt numFmtId="167" formatCode="[h]"/><numFmt numFmtId="168" formatCode="_-* #,##0.00\\ [$MTn-470]_-"/><numFmt numFmtId="169" formatCode="0.00E+00"/></numFmts>
            <cellStyleXfs count="1"><xf numFmtId="14"/></cellStyleXfs>
            <cellXfs count="10"><xf numFmtId="0"/><xf numFmtId="16"/><xf numFmtId="164"/><xf numFmtId="166"/><xf numFmtId="167"/><xf numFmtId="21"/><xf numFmtId="4"/><xf numFmtId="165"/><xf numFmtId="168"/><xf numFmtId="169"/></cellXfs></styleSheet>""";
        for (int estilo = 0; estilo < 10; estilo++) {
            var partes = FicheiroExcel.partes("<sheetData>" + linha(1, "codigo", "preco") + "<row r=\"2\"><c r=\"A2\" s=\"" + estilo + "\"><v>46143</v></c><c r=\"B2\" s=\"" + estilo + "\"><v>46143</v></c></row></sheetData>");
            partes.put("xl/styles.xml", estilos);
            var g = excel(FicheiroExcel.zip(partes));
            var l = g.linhas().getFirst();
            boolean data = estilo >= 1 && estilo <= 5;
            assertThat(l.texto("codigo")).as("estilo " + estilo).isEqualTo(data ? null : "46143");
            assertThat(l.decimal("preco")).as("estilo " + estilo).isEqualTo(data ? null : "46143");
            assertThat(g.erros()).as("estilo " + estilo).hasSize(data ? 2 : 0).allSatisfy(e -> assertThat(e.mensagem()).startsWith("O Excel guardou esta célula como data"));
        }
    }

    @Test
    void estilosEstragadosNaoSeLeem() {
        for (var estilos : List.of("<styleSheet><numFmts><numFmt numFmtId=\"164\"/></numFmts></styleSheet>", "<styleSheet><numFmts><numFmt formatCode=\"d\"/></numFmts></styleSheet>", "<styleSheet><cellXfs>")) {
            var partes = FicheiroExcel.partes("<sheetData>" + linha(1, "codigo") + linha(2, "A1") + "</sheetData>");
            partes.put("xl/styles.xml", estilos);
            assertThatThrownBy(() -> excel(FicheiroExcel.zip(partes))).as(estilos).isInstanceOfAny(javax.xml.stream.XMLStreamException.class, IllegalArgumentException.class);
        }
    }

    /** 1500,50 sem aspas, num ficheiro separado por vírgulas, são dois campos: tudo o que vem a seguir anda uma coluna para o lado. */
    @Test
    void umaLinhaComMaisCamposDoQueOCabecalhoRecusaSe() throws Exception {
        assertThat(csv("codigo,preco,nome\nA1,1500,50,").erros()).containsExactly(new Erro(2, null, "Há dados fora das colunas do cabeçalho."));
        assertThat(lido(csv("codigo;preco;\nA1;1;"))).containsExactly("2: A1|null|1");
    }

    @Test
    void semReferenciasContaSePelaOrdem() throws Exception {
        assertThat(lido(excel(FicheiroExcel.com("<row><c t=\"str\"><v>codigo</v></c><c t=\"str\"><v>nome</v></c></row><row><c><v>1</v></c><c t=\"str\"><v>b</v></c></row>"))))
            .containsExactly("2: 1|b|null");
    }

    @Test
    void umaFormulaSemResultadoOuComErroRecusaSe() throws Exception {
        var g = excel(FicheiroExcel.com(linha(1, "codigo", "nome", "preco") + "<row r=\"2\"><c r=\"A2\" t=\"e\"><f>1/0</f><v>#DIV/0!</v></c><c r=\"C2\"><f>1+1</f></c></row>"));
        g.linhas().forEach(l -> {
            l.texto("codigo");
            l.decimal("preco");
        });
        assertThat(g.erros()).extracting(Erro::coluna).containsExactly("codigo", "preco");
    }
}
