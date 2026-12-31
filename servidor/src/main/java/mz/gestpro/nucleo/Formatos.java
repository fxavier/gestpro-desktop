package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Como se escrevem números e datas no papel: no PDF e nos talões. */
public final class Formatos {
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/uuuu"), MOMENTO = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm").withZone(Maputo.FUSO);
    private static final BigDecimal CINCO_ALGARISMOS = new BigDecimal("9999.995");

    private Formatos() {}

    /** Como o gespro: duas casas, vírgula, e espaço nos milhares só a partir de cinco algarismos. */
    public static String numero(BigDecimal valor) {
        return escrever(valor, 2);
    }

    /** As casas que tiver, no mínimo duas. */
    public static String quantidade(BigDecimal valor) {
        return escrever(valor, Math.max(2, valor.stripTrailingZeros().scale()));
    }

    public static String percentagem(BigDecimal taxa) {
        return taxa.movePointRight(2).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    public static String dia(Instant instante) {
        return DIA.format(Maputo.dia(instante));
    }

    public static String momento(Instant instante) {
        return MOMENTO.format(instante);
    }

    private static String escrever(BigDecimal valor, int casas) {
        var simbolos = new DecimalFormatSymbols(Locale.ROOT);
        simbolos.setDecimalSeparator(',');
        simbolos.setGroupingSeparator('\u00a0');
        var formato = new DecimalFormat((valor.abs().compareTo(CINCO_ALGARISMOS) < 0 ? "0." : "#,##0.") + "0".repeat(casas), simbolos);
        formato.setRoundingMode(RoundingMode.HALF_UP);
        return formato.format(valor);
    }
}
