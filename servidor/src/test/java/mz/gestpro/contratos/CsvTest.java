package mz.gestpro.contratos;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CsvTest {
    @Test
    void cadaTipoTemUmaSoForma() throws Exception {
        var bytes = new ByteArrayOutputStream();
        var csv = new Csv(bytes, List.of("a", "b"));
        csv.linha(Arrays.asList("São João; «5 kg»", "disse \"olá\"\r\ne saiu", "", null));
        csv.linha(List.of(new BigDecimal("-1234.5000"), new BigDecimal("1E+3"), 7, true, false));
        csv.linha(List.of(Instant.parse("2026-12-31T22:00:00Z"), Instant.parse("2027-01-15T09:00:00.123Z"), LocalDate.parse("2027-01-01"), new byte[] {0, (byte) 0xab}));
        csv.acabar();
        assertThat(bytes.toString(StandardCharsets.UTF_8)).isEqualTo("\uFEFFa;b\r\n\"São João; «5 kg»\";\"disse \"\"olá\"\"\r\ne saiu\";\"\";\r\n-1234,5000;1000;7;sim;não\r\n"
            + "2027-01-01T00:00:00+02:00;2027-01-15T11:00:00.123+02:00;2027-01-01;00ab\r\n");
    }

    /** E sabe-se sempre voltar atrás: se começa por plica, tira-se essa e só essa. */
    @Test
    void nenhumTextoViraFormulaENenhumNumeroMuda() {
        for (var perigoso : List.of("=1+1", "+258 84 000 0000", "-5", "@SUM(A1)", "\t=1", "\r=1", "\n=1", "'=1", "'s"))
            assertThat(Csv.celula(perigoso)).isEqualTo("\"'" + perigoso + "\"");
        assertThat(Map.of("a=1", Csv.celula("a=1"), " -5", Csv.celula(" -5"))).allSatisfy((antes, depois) -> assertThat(depois).isEqualTo("\"" + antes + "\""));
        assertThat(Csv.celula(new BigDecimal("-5.00"))).isEqualTo("-5,00");
    }
}
