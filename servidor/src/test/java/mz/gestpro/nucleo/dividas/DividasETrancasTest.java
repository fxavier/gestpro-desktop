package mz.gestpro.nucleo.dividas;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.dividas.MeiosDePagamento.Meio;
import org.jooq.ExecuteListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** A ordem das trancas (docs/contratos/servidor.md), e o que se lê enquanto outro escreve. Cada teste prende uma coisa e vê o que o pedido, parado nela, já tomou. */
class DividasETrancasTest extends CenarioDeDividas {
    @Autowired Pagamentos pagamentos;
    @Autowired SaldosDasContas saldos;
    @Autowired TransactionTemplate transaccao;

    /** Corre o pedido com isto preso, e confere o resto enquanto ele espera. */
    private R parado(Runnable prender, Supplier<R> pedido, Runnable entretanto) throws Exception {
        var r = new CompletableFuture<R>();
        transaccao.executeWithoutResult(t -> {
            prender.run();
            r.completeAsync(pedido);
            esperarPorTrancas(1);
            entretanto.run();
        });
        return r.get(20, TimeUnit.SECONDS);
    }

    /** Noutra ligação: dentro de uma transacção, pg_stat_activity não muda. */
    private void esperarPorTrancas(int quantas) {
        var prazo = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        var esperaram = CompletableFuture.supplyAsync(() -> {
            while (System.nanoTime() < prazo)
                if (Integer.parseInt(ler("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").getFirst()) >= quantas) return true;
            return false;
        }).join();
        assertThat(esperaram).as("%d à espera de uma tranca", quantas).isTrue();
    }

    private void prender(String chave) {
        bd.fetch("SELECT pg_advisory_xact_lock(" + chave + ")");
    }

    @Test
    void quemPagaEmDinheiroEsperaPeloMesSemPrenderOCaixa() throws Exception {
        var caixa = abrirCaixa("500");
        var id = registada(conta()).texto("id");
        var r = parado(() -> prender("hashtextextended('periodo:2027-01', 0)"), () -> pagar(id, emDinheiro("1", caixa)),
            () -> assertThat(bd.fetch("SELECT id FROM sessao_caixa WHERE id = ?::uuid FOR UPDATE NOWAIT", caixa)).as("o caixa está livre").hasSize(1));
        feito(201, r);
    }

    @Test
    void quemRegistaEsperaPelasTaxasSemPrenderOMes() throws Exception {
        var r = parado(() -> prender("hashtext('nucleo:taxas')"), () -> registar(factura("FT " + unico(), List.of("0.16 100 16"))),
            () -> assertThat(ler("SELECT pg_try_advisory_xact_lock(hashtextextended('periodo:2027-01', 0))")).as("o mês está livre").containsExactly("true"));
        feito(201, r);
    }

    /** A conta guarda o nome do fornecedor: se alguém o estiver a mudar, é o novo. */
    @Test
    void oFornecedorLeSeDepoisDeTrancado() throws Exception {
        var ficha = Map.of("codigo", "F" + unico(), "nome", "Nome Novo", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30);
        var registo = new CompletableFuture<R>();
        var mudanca = parado(() -> bd.fetch("SELECT id FROM fornecedor WHERE id = ?::uuid FOR UPDATE", fornecedor), () -> pedir("PUT", "/fornecedores/" + fornecedor, admin, ficha), () -> {
            registo.completeAsync(() -> registar(factura("FT " + unico(), List.of("0.16 100 16"))));
            esperarPorTrancas(2); // a mudança está à frente na fila
        });
        feito(200, mudanca);
        assertThat(feito(201, registo.get(20, TimeUnit.SECONDS)).texto("fornecedorNome")).isEqualTo("Nome Novo");
    }

    /** O pagamento entra depois de o documento começar a ler-se: ou aparece em tudo, ou em nada. */
    @Test
    void oDocumentoNuncaSeContradizComUmPagamentoAMeio() throws Exception {
        var id = UUID.fromString(registada(conta()).texto("id"));
        var banco = UUID.fromString(contaBancaria("BANCO", "121"));
        var quem = new UtilizadorAutenticado(UUID.randomUUID(), "x", "X", Set.of(), Set.of("financas:banca:escrita"), UUID.fromString(postoDe(admin)), UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
        // Lê-se o IVA entre o saldo e os pagamentos: preso, a leitura pára a meio.
        var r = parado(() -> bd.execute("LOCK TABLE conta_pagar_iva IN ACCESS EXCLUSIVE MODE"), () -> consultar(id),
            () -> pagamentos.pagar(id, new Pagamentos.NovoPagamento(UUID.randomUUID(), d("1.00"), INICIO, Meio.CHEQUE, banco, null, null, null), quem));
        var soma = r.corpo().get("pagamentos").valueStream().map(p -> d(p.get("valor").asString())).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(d(r.texto("pago"))).as("%s", r.corpo()).isEqualByComparingTo(soma);
        assertThat(d(r.texto("pago")).add(d(r.texto("emFalta")))).isEqualTo(d(r.texto("valor")));
        assertThat(consultar(id).texto("pago")).isEqualTo("1.00");
    }

    /**
     * O mesmo na lista: os itens, o total e os indicadores são do mesmo instante.
     * Aqui nenhuma tranca pára a leitura a meio, porque tudo se lê das mesmas tabelas: o pagamento entra logo a seguir à primeira instrução.
     */
    @Test
    void aListaNuncaSeContradizComUmPagamentoAMeio() {
        var id = registada(conta()).texto("id");
        var pagamento = porBanco("300", "CHEQUE", contaBancaria("BANCO", "121"));
        var porEntrar = new AtomicBoolean(true);
        var aMeio = new SaldosDasContas(bd.configuration().deriveAppending(ExecuteListener.onExecuteEnd(x -> {
            if (porEntrar.getAndSet(false)) pago(id, pagamento);
        })).dsl(), relogio);
        var pagas = new SaldosDasContas.Filtros(null, SaldosDasContas.Situacao.PAGA, UUID.fromString(fornecedor), null, null);
        var antes = saldos.listar(pagas, 0).indicadores();

        for (var lida : List.of(aMeio.listar(pagas, 0), saldos.listar(pagas, 0))) {
            int quantas = lida.itens().size();
            assertThat(lida.total()).as("%s", lida).isEqualTo(quantas);
            assertThat(lida.indicadores().liquidadas() - antes.liquidadas()).as("%s", lida).isEqualTo(quantas);
            assertThat(antes.emDivida().subtract(lida.indicadores().emDivida())).as("%s", lida).isEqualByComparingTo(d("300").multiply(BigDecimal.valueOf(quantas)));
        }
        assertThat(saldos.listar(pagas, 0).itens()).as("o pagamento entrou mesmo").hasSize(1);
    }
}
