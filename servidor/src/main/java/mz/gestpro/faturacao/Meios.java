package mz.gestpro.faturacao;

import static mz.gestpro.nucleo.ContasBancarias.Tipo.BANCO;
import static mz.gestpro.nucleo.ContasBancarias.Tipo.CARTEIRA_MOVEL;

import java.math.BigDecimal;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.Gaveta;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Por onde entra e sai o dinheiro. A Faturação vende-se sem o Caixa: sem gaveta não há sessão aberta, e o dinheiro recusa-se. */
@Component
class Meios {
    /** O que o utilizador escolheu. */
    record Escolha(Meio meio, UUID contaBancaria, UUID sessaoCaixa) {}

    /** A conta do plano onde o valor entra, ou de onde sai, e o diário. */
    record Destino(String conta, String diario) {}

    private final ObjectProvider<Gaveta> gaveta;
    private final ContasBancarias contas;

    Meios(ObjectProvider<Gaveta> gaveta, ContasBancarias contas) {
        this.gaveta = gaveta;
        this.contas = contas;
    }

    /** Quem mexe em dinheiro precisa da permissão desse meio, além da permissão da operação. */
    void exigirPermissao(Meio meio, UtilizadorAutenticado autor) {
        if (!autor.permissoes().contains(meio.permissao())) throw new Recusa(CodigoErro.MEIO_PAGAMENTO_SEM_PERMISSAO);
    }

    Destino resolver(Escolha e, UtilizadorAutenticado autor) {
        var emDinheiro = e.meio() == Meio.DINHEIRO;
        exigirPermissao(e.meio(), autor);
        // Um pedido que junta os dois não diz de onde sai o dinheiro.
        if ((emDinheiro ? e.contaBancaria() : e.sessaoCaixa()) != null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (emDinheiro) return new Destino(Contas.CAIXA, "CX");
        if (e.contaBancaria() == null) throw new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA);
        return new Destino(contas.exigir(e.contaBancaria(), e.meio() == Meio.MPESA || e.meio() == Meio.EMOLA ? CARTEIRA_MOVEL : BANCO), "BN");
    }

    /** Tranca a sessão, por isso chama-se antes da série e do diário. */
    void exigirAberta(UUID sessao, UUID posto) {
        gaveta(sessao).exigirAberta(sessao, posto);
    }

    /** O mesmo, para tirar. */
    void exigirAbertaComSaldo(UUID sessao, UUID posto, BigDecimal valor) {
        gaveta(sessao).exigirAbertaComSaldo(sessao, posto, valor);
    }

    void registar(UUID sessao, Gaveta.Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) {
        gaveta(sessao).registar(sessao, tipo, valor, descricao, documentoTipo, documento, autor);
    }

    /** Como {@link Gaveta#impulso}. Nulo também sem Caixa. */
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
