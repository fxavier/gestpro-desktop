package mz.gestpro.nucleo.contabilidade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.contabilidade.ApuramentoDoIva.Movimento;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import mz.gestpro.nucleo.DocumentosComIva;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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

    /** No gespro Fevereiro apurava zero, os 96,00 ficavam na 44331 e Março pagava 176,00. */
    @Test
    void umMesSoDeDevolucoesDaCreditoAoSeguinte() {
        var fevereiro = apurar("44331 D 96.00", "0");
        assertThat(partidas(fevereiro)).isEqualTo(partes("44331 C 96.00; 4435 D 96.00; 4438 D 96.00; 4435 C 96.00"));
        assertThat(totais(fevereiro)).isEqualTo("-96.00 0.00 0.00 0.00 -96.00");

        var marco = apurar("44331 C 176.00", "96.00");
        assertThat(partidas(marco)).isEqualTo(partes("44331 D 176.00; 4435 C 176.00; 4435 D 96.00; 4438 C 96.00; 4435 D 80.00; 4437 C 80.00"));
        assertThat(totais(marco)).isEqualTo("176.00 0.00 0.00 96.00 80.00");
    }

    @Test
    void saldaTodasAsContasSejaQualForOSinal() {
        var a = apurar("44331 D 96; 44332 C 16; 44321 C 10; 44341 C 5; 44342 D 3", "20");
        assertThat(partidas(a)).isEqualTo(partes("44331 C 96.00; 44332 D 16.00; 44321 D 10.00; 44341 D 5.00; 44342 C 3.00; "
            + "4435 D 68.00; 4435 D 20.00; 4438 C 20.00; 4438 D 88.00; 4435 C 88.00"));
        assertThat(totais(a)).isEqualTo("-80.00 -10.00 2.00 20.00 -88.00");
    }

    /** O plano aceita lançamentos nas contas-mãe; o gespro não as lê. */
    @Test
    void saldaA4432EA4433SemSubconta() {
        var a = apurar("4433 C 100; 4432 D 30", "0");
        assertThat(partidas(a)).isEqualTo(partes("4433 D 100.00; 4432 C 30.00; 4435 C 70.00; 4435 D 70.00; 4437 C 70.00"));
        assertThat(totais(a)).isEqualTo("100.00 30.00 0.00 0.00 70.00");
    }

    @Test
    void propriedadesComSaldosAoAcaso() {
        var acaso = new Random(20270101);
        for (int i = 0; i < 5000; i++) {
            var mes = new ArrayList<Movimento>();
            for (var conta : List.of("44321", "44322", "44323", "44331", "44332", "44333", "44341", "44342", "4431", "44311", "44312", "44313"))
                if (acaso.nextBoolean()) mes.add(new Movimento(conta, valor(acaso), valor(acaso)));
            Collections.shuffle(mes, acaso);
            var credito = valor(acaso);
            var a = ApuramentoDoIva.calcular(mes, credito);

            var contas = new TreeMap<String, BigDecimal>();
            for (var m : mes) contas.merge(m.conta(), m.debitos().subtract(m.creditos()), BigDecimal::add);
            var suportado = new TreeMap<>(contas.subMap("4431", "4432"));
            contas.keySet().removeAll(suportado.keySet());
            var esperado = contas.values().stream().reduce(credito, BigDecimal::add).negate();
            contas.put("4438", credito);
            var equilibrio = BigDecimal.ZERO;
            for (var p : a.partidas()) {
                assertThat(p.conta()).as("%s", mes).doesNotStartWith("4431");
                assertThat(p.historico()).as("histórico: %s", p).isNotBlank();
                assertThat(p.valor()).as("%s: %s", mes, p).isPositive();
                assertThat(p.valor().scale()).as("%s: %s", mes, p).isLessThanOrEqualTo(2);
                var comSinal = p.lado() == Lado.DEBITO ? p.valor() : p.valor().negate();
                contas.merge(p.conta(), comSinal, BigDecimal::add);
                equilibrio = equilibrio.add(comSinal);
            }
            assertThat(equilibrio).as("débitos = créditos: %s", mes).isZero();
            assertThat(a.saldo()).as("saldo: %s", mes).isEqualByComparingTo(esperado);
            assertThat(a.liquidado().subtract(a.dedutivel()).add(a.regularizacoes()).subtract(a.creditoAnterior())).isEqualByComparingTo(esperado);

            var aPagar = contas.remove("4437");
            var aRecuperar = contas.remove("4438");
            assertThat(aPagar == null ? BigDecimal.ZERO : aPagar.negate()).as("4437: %s", mes).isEqualByComparingTo(esperado.max(BigDecimal.ZERO));
            assertThat(aRecuperar).as("4438: %s", mes).isEqualByComparingTo(esperado.negate().max(BigDecimal.ZERO));
            assertThat(contas).as("%s", mes).allSatisfy((conta, saldo) -> assertThat(saldo).isZero());
        }
    }

    /** Um em cada quatro é zero, e metade dos outros são pequenos, para os saldos também se anularem. */
    private static BigDecimal valor(Random acaso) {
        return BigDecimal.valueOf(acaso.nextInt(4) == 0 ? 0 : acaso.nextLong(acaso.nextBoolean() ? 5 : 100_000_000_000L), 2);
    }

    /** Ignorá-las escondia dinheiro: a 44343 pede o pro rata, e a 4435 e a 4438 só o apuramento as mexe. */
    @ParameterizedTest
    @ValueSource(strings = {"44343", "4434", "443", "4435", "4438", "4421", "411"})
    void recusaOSaldoQueNaoSabeTratar(String conta) {
        for (var lado : List.of(" D ", " C "))
            assertThatThrownBy(() -> apurar("44331 C 100; " + conta + lado + "0.01", "0"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageEndingWith("na conta " + conta);
        // Um apuramento e o seu estorno, no mesmo mês, anulam-se.
        var anulada = List.of(new Movimento(conta, BigDecimal.TEN, BigDecimal.TEN));
        assertThat(ApuramentoDoIva.calcular(anulada, BigDecimal.ZERO).partidas()).isEmpty();
    }

    /** Pagar o IVA do mês anterior, uma liquidação oficiosa e um reembolso não são IVA deste mês, e ficam onde estão. */
    @Test
    void naoMexeNoQueJaEDividaOuReembolso() {
        assertThat(apurar("4436 C 50; 4437 D 328; 44331 C 100; 4439 D 7", "0")).isEqualTo(apurar("44331 C 100", "0"));
    }

    /** O IVA das compras espera na 4431x e vê-se no balancete: não se deduz, nem impede o apuramento. */
    @ParameterizedTest
    @ValueSource(strings = {"4431", "44311", "44312", "44313"})
    void deixaFicarOIvaSuportado(String conta) {
        for (var lado : List.of(" D ", " C ")) {
            assertThat(apurar(conta + lado + "48; 44331 C 100", "20")).isEqualTo(apurar("44331 C 100", "20"));
            var sozinha = apurar(conta + lado + "48", "0");
            assertThat(sozinha.partidas()).isEmpty();
            assertThat(totais(sozinha)).isEqualTo("0.00 0.00 0.00 0.00 0.00");
        }
    }

    @Test
    void recusaValoresInvalidos() {
        for (var valor : List.of("-0.01", "0.001"))
            assertThat(List.<ThrowingCallable>of(() -> apurar("44331 C 100", valor), () -> apurar("44331 C " + valor, "0"), () -> apurar("44331 D " + valor, "0")))
                .allSatisfy(c -> assertThatThrownBy(c).isInstanceOf(IllegalArgumentException.class));
    }

    /** O que a conta das vendas tem e os documentos não explicam, à justa da tolerância e para os dois lados. */
    @ParameterizedTest
    @CsvSource({"C 21.00, 5.00", "C 11.00, -5.00", "C 16.01, ", "C 15.99, ", "C 16.02, 0.02", "C 15.98, -0.02"})
    void divergencia(String lancado, String esperada) {
        var linhas = Apuramentos.linhas(apurar("44331 " + lancado, "0").partidas(), List.of(new DocumentosComIva.BasePorTaxa(new BigDecimal("0.16"), new BigDecimal("100.10"), new BigDecimal("16.00"))));
        assertThat(linhas.get(0).divergencia()).isNull();
        assertThat(linhas.get(1)).satisfies(l -> {
            assertThat(l.base()).isNull();
            assertThat(l.imposto()).isEqualTo(new BigDecimal(lancado.substring(2)).subtract(new BigDecimal("16.00")));
            assertThat(l.divergencia()).isEqualTo(esperada == null ? null : new BigDecimal(esperada));
        });
    }
}
