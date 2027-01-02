package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.nucleo.Lancamentos.Lado.CREDITO;
import static mz.gestpro.nucleo.Lancamentos.Lado.DEBITO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Se um mês aceita um lançamento, e as trancas que o seguram assim. Aqui as linhas inserem-se por SQL, sem as regras de quem apura e fecha, e cada
 * teste desfaz o que fez. O mês é de 2025, já passado, salvo onde se diz o contrário.
 */
@TesteDoServidor
@TestPropertySource(properties = "teste.contexto=periodos")
class PeriodosTest {
    private static final YearMonth MES = YearMonth.of(2025, 3);
    private static final UUID AUTOR = UUID.randomUUID();

    @Autowired Lancamentos lancamentos;
    @Autowired LancamentosNaBase naBase;
    @Autowired Periodos periodos;
    @Autowired Meses meses;
    @Autowired DSLContext bd;
    @Autowired PlatformTransactionManager gestor;

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        // o que há,                 fiscal, não fiscal
        "-,                          -,                   -",
        "apurado 2025-03,            PERIODO_IVA_APURADO, -",
        "apurado 2025-02,            -,                   -",
        "apurado 2025-04,            PERIODO_FECHADO,     PERIODO_FECHADO",  // saltado
        "apurado 2025-03 2025-04,    PERIODO_IVA_APURADO, -",                // não é saltado: tem o seu
        "estornado 2025-03,          -,                   -",
        "estornado 2025-04,          -,                   -",
        "fechado 2025-03,            PERIODO_FECHADO,     PERIODO_FECHADO",
        "fechado 2025-04,            PERIODO_FECHADO,     PERIODO_FECHADO",
        "fechado 2026-01,            PERIODO_FECHADO,     PERIODO_FECHADO",
        "fechado 2025-02,            -,                   -",
        "reaberto 2025-03,           PERIODO_IVA_APURADO, -",                // reabrir não desfaz o apuramento
        "reaberto 2024-12,           -,                   -",
    })
    void oEstadoDizOQueSeAceita(String oQueHa, CodigoErro fiscal, CodigoErro naoFiscal) {
        desfeita(() -> {
            if (oQueHa != null) {
                var partes = oQueHa.split(" ");
                for (int i = 1; i < partes.length; i++) por(partes[0], partes[i]);
            }
            assertThat(lancamentos.aceitaLancamento(em(MES), true)).isEqualTo(fiscal == null);
            assertThat(lancamentos.aceitaLancamento(em(MES), false)).isEqualTo(naoFiscal == null);
            exigir(fiscal, true);
            exigir(naoFiscal, false);
            assertThat(meses.ler().estado(MES)).as("quem consulta vê o mesmo que quem lança").isEqualTo(periodos.estado(MES));
        });
    }

    private void exigir(CodigoErro recusa, boolean fiscal) {
        if (recusa == null) lancamentos.exigirPeriodoAberto(em(MES), fiscal);
        else assertThatThrownBy(() -> lancamentos.exigirPeriodoAberto(em(MES), fiscal)).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(recusa));
    }

    @Test
    void oMesEODeMaputo() {
        desfeita(() -> {
            por("fechado", "2025-03");
            assertThat(lancamentos.aceitaLancamento(Instant.parse("2025-03-31T21:59:59.999Z"), false)).isFalse();
            assertThat(lancamentos.aceitaLancamento(Instant.parse("2025-03-31T22:00:00Z"), false)).isTrue();
        });
    }

    @Test
    void semPerguntarAntesNaoSeLanca() {
        desfeita(() -> assertThatThrownBy(() -> lancamentos.registar(simples(MES, "411", "711"))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Falta tomar o mês"));
        // Perguntar por um mês não serve para outro, e a resposta «não» também não se pode ignorar.
        desfeita(() -> {
            lancamentos.exigirPeriodoAberto(em(MES), false);
            assertThatThrownBy(() -> lancamentos.registar(simples(MES.plusMonths(1), "411", "711"))).isInstanceOf(IllegalStateException.class).hasMessageContaining("2025-04");
        });
        desfeita(() -> {
            por("fechado", "2025-03");
            assertThat(lancamentos.aceitaLancamento(em(MES), false)).isFalse();
            assertThatThrownBy(() -> lancamentos.registar(simples(MES, "411", "711"))).isInstanceOf(IllegalStateException.class).hasMessageContaining("já não aceita");
        });
        desfeita(() -> {
            lancamentos.exigirPeriodoAberto(em(MES), false);
            var id = lancamentos.registar(simples(MES, "411", "711"));
            assertThatThrownBy(() -> lancamentos.estornar(id, em(MES.plusMonths(1)), AUTOR)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Falta tomar o mês");
        });
        assertThatThrownBy(() -> lancamentos.exigirPeriodoAberto(em(MES), false)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> lancamentos.aceitaLancamento(em(MES), false)).isInstanceOf(IllegalTransactionStateException.class);
    }

    /** Quem disser por engano que não é fiscal é apanhado pelas contas. 4431x não é das que o apuramento salda. */
    @ParameterizedTest
    @CsvSource({"44321, false", "44331, false", "44341, false", "44311, true", "711, true"})
    void comOIvaApuradoAsContasDizemSeEFiscal(String conta, boolean passa) {
        desfeita(() -> {
            por("apurado", "2025-03");
            lancamentos.exigirPeriodoAberto(em(MES), false);
            if (passa) lancamentos.registar(simples(MES, "411", conta));
            else assertThatThrownBy(() -> lancamentos.registar(simples(MES, "411", conta))).isInstanceOf(IllegalStateException.class).hasMessageContaining("já não aceita");
        });
    }

    @Test
    void oApuramentoEOEstornoDeleEntramPeloSeuCaminho() {
        desfeita(() -> {
            por("apurado", "2025-03");
            periodos.tomar(MES);
            var id = naBase.registarDoApuramento(simples(MES, "44331", "4437"));
            naBase.estornarDoApuramento(id, em(MES), AUTOR);
        });
        for (var quando : List.of("2025-03", "2025-05")) desfeita(() -> {
            por("fechado", quando);
            periodos.tomar(MES);
            assertThatThrownBy(() -> naBase.registarDoApuramento(simples(MES, "44331", "4437"))).isInstanceOf(IllegalStateException.class);
        });
        desfeita(() -> assertThatThrownBy(() -> naBase.registarDoApuramento(simples(MES, "44331", "4437"))).isInstanceOf(IllegalStateException.class));
    }

    @Test
    void aOrdemDasTrancasConfereSe() {
        var corrente = YearMonth.from(Maputo.dia(Instant.now()));
        desfeita(() -> {
            periodos.partilhar(MES);
            periodos.partilhar(corrente);
            periodos.partilhar(MES);
            assertThat(tomadas()).isEqualTo(3); // as duas de um mês passado e a do corrente
        });
        desfeita(() -> {
            periodos.partilhar(corrente);
            assertThat(tomadas()).as("quem lança hoje não toma periodos:passados").isEqualTo(1);
            assertThatThrownBy(() -> periodos.partilhar(MES)).isInstanceOf(IllegalStateException.class).hasMessageContaining("mais antigo");
        });
        desfeita(() -> {
            periodos.partilhar(MES);
            assertThatThrownBy(() -> periodos.tomar(MES)).isInstanceOf(IllegalStateException.class);
        });
        desfeita(() -> {
            periodos.tomar(MES);
            periodos.partilhar(MES); // o próprio mês já é seu
            assertThatThrownBy(() -> periodos.partilhar(corrente)).isInstanceOf(IllegalStateException.class);
            assertThat(tomadas()).isEqualTo(2);
        });
    }

    /** Um papel do último dia do mês, registado à meia-noite: com outro relógio, o mês que era o corrente passava a pedir periodos:passados já com o caixa preso. */
    @Test
    void oMesCorrenteLeSeUmaSoVezPorTransaccao() {
        var relogio = new Clock() {
            Instant agora = Instant.parse("2025-03-31T21:59:59Z");
            @Override public Instant instant() { return agora; }
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId z) { throw new UnsupportedOperationException(); }
        };
        var daqui = new Periodos(bd, relogio);
        desfeita(() -> {
            daqui.partilhar(YearMonth.of(2025, 4)); // de propósito o seguinte: o de Março pede-se já com o relógio adiantado
            relogio.agora = Instant.parse("2025-03-31T22:00:00Z");
            daqui.partilhar(MES);
            assertThat(tomadas()).as("sem periodos:passados").isEqualTo(2);
            assertThat(daqui.estado(MES)).isEqualTo(Estado.ABERTO);
        });
    }

    @Test
    void quemFechaEsperaPorQuemLancaEQuemLancaVeOFecho() throws Exception {
        try {
            var fecha = new CompletableFuture<?>[1];
            emTransaccao(() -> {
                lancamentos.exigirPeriodoAberto(em(MES), true);
                fecha[0] = CompletableFuture.runAsync(() -> emTransaccao(() -> {
                    periodos.tomar(MES);
                    assertThat(periodos.estado(MES)).isEqualTo(Estado.ABERTO);
                    assertThat(bd.fetchOne("SELECT count(*) FROM lancamento WHERE periodo = '2025-03'").get(0, int.class)).as("vê o que se lançou antes").isEqualTo(1);
                    por("fechado", "2025-03");
                    dormir();
                }));
                ateEsperar(1);
                lancamentos.registar(simples(MES, "411", "711"));
            });
            // Agora ao contrário: quem lança chega a meio do fecho, espera, e a instrução seguinte à tranca já o vê.
            while (!fecha[0].isDone() && bd.fetchOne("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND mode = 'ExclusiveLock' AND granted AND database = (SELECT oid FROM pg_database WHERE datname = current_database())").get(0, int.class) < 2) Thread.onSpinWait();
            assertThatThrownBy(() -> emTransaccao(() -> lancamentos.exigirPeriodoAberto(em(MES), false))).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(CodigoErro.PERIODO_FECHADO));
            fecha[0].get(20, TimeUnit.SECONDS);
        } finally {
            bd.execute("INSERT INTO reabertura_periodo SELECT id, 'fim do teste', ?, now() FROM fecho_periodo", AUTOR);
            bd.execute("INSERT INTO apuramento_iva_estorno SELECT id, NULL, 'fim do teste', ?, now() FROM apuramento_iva", AUTOR);
        }
    }

    // — ferramentas

    private static void dormir() {
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lê noutra ligação: dentro de uma transacção, pg_stat_activity não muda. */
    private void ateEsperar(int quantos) {
        CompletableFuture.runAsync(() -> {
            while (bd.fetchOne("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").get(0, int.class) < quantos) Thread.onSpinWait();
        }).orTimeout(20, TimeUnit.SECONDS).join();
    }

    private int tomadas() {
        return bd.fetchOne("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND pid = pg_backend_pid()").get(0, int.class);
    }

    private void por(String oQue, String mes) {
        var apuramento = UUID.randomUUID();
        bd.execute("INSERT INTO apuramento_iva SELECT ?, ?, count(*) + 1, NULL, 0, 0, 0, 0, 0, true, ?, now() FROM apuramento_iva WHERE periodo = ?", apuramento, mes, AUTOR, mes);
        if (oQue.equals("estornado")) bd.execute("INSERT INTO apuramento_iva_estorno VALUES (?, NULL, 'engano nosso', ?, now())", apuramento, AUTOR);
        if (!oQue.equals("fechado") && !oQue.equals("reaberto")) return;
        var fecho = UUID.randomUUID();
        bd.execute("INSERT INTO fecho_periodo SELECT ?, ?, count(*) + 1, ?, '{}', true, NULL, ?, now() FROM fecho_periodo WHERE periodo = ?", fecho, mes, apuramento, AUTOR, mes);
        if (oQue.equals("reaberto")) bd.execute("INSERT INTO reabertura_periodo VALUES (?, 'engano nosso', ?, now())", fecho, AUTOR);
    }

    private static Instant em(YearMonth mes) {
        return mes.atDay(10).atTime(10, 0).toInstant(ZoneOffset.UTC);
    }

    private static Lancamento simples(YearMonth mes, String debito, String credito) {
        var cem = new BigDecimal("100.00");
        return new Lancamento("OP", em(mes), "VENDA", "FATURA", UUID.randomUUID(), "x", AUTOR, List.of(new Partida(debito, DEBITO, cem, "x"), new Partida(credito, CREDITO, cem, "x")));
    }

    private void emTransaccao(Runnable caso) {
        new TransactionTemplate(gestor).executeWithoutResult(t -> caso.run());
    }

    private void desfeita(Runnable caso) {
        new TransactionTemplate(gestor).executeWithoutResult(t -> {
            t.setRollbackOnly();
            caso.run();
        });
    }
}
