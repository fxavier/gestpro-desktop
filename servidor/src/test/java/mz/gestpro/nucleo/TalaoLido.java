package mz.gestpro.nucleo;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Faz de impressora: lê os octetos um a um e recusa o que não conhece. Foi escrito a partir do manual ESC/POS da Epson, e não do
 * código que os compõe.
 *
 * @param legivel  o papel, com os comandos entre parênteses rectos
 * @param linhas   só o que se lê no papel
 * @param gaveta   quantos impulsos
 * @param maiorLinha em octetos, que são colunas
 */
public record TalaoLido(String legivel, List<String> linhas, int gaveta, int cortes, List<Integer> paginas, int maiorLinha) {

    public static TalaoLido de(String base64, String pagina) {
        return de(Base64.getDecoder().decode(base64), pagina);
    }

    public static TalaoLido de(byte[] octetos, String pagina) {
        var legivel = new StringBuilder();
        var linhas = new ArrayList<String>();
        var linha = new StringBuilder();
        var paginas = new ArrayList<Integer>();
        int gaveta = 0, cortes = 0, maior = 0;
        for (int i = 0; i < octetos.length; i++) {
            int b = octetos[i] & 0xff;
            if (b == '\n') {
                maior = Math.max(maior, linha.length());
                linhas.add(linha.toString());
                linha.setLength(0);
                legivel.append('\n');
            } else if (b >= 0x20 && b != 0x7f) {
                var c = new String(octetos, i, 1, Charset.forName(pagina));
                linha.append(c);
                legivel.append(c);
            } else {
                var comando = comando(octetos, i);
                if (comando.nome().equals("gaveta")) gaveta++;
                if (comando.nome().equals("corte")) cortes++;
                if (comando.nome().startsWith("página ")) paginas.add(octetos[i + 2] & 0xff);
                legivel.append('[').append(comando.nome()).append(']');
                i += comando.octetos() - 1;
            }
        }
        assertThat(linha).as("acaba numa linha inteira").isEmpty();
        return new TalaoLido(legivel.toString(), linhas, gaveta, cortes, paginas, maior);
    }

    private record Comando(String nome, int octetos) {}

    private static Comando comando(byte[] o, int i) {
        var resto = new String(o, i, Math.min(5, o.length - i), StandardCharsets.ISO_8859_1);
        if (resto.startsWith("\u001b@")) return new Comando("início", 2);
        if (resto.startsWith("\u001bt")) return new Comando("página " + (resto.charAt(2) & 0xff), 3);
        if (resto.startsWith("\u001bE\u0001")) return new Comando("negrito", 3);
        if (resto.startsWith("\u001bE\u0000")) return new Comando("normal", 3);
        if (resto.startsWith("\u001bp\u0000")) return new Comando("gaveta", 5);
        if (resto.startsWith("\u001dVB")) return new Comando("corte", 4);
        throw new AssertionError("Comando desconhecido no octeto " + i + ": " + resto.chars().mapToObj("%02x"::formatted).collect(Collectors.joining(" ")));
    }

    /** O texto corrido, para procurar o que possa ter ficado partido em duas linhas. */
    public String corrido() {
        return String.join(" ", linhas).replaceAll("\\s+", " ");
    }
}
