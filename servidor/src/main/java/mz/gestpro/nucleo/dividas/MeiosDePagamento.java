package mz.gestpro.nucleo.dividas;

import static mz.gestpro.nucleo.ContasBancarias.Tipo.BANCO;
import static mz.gestpro.nucleo.ContasBancarias.Tipo.CARTEIRA_MOVEL;

import java.math.BigDecimal;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.Gaveta;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** De onde sai o dinheiro de um pagamento. Os da Faturação são dela, e o Núcleo não os pode usar; sem Caixa não há sessão aberta, e o dinheiro recusa-se. */
@Component
class MeiosDePagamento {
    enum Meio { DINHEIRO, TRANSFERENCIA, CHEQUE, MPESA, EMOLA }

    /** A conta do plano de onde o valor sai, e o diário. */
    record Saida(String conta, String diario) {}

    private final ObjectProvider<Gaveta> gaveta;
    private final ContasBancarias contas;

    MeiosDePagamento(ObjectProvider<Gaveta> gaveta, ContasBancarias contas) {
        this.gaveta = gaveta;
        this.contas = contas;
    }

    /** Além da permissão de pagar, é precisa a do meio. Um pedido que traga a conta e a sessão não diz de onde sai o dinheiro. */
    Saida resolver(Meio meio, UUID contaBancaria, UUID sessaoCaixa, UtilizadorAutenticado autor) {
        var emDinheiro = meio == Meio.DINHEIRO;
        if (!autor.permissoes().contains(emDinheiro ? "caixa:operar" : "financas:banca:escrita")) throw new Recusa(CodigoErro.MEIO_PAGAMENTO_SEM_PERMISSAO);
        if ((emDinheiro ? contaBancaria : sessaoCaixa) != null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (emDinheiro) return new Saida("111", "CX");
        if (contaBancaria == null) throw new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA);
        return new Saida(contas.exigir(contaBancaria, meio == Meio.MPESA || meio == Meio.EMOLA ? CARTEIRA_MOVEL : BANCO), "BN");
    }

    /** Tranca a sessão, por isso chama-se depois do mês e antes da série. */
    void exigirSaldo(UUID sessao, UUID posto, BigDecimal valor) {
        gaveta(sessao).exigirAbertaComSaldo(sessao, posto, valor);
    }

    void tirar(UUID sessao, BigDecimal valor, String descricao, UUID pagamento, UUID autor) {
        gaveta(sessao).registar(sessao, Gaveta.Movimento.PAGAMENTO, valor, descricao, Pagamentos.DOCUMENTO, pagamento, autor);
    }

    /** Como {@link Gaveta#impulso}. Nulo também sem Caixa, ou se não foi em dinheiro. */
    byte[] impulso(UUID sessao, UUID posto) {
        var g = gaveta.getIfAvailable();
        return g == null || sessao == null ? null : g.impulso(sessao, posto);
    }

    private Gaveta gaveta(UUID sessao) {
        var g = gaveta.getIfAvailable();
        if (g == null || sessao == null) throw new Recusa(CodigoErro.SESSAO_CAIXA_FECHADA);
        return g;
    }
}
