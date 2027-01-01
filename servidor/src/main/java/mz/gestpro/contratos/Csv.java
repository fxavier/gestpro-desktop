package mz.gestpro.contratos;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.jooq.JSONB;

/**
 * Os CSV que saem daqui, todos iguais: UTF-8 com BOM, «;» e vírgula decimal, que é o que um Excel em português abre com dois
 * cliques e o que a importação aceita (docs/contratos/exportacao.md).
 */
public final class Csv {
    private static final ZoneId MAPUTO = ZoneId.of("Africa/Maputo");
    /** O que faz uma folha de cálculo ler a célula como fórmula. A plica também, para se saber sempre qual se acrescentou. */
    private static final String PERIGOSOS = "=+-@\t\r\n'";

    private final Writer saida;

    public Csv(OutputStream saida, List<String> colunas) throws IOException {
        this.saida = new BufferedWriter(new OutputStreamWriter(saida, StandardCharsets.UTF_8));
        this.saida.write('\uFEFF');
        this.saida.write(String.join(";", colunas));
        this.saida.write("\r\n");
    }

    public void linha(Iterable<?> valores) throws IOException {
        var separador = "";
        for (var valor : valores) {
            saida.write(separador);
            saida.write(celula(valor));
            separador = ";";
        }
        saida.write("\r\n");
    }

    /** Passa o que falta, sem fechar o que recebeu. */
    public void acabar() throws IOException {
        saida.flush();
    }

    /** Só o texto leva aspas e protecção: um número negativo continua a ser um número. */
    static String celula(Object valor) {
        return switch (valor) {
            case null -> "";
            case BigDecimal n -> n.toPlainString().replace('.', ',');
            case Number n -> n.toString();
            case Boolean b -> b ? "sim" : "não";
            case Instant i -> DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(i.atZone(MAPUTO));
            case LocalDate d -> d.toString();
            case UUID u -> u.toString();
            case byte[] b -> HexFormat.of().formatHex(b);
            case JSONB j -> texto(j.data());
            default -> texto(valor.toString());
        };
    }

    private static String texto(String texto) {
        var protegido = !texto.isEmpty() && PERIGOSOS.indexOf(texto.charAt(0)) >= 0 ? "'" + texto : texto;
        return '"' + protegido.replace("\"", "\"\"") + '"';
    }
}
