package mz.gestpro.nucleo;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** O dia, o mês e o ano de um documento são sempre os de Maputo, seja qual for o fuso do servidor. */
public final class Maputo {
    public static final ZoneId FUSO = ZoneId.of("Africa/Maputo");

    private Maputo() {}

    public static LocalDate dia(Instant instante) {
        return LocalDate.ofInstant(instante, FUSO);
    }
}
