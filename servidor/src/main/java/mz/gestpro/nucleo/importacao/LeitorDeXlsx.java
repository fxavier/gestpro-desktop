package mz.gestpro.nucleo.importacao;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** A primeira folha de um .xlsx, só com o JDK. Lê-se em corrente: nunca se guarda o ficheiro descomprimido. */
final class LeitorDeXlsx {
    static final long MAXIMO_DESCOMPRIMIDO = 50L * 1024 * 1024;
    /** Os limites do próprio Excel. */
    private static final int MAXIMO_DE_COLUNAS = 16_384;
    private static final int MAXIMO_DE_UMA_CELULA = 32_767;
    private static final String LIVRO = "xl/workbook.xml";
    /** O Excel só garante 15 algarismos: guarda 16.1 como 16.100000000000001. */
    private static final MathContext PRECISAO = new MathContext(15);

    private final XMLInputFactory xml = fabrica();
    private final byte[] zip;
    private List<String> textos = List.of();

    private LeitorDeXlsx(byte[] zip) {
        this.zip = zip;
    }

    static void ler(byte[] zip, Destino destino) throws IOException, XMLStreamException {
        var leitor = new LeitorDeXlsx(zip);
        leitor.conferirZip();
        var folha = leitor.caminhoDaPrimeiraFolha();
        leitor.lerTextos();
        leitor.lerFolha(folha, destino);
    }

    private static XMLInputFactory fabrica() {
        var f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return f;
    }

    /** Descomprime tudo uma vez, sem guardar, a contar os bytes que saem mesmo: os tamanhos que o zip declara podem mentir. */
    private void conferirZip() throws IOException {
        long total = 0;
        int entradas = 0;
        var troco = new byte[8192];
        try (var z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            while (z.getNextEntry() != null) {
                entradas++;
                for (int n; (n = z.read(troco)) > 0; ) if ((total += n) > MAXIMO_DESCOMPRIMIDO) throw new IOException("Grande demais");
            }
        }
        // O índice vem no fim: um ficheiro cortado perde-o, e sem isto lia-se só a parte que chegou.
        if (entradas != entradasNoIndice()) throw new IOException("Incompleto");
    }

    private int entradasNoIndice() {
        for (int i = zip.length - 22; i >= 0; i--)
            if (zip[i] == 'P' && zip[i + 1] == 'K' && zip[i + 2] == 5 && zip[i + 3] == 6 && dois(i + 20) == zip.length - i - 22) return dois(i + 10);
        return -1;
    }

    private int dois(int posicao) {
        return zip[posicao] & 0xff | (zip[posicao + 1] & 0xff) << 8;
    }

    private interface Leitura {
        void ler(XMLStreamReader x) throws XMLStreamException;
    }

    /** Devolve se a parte existe. */
    private boolean parte(String nome, Leitura leitura) throws IOException, XMLStreamException {
        try (var z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var e = z.getNextEntry(); e != null; e = z.getNextEntry())
                if (e.getName().equals(nome)) {
                    leitura.ler(xml.createXMLStreamReader(z));
                    return true;
                }
        }
        return false;
    }

    /** O próximo elemento que abre ou fecha, ou −1 no fim. Um DTD ou uma entidade por resolver tornam o ficheiro ilegível. */
    private static int seguinte(XMLStreamReader x) throws XMLStreamException {
        while (x.hasNext()) {
            int e = x.next();
            if (e == XMLStreamConstants.DTD || e == XMLStreamConstants.ENTITY_REFERENCE) throw new XMLStreamException("DTD ou entidade");
            if (e == XMLStreamConstants.START_ELEMENT || e == XMLStreamConstants.END_ELEMENT) return e;
        }
        return -1;
    }

    private String caminhoDaPrimeiraFolha() throws IOException, XMLStreamException {
        var id = new String[1];
        parte(LIVRO, x -> {
            for (int e; id[0] == null && (e = seguinte(x)) != -1; )
                if (e == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("sheet"))
                    for (int i = 0; i < x.getAttributeCount(); i++)
                        if (x.getAttributeLocalName(i).equals("id") && x.getAttributeNamespace(i) != null) id[0] = x.getAttributeValue(i);
        });
        if (id[0] == null) throw new IOException("Sem folhas");
        var alvo = new String[1];
        parte("xl/_rels/workbook.xml.rels", x -> {
            for (int e; (e = seguinte(x)) != -1; )
                if (e == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("Relationship") && id[0].equals(x.getAttributeValue(null, "Id")))
                    alvo[0] = x.getAttributeValue(null, "Target");
        });
        if (alvo[0] == null) throw new IOException("Sem a folha");
        var caminho = URI.create("/" + LIVRO).resolve(alvo[0]).getPath();
        if (caminho == null) throw new IOException("Sem a folha");
        return caminho.substring(1);
    }

    private void lerTextos() throws IOException, XMLStreamException {
        var lidos = new ArrayList<String>();
        parte("xl/sharedStrings.xml", x -> {
            for (int e; (e = seguinte(x)) != -1; ) if (e == XMLStreamConstants.START_ELEMENT && x.getLocalName().equals("si")) lidos.add(textoRico(x, "si"));
        });
        textos = lidos;
    }

    /** Junta os bocados com formatações diferentes, sem a leitura fonética. */
    private static String textoRico(XMLStreamReader x, String fim) throws XMLStreamException {
        var texto = new StringBuilder();
        boolean fonetica = false;
        for (int e; (e = seguinte(x)) != -1; ) {
            boolean abre = e == XMLStreamConstants.START_ELEMENT;
            var nome = x.getLocalName();
            if (!abre && nome.equals(fim)) return curto(texto.toString());
            if (nome.equals("rPh")) fonetica = abre;
            else if (abre && nome.equals("t")) {
                var bocado = x.getElementText();
                if (!fonetica) texto.append(bocado);
            }
        }
        throw new XMLStreamException("Texto por acabar");
    }

    private static String curto(String texto) {
        if (texto.length() > MAXIMO_DE_UMA_CELULA) throw new IllegalArgumentException("Célula grande demais");
        return texto;
    }

    private void lerFolha(String folha, Destino destino) throws IOException, XMLStreamException {
        var existe = parte(folha, x -> {
            int linha = 0;
            int coluna = -1;
            List<Celula> celulas = new ArrayList<>();
            for (int e; (e = seguinte(x)) != -1; ) {
                boolean abre = e == XMLStreamConstants.START_ELEMENT;
                if (x.getLocalName().equals("row")) {
                    if (abre) {
                        var r = x.getAttributeValue(null, "r");
                        linha = r == null ? linha + 1 : Integer.parseInt(r);
                        coluna = -1;
                        celulas = new ArrayList<>();
                    } else destino.linha(linha, celulas);
                } else if (abre && x.getLocalName().equals("c")) {
                    var r = x.getAttributeValue(null, "r");
                    coluna = r == null ? coluna + 1 : coluna(r);
                    if (coluna >= MAXIMO_DE_COLUNAS) throw new IllegalArgumentException("Colunas a mais");
                    var celula = celula(x);
                    if (celula == null) continue;
                    if (celulas.size() <= coluna) celulas.addAll(Collections.nCopies(coluna + 1 - celulas.size(), null));
                    celulas.set(coluna, celula);
                }
            }
        });
        if (!existe) throw new IOException("Sem a folha");
    }

    /** «AB12» → 27. */
    private static int coluna(String referencia) {
        int n = 0;
        for (int i = 0; i < referencia.length() && Character.isLetter(referencia.charAt(i)); i++) {
            n = n * 26 + Character.getNumericValue(referencia.charAt(i)) - 9;
            if (n > MAXIMO_DE_COLUNAS) break;
        }
        if (n <= 0) throw new IllegalArgumentException("Referência inválida");
        return n - 1;
    }

    private Celula celula(XMLStreamReader x) throws XMLStreamException {
        var tipo = x.getAttributeValue(null, "t");
        String valor = null;
        boolean formula = false;
        for (int e; (e = seguinte(x)) != -1; ) {
            boolean abre = e == XMLStreamConstants.START_ELEMENT;
            switch (x.getLocalName()) {
                case "c" -> {
                    if (abre) throw new XMLStreamException("Célula dentro de outra");
                    return celula(tipo == null ? "n" : tipo, valor, formula);
                }
                case "f" -> formula = true;
                case "v" -> valor = curto(x.getElementText());
                case "is" -> valor = textoRico(x, "is");
                default -> {}
            }
        }
        throw new XMLStreamException("Célula por acabar");
    }

    private Celula celula(String tipo, String valor, boolean formula) {
        if (valor == null || valor.isEmpty())
            return formula && !tipo.equals("str") ? new Celula("A fórmula não tem resultado guardado. Grave o ficheiro no Excel e tente de novo.", Celula.Especie.ERRO) : null;
        return switch (tipo) {
            case "n" -> new Celula(new BigDecimal(Double.parseDouble(valor), PRECISAO).stripTrailingZeros().toPlainString(), Celula.Especie.NUMERO);
            case "s" -> Celula.texto(textos.get(Integer.parseInt(valor.strip())));
            case "e" -> new Celula("A célula tem um erro do Excel.", Celula.Especie.ERRO);
            default -> Celula.texto(valor);
        };
    }
}
