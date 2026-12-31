package mz.gestpro.nucleo;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;

/**
 * Um papel para uma impressora de talões, em octetos ESC/POS. Cada módulo compõe os seus; aqui está só o que é da impressora:
 * largura, letras que ela tem, corte e gaveta. Os centros e as margens fazem-se com espaços, para nenhuma linha depender dela.
 */
public final class Talao {
    /** @param numero o que a impressora lhe dá em {@code ESC t}: depende do modelo */
    public record PaginaDeCodigo(String nome, int numero) {
        private static final Set<String> CONHECIDAS = Set.of("windows-1252", "IBM00858", "IBM860", "IBM850");

        public PaginaDeCodigo {
            if (nome == null || !CONHECIDAS.contains(nome) || numero < 0 || numero > 255) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        }
    }

    /** A impressora do Posto, tal como a interface a manda em cada pedido (docs/contratos/ligacao-nativa.md). */
    public record Impressora(int colunas, PaginaDeCodigo paginaDeCodigo) {
        private static final Set<Integer> LARGURAS = Set.of(32, 42, 48);

        public Impressora {
            if (!LARGURAS.contains(colunas) || paginaDeCodigo == null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        }
    }

    public record Octetos(byte[] conteudo) {}

    private static final char ESC = 0x1b, GS = 0x1d, FIXO = '\u00a0';
    private static final String INICIO = ESC + "@", GAVETA = ESC + "p\u0000\u0019\u00fa", CORTE = GS + "VB\u0000", NEGRITO = ESC + "E\u0001", NORMAL = ESC + "E\u0000";
    /** Só para o que falte na página: cada uma tem umas e não outras. O resto perde o acento ou sai «?». */
    private static final Map<Integer, String> EQUIVALENTES = Map.ofEntries(Map.entry((int) '–', "-"), Map.entry((int) '—', "-"), Map.entry((int) '−', "-"), Map.entry((int) '‘', "'"),
        Map.entry((int) '’', "'"), Map.entry((int) '“', "\""), Map.entry((int) '”', "\""), Map.entry((int) '„', "\""), Map.entry((int) '…', "..."), Map.entry((int) '•', "*"),
        Map.entry((int) '€', "EUR"), Map.entry((int) '×', "x"), Map.entry((int) 'ø', "o"), Map.entry((int) 'Ø', "O"));

    private final ByteArrayOutputStream saida = new ByteArrayOutputStream();
    private final int colunas;
    private Charset pagina;
    private CharsetEncoder letras;

    public Talao(Impressora impressora) {
        colunas = impressora.colunas();
        mudarPara(impressora.paginaDeCodigo());
    }

    /** Só o impulso, para uma sangria ou um reforço: a impressora abre a gaveta e não gasta papel. */
    public static byte[] soGaveta() {
        return octetos(INICIO + GAVETA);
    }

    public void mudarPara(PaginaDeCodigo nova) {
        pagina = Charset.forName(nova.nome());
        letras = pagina.newEncoder();
        comando(ESC + "t" + (char) nova.numero());
    }

    public void texto(String texto) {
        partir(texto).forEach(this::linha);
    }

    public void centrado(String texto) {
        for (var l : partir(texto)) linha(" ".repeat((colunas - l.length()) / 2) + l);
    }

    public void destacado(Runnable partes) {
        comando(NEGRITO);
        partes.run();
        comando(NORMAL);
    }

    /** Um valor encostado à direita. Se não couber ao lado do nome, fica na linha de baixo. */
    public void par(String nome, String valor) {
        var linhas = partir(nome);
        var direita = partir(valor);
        if (direita.size() == 1 && linhas.getLast().length() + 1 + direita.getFirst().length() <= colunas) {
            var esquerda = linhas.removeLast();
            direita.set(0, esquerda + " ".repeat(colunas - esquerda.length() - direita.getFirst().length()) + direita.getFirst());
        }
        linhas.forEach(this::linha);
        for (var d : direita) linha(" ".repeat(colunas - d.length()) + d);
    }

    public void separador() {
        linha("-".repeat(colunas));
    }

    public void espaco() {
        linha("");
    }

    /** Acaba com o corte. O impulso vai à frente: a gaveta abre enquanto o papel sai. */
    public byte[] terminar(boolean abrirGaveta) {
        var tudo = new ByteArrayOutputStream();
        tudo.writeBytes(octetos(abrirGaveta ? INICIO + GAVETA : INICIO));
        tudo.writeBytes(saida.toByteArray());
        tudo.writeBytes(octetos(CORTE));
        return tudo.toByteArray();
    }

    private void linha(String texto) {
        saida.writeBytes(texto.replace(FIXO, ' ').getBytes(pagina));
        saida.write('\n');
    }

    private void comando(String comando) {
        saida.writeBytes(octetos(comando));
    }

    private static byte[] octetos(String comando) {
        return comando.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    /** Por palavras; uma maior do que a linha parte-se onde calhar. O espaço dos milhares não separa. Devolve pelo menos uma linha. */
    private List<String> partir(String texto) {
        var linhas = new ArrayList<String>();
        var actual = new StringBuilder();
        for (var palavra : Normalizer.normalize(texto, Normalizer.Form.NFC).split("[\\s\\u2028\\u2029]+")) {
            var resto = visivel(palavra);
            if (resto.isEmpty()) continue;
            if (!actual.isEmpty() && actual.length() + 1 + resto.length() > colunas) {
                linhas.add(actual.toString());
                actual.setLength(0);
            }
            if (!actual.isEmpty()) actual.append(' ');
            for (; resto.length() > colunas; resto = resto.substring(colunas)) linhas.add(resto.substring(0, colunas));
            actual.append(resto);
        }
        if (!actual.isEmpty() || linhas.isEmpty()) linhas.add(actual.toString());
        return linhas;
    }

    /** Um octeto por carácter, e nunca um de controlo: um nome não pode dar ordens à impressora. */
    private String visivel(String palavra) {
        var s = new StringBuilder();
        palavra.codePoints().forEach(c -> s.append(visivel(c)));
        return s.toString();
    }

    private String visivel(int c) {
        if (Character.isISOControl(c)) return "?";
        if (Character.getType(c) == Character.SPACE_SEPARATOR) return String.valueOf(FIXO);
        var letra = Character.toString(c);
        if (letras.canEncode(letra)) return letra;
        if (EQUIVALENTES.containsKey(c)) return EQUIVALENTES.get(c);
        var semAcento = Normalizer.normalize(letra, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return letras.canEncode(semAcento) && semAcento.codePoints().noneMatch(Character::isISOControl) ? semAcento : "?";
    }
}
