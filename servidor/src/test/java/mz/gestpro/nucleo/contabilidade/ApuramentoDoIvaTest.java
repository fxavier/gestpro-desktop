package mz.gestpro.nucleo.contabilidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import mz.gestpro.nucleo.contabilidade.ApuramentoDoIva.Movimento;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ApuramentoDoIvaTest {
    /** «44331 C 100,00» é um saldo credor de 100,00; separam-se com «;», como as partidas. */
    private static ApuramentoDoIva apurar(String saldos, String creditoAnterior) {
        return ApuramentoDoIva.calcular(partes(saldos).stream().map(ApuramentoDoIvaTest::saldo).toList(), new BigDecimal(creditoAnterior));
    }

    private static Movimento saldo(String texto) {
        var p = texto.split(" ");
        var valor = new BigDecimal(p[2]);
        return p[1].equals("D") ? new Movimento(p[0], valor, BigDecimal.ZERO) : new Movimento(p[0], BigDecimal.ZERO, valor);
    }

    private static List<String> partes(String texto) {
        return Arrays.stream(texto.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static List<String> partidas(ApuramentoDoIva a) {
        return a.partidas().stream().map(p -> p.conta() + " " + p.lado().name().charAt(0) + " " + p.valor()).toList();
    }

    private static String totais(ApuramentoDoIva a) {
        return a.liquidado() + " " + a.dedutivel() + " " + a.regularizacoes() + " " + a.creditoAnterior() + " " + a.saldo();
    }

    /**
     * Os casos de {@code apuramento-iva.test.ts} do gespro, com as partidas por extenso e na ordem dele. Os totais são
     * liquidado, dedutível, regularizações, crédito anterior e saldo.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        ''                                             | 0   | ''                                                                                                                                                  | 0.00 0.00 0.00 0.00 0.00
        44331 C 1600; 44321 D 1000                     | 0   | 44331 D 1600.00; 44321 C 1000.00; 4435 C 600.00; 4435 D 600.00; 4437 C 600.00                                                                       | 1600.00 1000.00 0.00 0.00 600.00
        44331 C 1600; 44332 C 200; 44321 D 500         | 0   | 44331 D 1600.00; 44332 D 200.00; 44321 C 500.00; 4435 C 1300.00; 4435 D 1300.00; 4437 C 1300.00                                                     | 1800.00 500.00 0.00 0.00 1300.00
        44331 C 1600; 44321 D 400; 44322 D 300         | 0   | 44331 D 1600.00; 44321 C 400.00; 44322 C 300.00; 4435 C 900.00; 4435 D 900.00; 4437 C 900.00                                                        | 1600.00 700.00 0.00 0.00 900.00
        44331 C 1000; 44321 D 600                      | 0   | 44331 D 1000.00; 44321 C 600.00; 4435 C 400.00; 4435 D 400.00; 4437 C 400.00                                                                        | 1000.00 600.00 0.00 0.00 400.00
        44331 C 800; 44321 D 1200                      | 0   | 44331 D 800.00; 44321 C 1200.00; 4435 D 400.00; 4438 D 400.00; 4435 C 400.00                                                                        | 800.00 1200.00 0.00 0.00 -400.00
        44331 C 1600; 44321 D 1600                     | 0   | 44331 D 1600.00; 44321 C 1600.00                                                                                                                    | 1600.00 1600.00 0.00 0.00 0.00
        44331 C 1000; 44321 D 800                      | 300 | 44331 D 1000.00; 44321 C 800.00; 4435 C 200.00; 4435 D 300.00; 4438 C 300.00; 4438 D 100.00; 4435 C 100.00                                          | 1000.00 800.00 0.00 300.00 -100.00
        44331 C 1600; 44321 D 1200                     | 100 | 44331 D 1600.00; 44321 C 1200.00; 4435 C 400.00; 4435 D 100.00; 4438 C 100.00; 4435 D 300.00; 4437 C 300.00                                         | 1600.00 1200.00 0.00 100.00 300.00
        44331 C 500; 44321 D 800                       | 300 | 44331 D 500.00; 44321 C 800.00; 4435 D 300.00; 4435 D 300.00; 4438 C 300.00; 4438 D 600.00; 4435 C 600.00                                           | 500.00 800.00 0.00 300.00 -600.00
        44331 C 1000; 44321 D 600; 44342 C 100         | 0   | 44331 D 1000.00; 44321 C 600.00; 44342 D 100.00; 4435 C 500.00; 4435 D 500.00; 4437 C 500.00                                                        | 1000.00 600.00 100.00 0.00 500.00
        44331 C 1000; 44321 D 600; 44341 D 100         | 0   | 44331 D 1000.00; 44321 C 600.00; 44341 C 100.00; 4435 C 300.00; 4435 D 300.00; 4437 C 300.00                                                        | 1000.00 600.00 -100.00 0.00 300.00
        44331 C 1000; 44321 D 600; 44342 C 50; 44341 D 30 | 200 | 44331 D 1000.00; 44321 C 600.00; 44342 D 50.00; 44341 C 30.00; 4435 C 420.00; 4435 D 200.00; 4438 C 200.00; 4435 D 220.00; 4437 C 220.00          | 1000.00 600.00 20.00 200.00 220.00
        44321 D 500                                    | 500 | 44321 C 500.00; 4435 D 500.00; 4435 D 500.00; 4438 C 500.00; 4438 D 1000.00; 4435 C 1000.00                                                         | 0.00 500.00 0.00 500.00 -1000.00
        ''                                             | 300 | 4435 D 300.00; 4438 C 300.00; 4438 D 300.00; 4435 C 300.00                                                                                          | 0.00 0.00 0.00 300.00 -300.00
        """)
    void igualAoGespro(String saldos, String credito, String partidas, String totais) {
        var a = apurar(saldos, credito);
        assertThat(partidas(a)).isEqualTo(partes(partidas));
        assertThat(totais(a)).isEqualTo(totais);
    }

    /** Referência {@code fecho-so-16-4362766.json}: os apuramentos de Janeiro (três versões) e de Março, com os movimentos do balancete. */
    @ParameterizedTest
    @CsvSource({"48.00, 376.00, 328.00", "376.00, 720.00, 344.00", "720.00, 1080.00, 360.00", "0.00, 176.00, 176.00"})
    void igualAosApuramentosDaBancada(BigDecimal debitos, BigDecimal creditos, String imposto) {
        var a = ApuramentoDoIva.calcular(List.of(new Movimento("44331", debitos, creditos)), BigDecimal.ZERO);
        assertThat(partidas(a)).isEqualTo(partes("44331 D %1$s; 4435 C %1$s; 4435 D %1$s; 4437 C %1$s".formatted(imposto)));
        assertThat(totais(a)).isEqualTo(imposto + " 0.00 0.00 0.00 " + imposto);
    }
}
