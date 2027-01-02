package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.Lancamentos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CancelarContasTest extends CenarioDeDividas {
    @Autowired ContasAPagar dividas;
    @Autowired Lancamentos lancamentos;
    @Autowired TransactionTemplate transaccao;

    @Test
    void estornaComADataDeHojeELibertaODocumento() {
        var numero = "FT " + unico();
        var ontem = INICIO.minus(Duration.ofDays(1));
        var conta = registada(factura(numero, List.of("0.16 1000 160"), "emitidaEm", ontem, "documento", java.util.Map.of("numero", numero, "data", ontem)));
        var id = conta.texto("id");
        relogio.agora = INICIO.plusSeconds(60);
        var r = feito(200, cancelar(id, " Factura trocada "));
        assertThat(campos(r, "situacao", "valor", "pago", "emFalta", "numero", "lancamento", "lancadaEm")).containsExactly("CANCELADA", "1160.00", "0.00", "1160.00", conta.texto("numero"), conta.texto("lancamento"), ontem.toString());
        var fim = r.corpo().get("cancelamento");
        assertThat(fim.propertyNames()).containsExactlyInAnyOrder("motivo", "por", "porNome", "em");
        assertThat(fim.get("motivo").asString()).isEqualTo("Factura trocada");
        assertThat(fim.get("porNome").asString()).isEqualTo("Ana");
        assertThat(fim.get("em").asString()).isEqualTo("2027-01-15T09:01:00Z");
        assertThat(ler("SELECT nome_utilizador FROM utilizador WHERE id = ?::uuid", fim.get("por").asString())).containsExactly("admin");
        assertThat(lancamento(ler("SELECT lancamento FROM conta_pagar_cancelamento WHERE conta = ?::uuid", id).getFirst())).containsExactly(
            "CP COMPRA Lancamento 2027-01-15 ESTORNO: Reconhecimento " + conta.texto("numero") + " — Manutenção da grua", "63221 CREDITO 1000.00", "44311 CREDITO 160.00", "421 DEBITO 1160.00");
        assertThat(consultar(id).corpo()).isEqualTo(r.corpo());
        assertThat(ler("SELECT depois ->> 'motivo' FROM registo_auditoria WHERE entidade = 'conta_pagar' AND operacao = 'CANCELAR' AND entidade_id = ?", id)).containsExactly("Factura trocada");
        recusa(CONTA_A_PAGAR_TERMINADA, () -> cancelar(id, "Outra vez"));
        registada(factura(numero, List.of("0.16 1000 160")));
    }

    /** Quem saiu da empresa continua a ser quem pagou e quem cancelou. */
    @Test
    void oNomeDeQuemPagouOuCancelouFicaDepoisDeDesactivado() {
        var saiu = entrarComo("ADMIN");
        var id = feito(200, pedir("GET", "/sessao", saiu, null)).texto("id");
        var paga = registada(conta()).texto("id");
        feito(201, pedir("POST", "/contas-a-pagar/" + paga + "/pagamentos", saiu, porBanco("1", "CHEQUE", contaBancaria("BANCO", "121"))));
        var cancelada = registada(conta()).texto("id");
        feito(200, pedir("POST", "/contas-a-pagar/" + cancelada + "/cancelamento", saiu, java.util.Map.of("motivo", "Engano")));
        feito(204, pedir("DELETE", "/utilizadores/" + id + "/activacao", admin, null));

        var pagamento = consultar(paga).corpo().get("pagamentos").get(0);
        assertThat(List.of(pagamento.get("autor").asString(), pagamento.get("porNome").asString())).containsExactly(id, "Uma Pessoa");
        var fim = consultar(cancelada).corpo().get("cancelamento");
        assertThat(List.of(fim.get("por").asString(), fim.get("porNome").asString())).containsExactly(id, "Uma Pessoa");
    }

    @Test
    void semMotivoSemContaOuDeUmaRecepcaoRecusaSe() throws Exception {
        var id = registada(conta()).texto("id");
        for (var motivo : new String[] {null, "", "   ", "x".repeat(501)}) recusaOCampo("POST", "/contas-a-pagar/" + id + "/cancelamento", com(java.util.Map.of(), "motivo", motivo), "motivo");
        recusa(NAO_ENCONTRADO, () -> cancelar(UUID.randomUUID(), "Engano"));

        var origem = UUID.randomUUID();
        var recebida = transaccao.execute(t -> {
            lancamentos.exigirPeriodoAberto(INICIO, false);
            return dividas.reconhecer(new ContasAPagar.Divida(ContasAPagar.Origem.RECEBIMENTO_COMPRA, origem, UUID.fromString(fornecedor), INICIO, List.of(new ContasAPagar.PorTaxa(d("0.16"), d("10.00"), d("1.60"))), "Recepção"), UUID.randomUUID());
        });
        assertThat(campos(consultar(recebida.conta()), "recepcao", "pedido")).as("nenhum pedido tem esta recepção").containsExactly(origem.toString(), null);
        recusa(CONTA_DE_RECEPCAO, () -> cancelar(recebida.conta(), "Engano"));

        assertThat(aoMesmoTempo(6, i -> cancelar(id, "Engano " + i)).stream().map(R::codigo).filter(c -> c != null)).hasSize(5).containsOnly(CONTA_A_PAGAR_TERMINADA);
    }
}
