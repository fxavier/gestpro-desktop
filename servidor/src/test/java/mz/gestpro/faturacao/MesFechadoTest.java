package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import mz.gestpro.nucleo.DocumentosComIva;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * Cada operação da Faturação que lança pergunta pelo seu mês antes de prender o caixa e as séries. Aqui os fechos
 * inserem-se por SQL, também para meses que a API não deixa fechar. Hoje é 15 de Junho, e o mês que já passou é Maio.
 */
@TestPropertySource(properties = {"teste.contexto=mes-fechado", "teste.inicio=2026-06-15T08:00:00Z"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MesFechadoTest extends CenarioComDinheiro {
    private static final Instant HOJE = em("2026-06-15T07:00:00Z"), MAIO = em("2026-05-20T10:00:00Z");

    @Autowired DocumentosComIva documentos;

    private Map<String, Object> de116(Instant emissao) {
        return fatura("dataEmissao", emissao, "dataVencimento", em("2026-07-30T10:00:00Z"), "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100")));
    }

    private Map<String, Object> papel(String dia, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "numero", "A/" + unico(), "cliente", cliente, "dataEmissao", dia, "dataVencimento", "2026-07-30", "total", "116.00",
            "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100"))), mudancas);
    }

    private R registar(Map<String, Object> papel) {
        return pedir("POST", "/faturas/contingencia", admin, papel);
    }

    private R cancelar(String notas, Object id) {
        return pedir("POST", "/" + notas + "/" + id + "/cancelamento", admin, Map.of("motivo", "Engano nosso"));
    }

    private R anular(Object recebimento) {
        return pedir("POST", "/recebimentos/" + recebimento + "/anulacao", admin, Map.of("motivo", "Engano nosso", "sessaoCaixa", caixa));
    }

    private void apurar(String mes) {
        bd.execute("INSERT INTO apuramento_iva VALUES (gen_random_uuid(), ?, 1, NULL, 0, 0, 0, 0, 0, true, ?, now())", mes, autor);
    }

    private void fechar(String mes) {
        bd.execute("INSERT INTO fecho_periodo SELECT gen_random_uuid(), periodo, 1, id, '{}', true, NULL, por, em FROM apuramento_iva WHERE periodo = ?", mes);
    }

    @Test
    void comOIvaApuradoSoPassaOQueNaoEFiscal() {
        var fatura = emitida(de116(MAIO)).texto("id");
        var paga = emitida(de116(MAIO)).texto("id");
        var recebimento = recebido(paga, recebimento("116", "recebidoEm", MAIO)).texto("id");
        var credito = creditada(nota(paga, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
        var porCancelar = creditada(nota(fatura, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "0.25")))).texto("id");
        var debito = debitada(debito("dataEmissao", MAIO)).texto("id");
        apurar("2026-05");

        recusa(PERIODO_IVA_APURADO, () -> emitir(de116(MAIO)));
        recusa(PERIODO_IVA_APURADO, () -> debitar(debito("dataEmissao", MAIO)));
        recusa(PERIODO_IVA_APURADO, () -> creditar(nota(fatura, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "0.25")))));
        recusa(PERIODO_IVA_APURADO, () -> registar(papel("2026-05-20")));
        // Cancelar lança hoje, mas o IVA da nota já está apurado no mês dela.
        recusa(NC_PERIODO_IVA_APURADO, () -> cancelar("notas-credito", porCancelar));
        recusa(ND_PERIODO_IVA_APURADO, () -> cancelar("notas-debito", debito));

        recebido(fatura, recebimento("10", "recebidoEm", MAIO));
        assertThat(liquidar(credito, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(anular(recebido(fatura, recebimento("10", "recebidoEm", MAIO)).texto("id")).estado()).isEqualTo(200);
        assertThat(recebimento).isNotNull();

        fechar("2026-05");
        recusa(PERIODO_FECHADO, () -> emitir(de116(MAIO)));
        recusa(PERIODO_FECHADO, () -> debitar(debito("dataEmissao", MAIO)));
        recusa(PERIODO_FECHADO, () -> creditar(nota(fatura, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "0.25")))));
        recusa(PERIODO_FECHADO, () -> registar(papel("2026-05-20")));
        recusa(PERIODO_FECHADO, () -> receber(fatura, recebimento("10", "recebidoEm", MAIO)));
        recusa(NC_PERIODO_IVA_APURADO, () -> cancelar("notas-credito", porCancelar));
        recusa(ND_PERIODO_IVA_APURADO, () -> cancelar("notas-debito", debito));
        // O de hoje continua: o mês em que se recebeu já passou, mas o contrário lança-se agora.
        var outro = recebido(fatura, recebimento("10", "recebidoEm", HOJE)).texto("id");
        assertThat(anular(outro).estado()).isEqualTo(200);
        emitida(de116(HOJE));
        assertThat(registar(papel("2026-06-02")).estado()).isEqualTo(201);
    }

    /** O mês em que se está não se fecha. Serve para provar que também os que lançam com a data de hoje perguntam. */
    @Test
    void comOMesDeHojeFechadoNadaSeLanca() {
        var fatura = emitida(de116(HOJE)).texto("id");
        var porPagar = emitida(de116(HOJE)).texto("id");
        var recebimento = recebido(fatura, recebimento("116", "recebidoEm", HOJE)).texto("id");
        var credito = creditada(nota(fatura, "dataEmissao", HOJE, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
        var debito = debitada(debito("dataEmissao", HOJE)).texto("id");
        apurar("2026-06");
        fechar("2026-06");

        recusa(PERIODO_FECHADO, () -> emitir(de116(HOJE)));
        recusa(PERIODO_FECHADO, () -> debitar(debito("dataEmissao", HOJE)));
        recusa(PERIODO_FECHADO, () -> creditar(nota(fatura, "dataEmissao", HOJE, "linhas", List.of(aCreditar(0, "0.25")))));
        recusa(PERIODO_FECHADO, () -> receber(porPagar, recebimento("10", "recebidoEm", HOJE)));
        recusa(PERIODO_FECHADO, () -> pedir("POST", "/notas-debito/" + debito + "/recebimentos", admin, recebimento("116", "recebidoEm", HOJE)));
        recusa(PERIODO_FECHADO, () -> anular(recebimento));
        recusa(PERIODO_FECHADO, () -> liquidar(credito, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)));
        recusa(NC_PERIODO_IVA_APURADO, () -> cancelar("notas-credito", credito));
        recusa(ND_PERIODO_IVA_APURADO, () -> cancelar("notas-debito", debito));
    }

    /**
     * Apurar um mês fecha os saltados antes dele; estorná-lo reabre-os. O mês de hoje não se pode recusar com o da nota aberto, porque
     * fecha com ele os anteriores: o 200 do fim prova que também se tomou, senão o lançamento do estorno falhava como defeito.
     */
    @Test
    void umaNotaDeUmMesSaltadoSoSeCancelaQuandoEleReabre() {
        var debito = debitada(debito("dataEmissao", HOJE)).texto("id");
        relogio.agora = em("2026-07-03T10:00:00Z");
        admin = entrar("admin");
        var antes = retrato();
        bd.execute("INSERT INTO apuramento_iva VALUES (gen_random_uuid(), '2026-07', 1, NULL, 0, 0, 0, 0, 0, true, ?, now())", autor);
        // Junho ficou saltado, e por isso fechado para quem lança.
        assertThat(cancelar("notas-debito", debito).codigo()).isEqualTo(ND_PERIODO_IVA_APURADO);
        apurar("2026-06");
        assertThat(cancelar("notas-debito", debito).codigo()).isEqualTo(ND_PERIODO_IVA_APURADO);
        bd.execute("INSERT INTO apuramento_iva_estorno SELECT id, NULL, 'motivo certo', por, em FROM apuramento_iva WHERE periodo = '2026-06'");
        assertThat(cancelar("notas-debito", debito).codigo()).as("Junho voltou a ficar saltado").isEqualTo(ND_PERIODO_IVA_APURADO);
        assertThat(retrato()).isEqualTo(antes);
        bd.execute("INSERT INTO apuramento_iva_estorno SELECT id, NULL, 'motivo certo', por, em FROM apuramento_iva WHERE periodo = '2026-07'");
        assertThat(cancelar("notas-debito", debito).estado()).isEqualTo(200);
    }

    @Test
    void umPapelComDinheiroPedeOMesDelePrimeiroEODeHojeDepois() {
        var dinheiro = List.of(Map.of("id", UUID.randomUUID(), "valor", "116", "recebidoEm", HOJE, "meio", "DINHEIRO", "sessaoCaixa", caixa));
        assertThat(registar(papel("2026-05-20", "recebimentos", dinheiro)).estado()).isEqualTo(201);
        apurar("2026-06");
        fechar("2026-06");
        // Maio também fecha, porque Junho fechou: é a data do papel que recusa.
        recusa(PERIODO_FECHADO, () -> registar(papel("2026-05-20")));
    }

    @Test
    void umRecebimentoDeUmMesPassadoEsperaPeloFechoDeleSemPrenderOCaixa() throws Exception {
        var fatura = emitida(de116(MAIO)).texto("id");
        var pedido = new CompletableFuture<?>[1];
        transaccao.executeWithoutResult(t -> {
            bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('periodos:passados', 0)), pg_advisory_xact_lock(hashtextextended('periodo:2026-05', 0))");
            // Hoje não espera por Maio.
            recebido(fatura, recebimento("10", "recebidoEm", HOJE));
            emitida(de116(HOJE));

            pedido[0] = CompletableFuture.supplyAsync(() -> receber(fatura, recebimento("20", "recebidoEm", MAIO)));
            ateEsperar(pedido[0]);
            assertThat(bd.fetch("SELECT id FROM sessao_caixa WHERE id = ? FOR UPDATE NOWAIT", caixa)).as("o caixa está livre").hasSize(1);
        });
        assertThat(((R) pedido[0].get(20, TimeUnit.SECONDS)).estado()).isEqualTo(201);
    }

    /** Lê noutra ligação: dentro de uma transacção, pg_stat_activity não muda. */
    private void ateEsperar(CompletableFuture<?> pedido) {
        CompletableFuture.runAsync(() -> {
            while (bd.fetchOne("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").get(0, int.class) == 0) {
                assertThat(pedido.isDone()).as("acabou sem esperar").isFalse();
                Thread.onSpinWait();
            }
        }).orTimeout(20, TimeUnit.SECONDS).join();
    }

    /** O que o apuramento vai comparar com as contas: por isso o oráculo são as contas. */
    @Test
    void aBasePorTaxaSegueOsLancamentosTambemComUmCancelamentoNoutroMes() {
        var fatura = emitida(fatura("dataEmissao", MAIO, "dataVencimento", em("2026-07-30T10:00:00Z"))).texto("id"); // 4855,00 a 16% e 750,00 isentos
        creditada(nota(fatura, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "1"))));
        var credito = creditada(nota(fatura, "dataEmissao", MAIO, "linhas", List.of(aCreditar(0, "2")))).texto("id");
        var debito = debitada(debito("dataEmissao", MAIO)).texto("id");
        debitada(debito("dataEmissao", em("2026-05-31T22:00:00Z"))); // já é Junho em Maputo
        assertThat(registar(papel("2026-05-31")).estado()).isEqualTo(201);

        // 4855 − 485,50 − 971 + 100 + 100
        assertThat(bases("2026-05")).containsExactly("0.16 3598.50 575.76", "0 750.00 0.00");
        assertThat(bases("2026-06")).containsExactly("0.16 100.00 16.00");
        assertThat(cancelar("notas-credito", credito).estado()).isEqualTo(200);
        assertThat(cancelar("notas-debito", debito).estado()).isEqualTo(200);
        assertThat(bases("2026-05")).as("o mês da nota não muda").containsExactly("0.16 3598.50 575.76", "0 750.00 0.00");
        assertThat(bases("2026-06")).containsExactly("0.16 971.00 155.36");
        assertThat(bases("2026-04")).isEmpty();
    }

    private List<String> bases(String mes) {
        var b = documentos.basePorTaxa(YearMonth.parse(mes));
        assertThat(b.stream().map(DocumentosComIva.BasePorTaxa::iva).reduce(BigDecimal.ZERO, BigDecimal::add)).as("o IVA lançado em %s", mes).isEqualByComparingTo(
            bd.fetchSingle("SELECT coalesce(sum(CASE lado WHEN 'CREDITO' THEN valor ELSE -valor END), 0) FROM partida JOIN lancamento l ON l.id = lancamento WHERE conta LIKE '443%' AND l.periodo = ?", mes)
                .get(0, BigDecimal.class));
        return b.stream().map(x -> x.taxa().stripTrailingZeros().toPlainString() + " " + x.base() + " " + x.iva()).toList();
    }
}
