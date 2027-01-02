package mz.gestpro.faturacao;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mz.gestpro.nucleo.NaturezaDaBase;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/** Folhas A4 escritas de cima para baixo, com a letra embebida. {@code y} é o topo do que vem a seguir. */
final class Papel implements AutoCloseable {
    static final float MARGEM = 40, LARGURA = PDRectangle.A4.getWidth() - 2 * MARGEM, TOPO = PDRectangle.A4.getHeight() - MARGEM, FUNDO = 60;
    static final Color TINTA = new Color(0x111827), SUAVE = new Color(0x6B7280), LINHA = new Color(0xE5E7EB), CABECALHO = new Color(0xF3F4F6), MARCA = new Color(0x1E3A8A);
    /** O fim do título de um ficheiro já marcado: é por aqui que {@link #marcar} sabe que a margem tem metade ocupada. */
    static final String DE_ENSAIO = " (" + NaturezaDaBase.MARCA + ")";
    private static final float CORPO_DE_ENSAIO = 11;
    private static final int INTERROGACAO = '?';
    private static final float AUSENTE = -1;

    final PDDocument documento;
    float y;
    private final PDFont letra;
    private final Map<Integer, Float> larguras = new HashMap<>();
    private PDPageContentStream folha;

    Papel() throws IOException {
        this(new PDDocument());
        novaFolha();
    }

    private Papel(PDDocument documento) throws IOException {
        this.documento = documento;
        try (var ttf = PDFont.class.getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            var fonte = new TTFParser().parse(new RandomAccessReadBuffer(ttf));
            documento.registerTrueTypeFontForClosing(fonte);
            // Sem ligaduras: não se usam, e procurá-las em cada linha era 92% do tempo de um PDF.
            fonte.setEnableGsub(false);
            letra = PDType0Font.load(documento, fonte, true);
        }
    }

    /** Uma cópia do ficheiro com a marca na margem de cima de cada folha, onde o {@link PdfDaFatura} nunca escreve, e no título. */
    static byte[] marcar(byte[] pdf, String marca) throws IOException {
        try (var original = Loader.loadPDF(pdf); var papel = new Papel(original)) {
            var info = original.getDocumentInformation();
            float usada = info.getTitle().endsWith(DE_ENSAIO) ? papel.medir(NaturezaDaBase.MARCA, CORPO_DE_ENSAIO) + 12 : 0;
            info.setTitle(info.getTitle() + " (" + marca + ")");
            for (var pagina : original.getPages()) {
                papel.folha = new PDPageContentStream(original, pagina, AppendMode.APPEND, true, true);
                papel.texto(marca, MARGEM + usada, TOPO + 22, LARGURA - usada, 14, TINTA, true);
                papel.folha.close();
            }
            return papel.gravar();
        }
    }

    void novaFolha() throws IOException {
        if (folha != null) folha.close();
        var pagina = new PDPage(PDRectangle.A4);
        documento.addPage(pagina);
        folha = new PDPageContentStream(documento, pagina);
        y = TOPO;
    }

    /** @return se foi preciso mudar de folha */
    boolean garantir(float altura) throws IOException {
        if (y - altura >= FUNDO) return false;
        novaFolha();
        return true;
    }

    /** Escreve uma linha de texto com o topo em {@code topo}, sem sair de {@code largura}: se não couber, encolhe a letra. */
    void texto(String texto, float x, float topo, float largura, float corpo, Color cor, boolean aDireita) throws IOException {
        var visivel = visivel(texto);
        if (visivel.isEmpty()) return;
        var medida = medir(visivel, corpo);
        if (medida > largura) {
            corpo *= largura / medida;
            medida = largura;
        }
        folha.beginText();
        folha.setFont(letra, corpo);
        folha.setNonStrokingColor(cor);
        folha.newLineAtOffset(aDireita ? x + largura - medida : x, topo - corpo);
        folha.showText(visivel);
        folha.endText();
    }

    /** Várias linhas a partir de {@code topo}. Devolve o topo do que vier a seguir. */
    float paragrafo(String texto, float x, float topo, float largura, float corpo, Color cor) throws IOException {
        for (var linha : partir(texto, largura, corpo)) {
            texto(linha, x, topo, largura, corpo, cor, false);
            topo -= entrelinha(corpo);
        }
        return topo;
    }

    static float entrelinha(float corpo) {
        return corpo * 1.3f;
    }

    void rectangulo(float x, float topo, float largura, float altura, Color cor, boolean cheio) throws IOException {
        folha.addRect(x, topo - altura, largura, altura);
        if (cheio) {
            folha.setNonStrokingColor(cor);
            folha.fill();
        } else {
            folha.setStrokingColor(cor);
            folha.stroke();
        }
    }

    /** Parte por palavras; uma palavra maior do que a largura parte-se onde calhar. As mudanças de linha contam como espaços. */
    List<String> partir(String texto, float largura, float corpo) throws IOException {
        var linhas = new ArrayList<String>();
        var actual = new StringBuilder();
        for (var palavra : Normalizer.normalize(texto, Normalizer.Form.NFC).split("[\\s\\u2028\\u2029]+")) {
            if (palavra.isEmpty()) continue;
            palavra = visivel(palavra);
            if (!actual.isEmpty() && medir(actual + " " + palavra, corpo) > largura) {
                linhas.add(actual.toString());
                actual.setLength(0);
            }
            if (!actual.isEmpty()) actual.append(' ');
            for (var c : palavra.codePoints().toArray()) {
                if (!actual.isEmpty() && medir(actual.toString() + Character.toString(c), corpo) > largura) {
                    linhas.add(actual.toString());
                    actual.setLength(0);
                }
                actual.appendCodePoint(c);
            }
        }
        if (!actual.isEmpty()) linhas.add(actual.toString());
        return linhas;
    }

    /** Fecha, põe o rodapé, o número e a marca de ensaio em cada folha, e devolve o ficheiro. */
    byte[] terminar(String rodape, boolean deEnsaio) throws IOException {
        folha.close();
        int total = documento.getNumberOfPages();
        for (int i = 0; i < total; i++) {
            folha = new PDPageContentStream(documento, documento.getPage(i), AppendMode.APPEND, true, true);
            rectangulo(MARGEM, FUNDO - 12, LARGURA, 0.5f, LINHA, true);
            paragrafo(rodape, MARGEM, FUNDO - 16, LARGURA - 40, 7, SUAVE);
            if (deEnsaio) texto(NaturezaDaBase.MARCA, MARGEM, TOPO + 22, LARGURA, CORPO_DE_ENSAIO, TINTA, false);
            texto((i + 1) + "/" + total, MARGEM + LARGURA - 40, FUNDO - 16, 40, 7, SUAVE, true);
            folha.close();
        }
        return gravar();
    }

    private byte[] gravar() throws IOException {
        var saida = new ByteArrayOutputStream();
        documento.save(saida);
        return saida.toByteArray();
    }

    @Override
    public void close() throws IOException {
        folha.close();
        documento.close();
    }

    private float medir(String texto, float corpo) throws IOException {
        float soma = 0;
        for (var c : texto.codePoints().toArray()) soma += largura(c);
        return soma * corpo / 1000;
    }

    /** «?» no lugar do que a letra não tem e dos caracteres de controlo. */
    private String visivel(String texto) throws IOException {
        var s = new StringBuilder();
        for (var c : texto.codePoints().toArray()) s.appendCodePoint(largura(c) != AUSENTE ? c : INTERROGACAO);
        return s.toString();
    }

    private float largura(int c) throws IOException {
        var sabida = larguras.get(c);
        if (sabida != null) return sabida;
        float largura = AUSENTE;
        if (!Character.isISOControl(c) && Character.getType(c) != Character.SURROGATE)
            try {
                largura = letra.getStringWidth(Character.toString(c));
            } catch (IllegalArgumentException e) {
                // A letra não tem este carácter.
            }
        larguras.put(c, largura);
        return largura;
    }
}
