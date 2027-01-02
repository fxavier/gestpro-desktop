package mz.gestpro.nucleo.dividas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.ContasAPagar.Divida;
import mz.gestpro.nucleo.ContasAPagar.Origem;
import mz.gestpro.nucleo.ContasAPagar.PorTaxa;
import mz.gestpro.nucleo.ContasAPagar.Resumo;
import mz.gestpro.nucleo.Lancamentos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** A dívida que nasce de uma recepção. Ainda não há recepções: pede-se pela interface, como elas vão pedir. */
class ReconhecerDividasTest extends CenarioDeDividas {
    private static final UUID AUTOR = UUID.randomUUID();

    @Autowired ContasAPagar dividas;
    @Autowired Lancamentos lancamentos;
    @Autowired TransactionTemplate transaccao;

    private static PorTaxa taxa(String taxa, String base, String iva) {
        return new PorTaxa(d(taxa), d(base), d(iva));
    }

    private Divida divida(Instant data, PorTaxa... linhas) {
        return new Divida(Origem.RECEBIMENTO_COMPRA, UUID.randomUUID(), UUID.fromString(fornecedor), data, List.of(linhas), "Recepção de mercadoria do pedido PC/2027/000003");
    }

    private <T> T comOMes(Instant data, Supplier<T> accao) {
        return transaccao.execute(t -> {
            lancamentos.exigirPeriodoAberto(data, false);
            return accao.get();
        });
    }

    @Test
    void numeraGravaELancaNaContaDeMercadorias() {
        var ontem = INICIO.minus(Duration.ofDays(1));
        var d = divida(ontem, taxa("0.16", "1000.00", "160.00"), taxa("0.05", "500.00", "25.00"), taxa("0", "10.01", "0.00"));
        var r = comOMes(ontem, () -> dividas.reconhecer(d, AUTOR));
        assertThat(r.numero()).matches("CP/2027/\\d{6}");
        var conta = bd.fetchSingle("SELECT * FROM conta_pagar WHERE id = ?", r.conta());
        assertThat(conta.get("lancamento", UUID.class)).isNotNull();
        assertThat(lancamento(conta.get("lancamento"))).containsExactly("CP COMPRA ContaPagar 2027-01-14 Reconhecimento " + r.numero() + " — Recepção de mercadoria do pedido PC/2027/000003",
            "211 DEBITO 1510.01", "44311 DEBITO 185.00", "421 CREDITO 1695.01");
        assertThat(ler("SELECT concat_ws(' ', valor, base, iva, conta_debito, origem_tipo, origem_id = ?, criada_por = ?, documento_numero IS NULL, tipo_aquisicao IS NULL) FROM conta_pagar WHERE id = ?", d.origemId(), AUTOR, r.conta()))
            .containsExactly("1695.01 1510.01 185.00 211 RecebimentoCompra t t t t");
        assertThat(ler("SELECT f.nome = c.fornecedor_nome AND f.nuit = c.fornecedor_nuit FROM conta_pagar c JOIN fornecedor f ON f.id = c.fornecedor WHERE c.id = ?", r.conta())).containsExactly("true");
        assertThat(ler("SELECT concat_ws(' ', taxa, base, iva) FROM conta_pagar_iva WHERE conta = ? ORDER BY taxa", r.conta())).containsExactly("0.000000 10.01 0.00", "0.050000 500.00 25.00", "0.160000 1000.00 160.00");

        var semDivida = UUID.randomUUID();
        assertThat(dividas.daOrigem(Origem.RECEBIMENTO_COMPRA, Set.of(d.origemId(), semDivida)))
            .isEqualTo(Map.of(d.origemId(), new Resumo(r.conta(), r.numero(), d("1695.01"), d("1695.01"), ontem.plus(Duration.ofDays(30)))));
        assertThat(dividas.daOrigem(Origem.RECEBIMENTO_COMPRA, Set.of())).isEmpty();

        pago(r.conta(), porBanco("695.02", "TRANSFERENCIA", contaBancaria("BANCO", "121")));
        assertThat(dividas.daOrigem(Origem.RECEBIMENTO_COMPRA, Set.of(d.origemId())).get(d.origemId()).emFalta()).as("quem recebe vê o que já se pagou").isEqualTo(d("999.99"));
    }

    @Test
    void asPartidasEAsLinhasAZeroNaoSeGravam() {
        var isenta = comOMes(INICIO, () -> dividas.reconhecer(divida(INICIO, taxa("0", "0.01", "0.00"), taxa("0.16", "0.00", "0.00")), AUTOR));
        assertThat(ler("SELECT concat_ws(' ', p.conta, lado, p.valor) FROM conta_pagar c JOIN partida p USING (lancamento) WHERE c.id = ? ORDER BY ordem", isenta.conta())).containsExactly("211 DEBITO 0.01", "421 CREDITO 0.01");
        assertThat(ler("SELECT taxa FROM conta_pagar_iva WHERE conta = ?", isenta.conta())).containsExactly("0.000000");
        // O cêntimo que faltava pode ser só de IVA.
        var soIva = comOMes(INICIO, () -> dividas.reconhecer(divida(INICIO, taxa("0.16", "0.00", "0.01")), AUTOR));
        assertThat(ler("SELECT concat_ws(' ', p.conta, lado, p.valor) FROM conta_pagar c JOIN partida p USING (lancamento) WHERE c.id = ? ORDER BY ordem", soIva.conta())).containsExactly("44311 DEBITO 0.01", "421 CREDITO 0.01");
    }

    @Test
    void umFornecedorInactivoEADozeMesesTambemSeLheDeve() {
        fornecedor = criarFornecedor(365);
        feito(204, pedir("DELETE", "/fornecedores/" + fornecedor + "/activacao", admin, null));
        var d = divida(INICIO, taxa("0.16", "1.00", "0.16"));
        comOMes(INICIO, () -> dividas.reconhecer(d, AUTOR));
        assertThat(dividas.daOrigem(Origem.RECEBIMENTO_COMPRA, Set.of(d.origemId())).get(d.origemId()).vencimento()).isEqualTo(em("2028-01-15T09:00:00Z"));
    }

    /** A transacção e o mês são de quem recebe; se ele falhar depois, nem o número se perde. */
    @Test
    void soNaTransaccaoDeQuemRecebeENadaFicaSeElaFalhar() {
        var d = divida(INICIO, taxa("0.16", "100.00", "16.00"));
        comOMes(INICIO, () -> dividas.reconhecer(divida(INICIO, taxa("0.16", "100.00", "16.00")), AUTOR));
        var antes = retrato();
        assertThatThrownBy(() -> dividas.reconhecer(d, AUTOR)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transaccao.execute(t -> dividas.reconhecer(d, AUTOR))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Falta tomar o mês");
        assertThatThrownBy(() -> comOMes(INICIO, () -> {
            dividas.reconhecer(d, AUTOR);
            throw new IllegalStateException("o stock falhou");
        })).hasMessage("o stock falhou");
        assertThatThrownBy(() -> comOMes(INICIO, () -> dividas.reconhecer(divida(INICIO, taxa("0.16", "0.00", "0.00")), AUTOR))).isInstanceOf(IllegalArgumentException.class);
        assertThat(retrato()).isEqualTo(antes);
    }
}
