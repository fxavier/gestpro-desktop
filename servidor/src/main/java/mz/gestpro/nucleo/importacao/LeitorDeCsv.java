package mz.gestpro.nucleo.importacao;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class LeitorDeCsv {
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    private LeitorDeCsv() {}

    static void ler(byte[] conteudo, Destino destino) throws CharacterCodingException {
        var texto = descodificar(conteudo);
        // Nenhum .csv o tem: é outro formato, ou UTF-16.
        if (texto.indexOf('\0') >= 0) throw new IllegalArgumentException("Não é texto");
        var separador = separador(texto);

        List<Celula> celulas = new ArrayList<>();
        var campo = new StringBuilder();
        boolean aspas = false;
        // Aspas a meio de um texto são só um carácter: Tubo 2".
        boolean vazio = true;
        int linha = 1;
        int inicio = 1;
        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            // Uma mudança de linha é \n, \r\n ou, nos Mac antigos, \r. A de \r\n conta-se no \n.
            boolean muda = c == '\n' || c == '\r' && (i + 1 == texto.length() || texto.charAt(i + 1) != '\n');
            if (muda) linha++;
            if (aspas) {
                if (c != '"') campo.append(c);
                else if (i + 1 < texto.length() && texto.charAt(i + 1) == '"') {
                    campo.append(c);
                    i++;
                } else aspas = false;
            } else if (c == '"' && vazio) {
                campo.setLength(0);
                aspas = true;
                vazio = false;
            } else if (c == separador || muda) {
                celulas.add(Celula.texto(campo.toString()));
                campo.setLength(0);
                vazio = true;
                if (muda) {
                    destino.linha(inicio, celulas);
                    celulas = new ArrayList<>();
                    inicio = linha;
                }
            } else {
                campo.append(c);
                vazio &= Character.isWhitespace(c);
            }
        }
        if (aspas) throw new IllegalArgumentException("Aspas por fechar");
        celulas.add(Celula.texto(campo.toString()));
        destino.linha(inicio, celulas);
    }

    private static String descodificar(byte[] conteudo) throws CharacterCodingException {
        try {
            var texto = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(conteudo)).toString();
            return texto.startsWith("\uFEFF") ? texto.substring(1) : texto;
        } catch (CharacterCodingException e) {
            return WINDOWS_1252.newDecoder().decode(ByteBuffer.wrap(conteudo)).toString();
        }
    }

    /** O que mais aparece no cabeçalho, fora das aspas. */
    private static char separador(String texto) {
        var cabecalho = texto.lines().filter(l -> !l.isBlank()).findFirst().orElse("").replaceAll("\"[^\"]*\"", "");
        char melhor = ';';
        for (char s : new char[] {'\t', ','})
            if (vezes(cabecalho, s) > vezes(cabecalho, melhor)) melhor = s;
        return melhor;
    }

    private static long vezes(String texto, char procurado) {
        return texto.chars().filter(c -> c == procurado).count();
    }
}
