package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.nucleo.Lancamentos.Lado.CREDITO;
import static mz.gestpro.nucleo.Lancamentos.Lado.DEBITO;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A base é partilhada pelos testes desta classe e nada se apaga: cada um usa o seu diário e mês. */
@TesteDoServidor
@TestPropertySource(properties = "teste.contexto=lancamentos")
class LancamentosTest {
    @Autowired Lancamentos lancamentos;
    @Autowired DSLContext bd;
    @Autowired PlatformTransactionManager gestor;

    @Test
    void gravaTudoOQueRecebe() {
        var documento = UUID.randomUUID();
        var autor = UUID.randomUUID();
        var data = Instant.parse("2026-01-10T10:00:00.123Z");
        var id = registar(new Lancamento("VD", data, "VENDA", "FATURA", documento, "Fatura 1", autor, List.of(
            new Partida("411", DEBITO, new BigDecimal("116.00"), "clientes"),
            new Partida("711", CREDITO, new BigDecimal("100.00"), "vendas"),
            new Partida("44331", CREDITO, new BigDecimal("16.00"), "IVA"))));

        var l = bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(id));
        assertThat(l.getCriadoEm()).isNotNull();
        assertThat(l.intoList()).startsWith(id, "VD", "2026-01", 1, data, "VENDA", "FATURA", documento, "Fatura 1", new BigDecimal("116.00"), autor);
        assertThat(bd.selectFrom(PARTIDA).where(PARTIDA.LANCAMENTO.eq(id)).orderBy(PARTIDA.ORDEM).fetch(p -> p.intoList())).containsExactly(
            List.of(id, 0, "411", "DEBITO", new BigDecimal("116.00"), "clientes"),
            List.of(id, 1, "711", "CREDITO", new BigDecimal("100.00"), "vendas"),
            List.of(id, 2, "44331", "CREDITO", new BigDecimal("16.00"), "IVA"));
    }

    @Test
    void estornarTrocaOsLadosEApontaParaODesfeitoEUmSoSeDesfazUmaVez() {
        var id = registar("CX", "2024-05-10T10:00:00Z");
        var autor = UUID.randomUUID();
        var quando = Instant.parse("2024-06-01T10:00:00Z");
        var contrario = estornar(id, quando, autor);
        var original = bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(id));
        var l = bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(contrario));
        assertThat(List.of(l.getEstorna(), l.getDocumentoId(), l.getDocumentoTipo(), l.getDiario(), l.getPeriodo(), l.getData(), l.getHistorico(), l.getOrigem(), l.getCriadoPor(), l.getValorTotal()))
            .containsExactly(id, id, "Lancamento", "CX", "2024-06", quando, "ESTORNO: " + original.getHistorico(), original.getOrigem(), autor, original.getValorTotal());
        assertThat(partidas(contrario)).isNotEmpty().isEqualTo(partidas(id).stream().map(p -> p.contains("DEBITO") ? p.replace("DEBITO", "CREDITO") : p.replace("CREDITO", "DEBITO")).toList());
        assertThatThrownBy(() -> estornar(id, quando, autor)).hasMessageContaining("estorna");
        assertThatThrownBy(() -> lancamentos.estornar(id, quando, autor)).isInstanceOf(IllegalTransactionStateException.class);
    }

    private List<String> partidas(UUID lancamento) {
        return bd.selectFrom(PARTIDA).where(PARTIDA.LANCAMENTO.eq(lancamento)).orderBy(PARTIDA.ORDEM).fetch(p -> p.getConta() + " " + p.getLado() + " " + p.getValor());
    }

    @Test
    void soAceitaAsContasDeMovimento() {
        assertThat(List.of("711", "71", "71199")).extracting(lancamentos::aceita).containsExactly(true, false, false);
    }

    @Test
    void cadaDiarioECadaMesDeMaputoTemASuaNumeracao() {
        assertThat(numerado(registar("CX", "2026-03-31T21:59:59.999999Z"))).isEqualTo("2026-03/1");
        assertThat(numerado(registar("CX", "2026-03-31T22:00:00Z"))).isEqualTo("2026-04/1");
        assertThat(numerado(registar("CX", "2026-03-01T10:00:00Z"))).isEqualTo("2026-03/2");
        assertThat(numerado(registar("BN", "2026-03-01T10:00:00Z"))).isEqualTo("2026-03/1");
        assertThat(numerado(registar("CX", "2026-12-31T22:00:00Z"))).isEqualTo("2027-01/1");
    }

    /** A base guarda microssegundos e arredonda: sem cuidado, a data gravada passava ao mês seguinte e o período não. */
    @Test
    void osNanossegundosNaoEmpurramADataParaOutroMes() {
        var id = registar("CX", "2025-03-31T21:59:59.999999999Z");
        assertThat(numerado(id)).isEqualTo("2025-03/1");
        assertThat(bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(id)).getData()).isEqualTo("2025-03-31T21:59:59.999999Z");
    }

    @Test
    void cinquentaAoMesmoTempoSemFalhasNemRepetidosMesmoComUmEmCadaCincoDesfeito() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var tarefas = new ArrayList<Callable<UUID>>();
            for (int i = 0; i < 50; i++) {
                boolean falha = i % 5 == 0;
                tarefas.add(() -> new TransactionTemplate(gestor).execute(t -> {
                    var l = simples("OP", "2026-05-15T10:00:00Z", "1.00");
                    lancamentos.exigirPeriodoAberto(l.data(), true);
                    var id = lancamentos.registar(l);
                    if (falha) t.setRollbackOnly();
                    return id;
                }));
            }
            for (var f : executor.invokeAll(tarefas, 60, TimeUnit.SECONDS)) f.get();
        }
        assertThat(bd.select(LANCAMENTO.NUMERO).from(LANCAMENTO).where(LANCAMENTO.DIARIO.eq("OP")).fetch(LANCAMENTO.NUMERO))
            .containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 40).boxed().toList());
    }

    @Test
    void semTransaccaoNaoSeRegista() {
        assertThatThrownBy(() -> lancamentos.registar(simples("SL", "2026-01-10T10:00:00Z", "1.00"))).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void umLancamentoAZeroEAceite() {
        assertThat(numerado(registar(simples("SL", "2026-02-10T10:00:00Z", "0.00")))).isEqualTo("2026-02/1");
    }

    @Test
    void osDefeitosDeQuemChamaSaoRecusadosENaoGastamNumero() {
        recusado("OT", partida("411", DEBITO, "10.00"), partida("711", CREDITO, "9.99"));
        recusado("OT", partida("411", DEBITO, "1.005"), partida("711", CREDITO, "1.005"));
        recusado("OT", partida("411", DEBITO, "-1.00"), partida("711", CREDITO, "-1.00"));
        recusado("OT", partida("411", DEBITO, "1.00"), partida("999", CREDITO, "1.00"));
        recusado("OT", partida("41", DEBITO, "1.00"), partida("711", CREDITO, "1.00"));
        recusado("OT", partida("411", DEBITO, "0.00"));
        recusado("OT");
        recusado("XX", partida("411", DEBITO, "1.00"), partida("711", CREDITO, "1.00"));
        assertThat(numerado(registar("OT", "2026-01-10T10:00:00Z"))).isEqualTo("2026-01/1");
    }

    @Test
    void aBaseRecusaAlterarEApagar() {
        registar("AB", "2026-01-10T10:00:00Z");
        for (var sql : List.of("UPDATE lancamento SET historico = 'x'", "DELETE FROM lancamento", "TRUNCATE lancamento CASCADE",
                "UPDATE partida SET valor = 0", "DELETE FROM partida", "TRUNCATE partida"))
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).hasStackTraceContaining("só aceita acréscimos");
    }

    @Test
    void aBaseRecusaNoCommitUmLancamentoDesequilibradoOuSemPartidas() {
        for (var credito : new String[] {"99.99", null}) {
            var id = UUID.randomUUID();
            recusadoNoCommit(() -> {
                bd.execute("INSERT INTO lancamento (id, diario, periodo, numero, data, origem, documento_tipo, documento_id, historico, valor_total, criado_por, criado_em) "
                    + "VALUES (?, 'EN', '2026-01', 1, '2026-01-10', 'VENDA', 'FATURA', ?, 'x', 100, ?, '2026-01-10')", id, UUID.randomUUID(), UUID.randomUUID());
                if (credito != null) {
                    inserirPartida(id, 0, "DEBITO", "100.00");
                    inserirPartida(id, 1, "CREDITO", credito);
                }
            });
            assertThat(bd.fetchExists(LANCAMENTO, LANCAMENTO.ID.eq(id))).isFalse();
        }
    }

    @Test
    void aBaseRecusaNoCommitPartidasAcrescentadasDepois() {
        var id = registar("EN", "2026-02-10T10:00:00Z");
        recusadoNoCommit(() -> inserirPartida(id, 2, "DEBITO", "5.00"));
        // Mesmo equilibradas entre si, deixavam de bater com o total.
        recusadoNoCommit(() -> {
            inserirPartida(id, 2, "DEBITO", "5.00");
            inserirPartida(id, 3, "CREDITO", "5.00");
        });
        assertThat(bd.fetchCount(PARTIDA, PARTIDA.LANCAMENTO.eq(id))).isEqualTo(2);
    }

    private void recusado(String diario, Partida... partidas) {
        assertThatThrownBy(() -> registar(new Lancamento(diario, Instant.parse("2026-01-10T10:00:00Z"), "VENDA", "FATURA", UUID.randomUUID(), "x",
            UUID.randomUUID(), List.of(partidas)))).as("%s %s", diario, List.of(partidas)).isInstanceOf(IllegalArgumentException.class);
    }

    private void recusadoNoCommit(Runnable insercoes) {
        var inseridas = new boolean[1];
        assertThatThrownBy(() -> new TransactionTemplate(gestor).executeWithoutResult(t -> {
            insercoes.run();
            inseridas[0] = true;
        })).hasStackTraceContaining("desequilibrado");
        assertThat(inseridas[0]).as("só o COMMIT recusa").isTrue();
    }

    private void inserirPartida(UUID lancamento, int ordem, String lado, String valor) {
        bd.execute("INSERT INTO partida (lancamento, ordem, conta, lado, valor, historico) VALUES (?, ?, '411', ?, ?, 'x')", lancamento, ordem, lado, new BigDecimal(valor));
    }

    private static Partida partida(String conta, Lancamentos.Lado lado, String valor) {
        return new Partida(conta, lado, new BigDecimal(valor), "x");
    }

    private static Lancamento simples(String diario, String data, String valor) {
        return new Lancamento(diario, Instant.parse(data), "VENDA", "FATURA", UUID.randomUUID(), "x", UUID.randomUUID(),
            List.of(partida("411", DEBITO, valor), partida("711", CREDITO, valor)));
    }

    private UUID registar(String diario, String data) {
        return registar(simples(diario, data, "1.00"));
    }

    private UUID registar(Lancamento l) {
        return new TransactionTemplate(gestor).execute(t -> {
            lancamentos.exigirPeriodoAberto(l.data(), true);
            return lancamentos.registar(l);
        });
    }

    private UUID estornar(UUID id, Instant quando, UUID autor) {
        return new TransactionTemplate(gestor).execute(t -> {
            lancamentos.exigirPeriodoAberto(quando, true);
            return lancamentos.estornar(id, quando, autor);
        });
    }

    private String numerado(UUID id) {
        var l = bd.fetchSingle(LANCAMENTO, LANCAMENTO.ID.eq(id));
        return l.getPeriodo() + "/" + l.getNumero();
    }
}
