package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.nucleo.Gaveta.Movimento.VENDA;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Cada prova corre com pedidos verdadeiros em simultâneo; as da tranca param uma transacção a meio, para não dependerem da sorte. */
class CaixaConcorrenciaTest extends CenarioDeCaixa {
    @Autowired SessoesDeCaixa sessoes;

    @Test
    void deVariasAberturasNoMesmoTerminalPassaUmaENaoHaBuracosNosNumeros() throws Exception {
        var anterior = feito(201, abrir(admin, abertura(terminal(), "0"))).texto("numero");
        for (int volta = 0; volta < 6; volta++) {
            var t = terminal();
            var r = aoMesmoTempo(6, i -> pedir("POST", "/caixa/sessoes", admin, abertura(t, "100")));
            assertThat(codigos(r)).hasSize(5).containsOnly(TERMINAL_COM_CAIXA_ABERTO);
            var numero = r.stream().filter(x -> x.estado() == 201).map(x -> x.texto("numero")).toList();
            assertThat(numero).containsExactly(SessoesDeCaixaTest.seguinte(anterior));
            anterior = numero.getFirst();
        }
    }

    @Test
    void abrirEDesactivarOTerminalAoMesmoTempoNuncaPassamOsDois() throws Exception {
        for (int volta = 0; volta < 10; volta++) {
            var t = terminal();
            var r = aoMesmoTempo(2, i -> i == 0 ? pedir("POST", "/caixa/sessoes", admin, abertura(t, "1")) : pedir("DELETE", "/terminais-pos/" + t + "/activacao", admin, null));
            assertThat(codigos(r)).hasSize(1).first().isIn(TERMINAL_INACTIVO, TERMINAL_COM_CAIXA_ABERTO);
        }
    }

    @Test
    void sangriasSimultaneasNuncaPassamDoSaldo() throws Exception {
        for (int volta = 0; volta < 4; volta++) {
            var c = aberto(admin, "100");
            var r = aoMesmoTempo(8, i -> sangrar(c, movimento("30")));
            assertThat(codigos(r)).hasSize(5).containsOnly(SALDO_DE_CAIXA_INSUFICIENTE);
            assertThat(contas(consultar(c))).containsExactly("0.00", "90.00", "10.00", null, null);
        }
    }

    @Test
    void oMesmoPedidoAoMesmoTempoFazSeUmaVez() throws Exception {
        for (int volta = 0; volta < 4; volta++) {
            var pedido = abertura(terminal(), "100");
            assertThat(aoMesmoTempo(6, i -> feito(201, pedir("POST", "/caixa/sessoes", admin, pedido)).texto("numero")).stream().distinct()).hasSize(1);
            var c = pedido.get("id").toString();
            var sangria = movimento("40");
            var reforco = movimento("7");
            aoMesmoTempo(12, i -> feito(201, i % 2 == 0 ? sangrar(c, sangria) : reforcar(c, reforco)));
            assertThat(movimentos(c)).containsExactlyInAnyOrder("ABERTURA 100.00", "SANGRIA 40.00", "REFORCO 7.00");
        }
    }

    @Test
    void deVariosFechosAoMesmoTempoPassaUm() throws Exception {
        for (int volta = 0; volta < 4; volta++) {
            var c = aberto(admin, "10");
            var r = aoMesmoTempo(6, i -> i < 5 ? fechar(admin, c, "1" + i) : cancelar(admin, c));
            assertThat(codigos(r)).hasSize(5).containsOnly(SESSAO_CAIXA_FECHADA);
            var ganhou = r.stream().filter(x -> x.estado() == 200).findFirst().orElseThrow();
            assertThat(consultar(c).corpo()).isEqualTo(ganhou.corpo());
            assertThat(movimentos(c)).hasSize(ganhou.texto("estado").equals("FECHADA") ? 2 : 1);
        }
    }

    /** O movimento está gravado mas ainda sem COMMIT: o fecho espera por ele e conta-o. */
    @Test
    void oFechoEsperaPeloMovimentoQueEstaAMeio() throws Exception {
        var c = aberto(admin, "10");
        var registado = new CountDownLatch(1);
        var acabar = new CountDownLatch(1);
        var venda = CompletableFuture.runAsync(() -> emTransaccao(() -> {
            caixas.exigirAberta(UUID.fromString(c), postoDoCaixa(UUID.fromString(c)));
            caixas.registar(UUID.fromString(c), VENDA, new BigDecimal("50"), "x", "Venda", UUID.randomUUID(), UUID.randomUUID());
            registado.countDown();
            esperar(acabar);
        }));
        esperar(registado);
        var fecho = CompletableFuture.supplyAsync(() -> fechar(admin, c, "60"));
        var esperou = esperaPorTranca(fecho);
        acabar.countDown();
        venda.get(20, TimeUnit.SECONDS);
        assertThat(contas(feito(200, fecho.get(20, TimeUnit.SECONDS)))).containsExactly("50.00", "0.00", "60.00", "60.00", "0.00");
        assertThat(esperou).isTrue();
    }

    /** Ao contrário: o fecho está feito mas sem COMMIT, e quem ia mexer no caixa espera e é recusado. */
    @Test
    void oMovimentoEsperaPeloFechoQueEstaAMeio() throws Exception {
        for (var como : List.of("/sangrias", "/reforcos", "sql")) {
            var c = aberto(admin, "10");
            var fechado = new CountDownLatch(1);
            var acabar = new CountDownLatch(1);
            var autor = new UtilizadorAutenticado(UUID.fromString(idDe(admin)), "admin", "Ana", Set.of(), Set.of(), UUID.randomUUID(),
                UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
            var fecho = CompletableFuture.runAsync(() -> emTransaccao(() -> {
                sessoes.fechar(UUID.fromString(c), new BigDecimal("10.00"), null, autor);
                fechado.countDown();
                esperar(acabar);
            }));
            esperar(fechado);
            var movimento = CompletableFuture.supplyAsync(() -> como.equals("sql") ? directo(c) : mover(admin, c, como, movimento("1")).codigo());
            var esperou = esperaPorTranca(movimento);
            acabar.countDown();
            fecho.get(20, TimeUnit.SECONDS);
            assertThat(movimento.get(20, TimeUnit.SECONDS)).as(como).isEqualTo(SESSAO_CAIXA_FECHADA);
            assertThat(movimentos(c)).containsExactlyInAnyOrder("ABERTURA 10.00", "FECHAMENTO 10.00");
            assertThat(esperou).isTrue();
        }
    }

    /** Uma venda tranca primeiro a sessão POS: se o caixa já estivesse trancado quando o gancho corre, dava impasse. */
    @Test
    void oGanchoCorreAntesDeOCaixaFicarTrancadoEOFechoContaOQueEntrouEntretanto() {
        var c = aberto(admin, "10");
        gancho.fazer = () -> CompletableFuture.runAsync(() -> naGaveta(c, VENDA, "5")).orTimeout(5, TimeUnit.SECONDS).join();
        assertThat(contas(feito(200, fechar(admin, c, "15")))).containsExactly("5.00", "0.00", "15.00", "15.00", "0.00");
    }

    @Test
    void oFechoNoMeioDeMuitosMovimentosContaTodosOsQuePassaram() throws Exception {
        for (int volta = 0; volta < 6; volta++) {
            var c = aberto(admin, "100");
            var r = aoMesmoTempo(13, i -> i == 6 ? fechar(admin, c, "100") : i % 2 == 0 ? reforcar(c, movimento("3")) : sangrar(c, movimento("2")));
            assertThat(codigos(r)).allMatch(SESSAO_CAIXA_FECHADA::equals);
            var f = consultar(c);
            assertThat(f.texto("estado")).isEqualTo("FECHADA");
            assertThat(f.texto("totalEntradas")).isEqualTo(soma(c, "REFORCO")).isEqualTo(3 * passaram(r, 0) + ".00");
            assertThat(f.texto("totalSaidas")).isEqualTo(soma(c, "SANGRIA")).isEqualTo(2 * passaram(r, 1) + ".00");
        }
    }

    private String soma(String caixa, String tipo) {
        return movimentos(caixa).stream().filter(m -> m.startsWith(tipo)).map(m -> new BigDecimal(m.split(" ")[1])).reduce(new BigDecimal("0.00"), BigDecimal::add).toPlainString();
    }

    private static long passaram(List<R> r, int resto) {
        return Stream.iterate(resto, i -> i < 13, i -> i + 2).filter(i -> i != 6 && r.get(i).estado() == 201).count();
    }

    private CodigoErro directo(String caixa) {
        try {
            bd.execute(MOVIMENTO_DIRECTO.formatted(caixa));
            return null;
        } catch (RuntimeException e) {
            assertThat(e).hasMessageContaining("não aceita movimentos");
            return SESSAO_CAIXA_FECHADA;
        }
    }

    private static List<CodigoErro> codigos(List<R> respostas) {
        return respostas.stream().map(R::codigo).filter(Objects::nonNull).toList();
    }

    /** Até haver uma ligação desta base parada numa tranca, ou o pedido acabar sem esperar por nenhuma. */
    private boolean esperaPorTranca(CompletableFuture<?> pedido) throws InterruptedException {
        while (!pedido.isDone()) {
            if (bd.fetchSingle("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").get(0, int.class) > 0) return true;
            Thread.sleep(20);
        }
        return false;
    }

    private static void esperar(CountDownLatch sinal) {
        try {
            assertThat(sinal.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
