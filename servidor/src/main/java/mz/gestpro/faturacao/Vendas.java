package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * O que o POS pede à Faturação, sempre na transacção de quem chama. Divide-se em dois passos por causa da ordem das trancas:
 * {@code preparar} tranca o documento e recusa o que houver a recusar; depois o POS trata do stock e do seu próprio número;
 * só então {@code emitir} tranca a série e o diário. Entre os dois nada fica gravado.
 */
public interface Vendas {
    enum Meio { DINHEIRO, CARTAO, TRANSFERENCIA, CHEQUE, MPESA, EMOLA, CREDITO }

    /** O preço, a taxa, a descrição e a conta são sempre os do produto. */
    record Linha(UUID produto, BigDecimal quantidade, BigDecimal descontoPercentagem) {}

    /** @param valor sem o troco */
    record Pagamento(Meio meio, BigDecimal valor) {}

    /** @param cliente vazio: Consumidor Final */
    Preparada preparar(UUID id, UUID cliente, List<Linha> linhas, List<Pagamento> pagamentos, UUID autor);

    /** Factura-Recibo, ou Factura se alguma parte for a crédito. O histórico do lançamento cita {@code numeroDaVenda}. */
    Emitida emitir(Preparada preparada, String numeroDaVenda);

    interface Preparada {
        BigDecimal total();
    }

    record Emitida(UUID fatura, String numero, BigDecimal total) {}

    /** @param ordem a da linha da fatura */
    record LinhaACreditar(int ordem, BigDecimal quantidade) {}

    /** Sem linhas, credita tudo o que ainda se pode creditar. Recusa com {@code NC_EXCEDE_FATURA}. */
    CreditoPreparado prepararCredito(UUID nota, UUID fatura, List<LinhaACreditar> linhas, String motivo, UUID autor);

    /**
     * Emite a nota e liquida-a: abate primeiro o que estiver em aberto na fatura e devolve o resto pelos meios indicados,
     * que têm de somar {@code aDevolver} ao cêntimo.
     */
    Emitida creditar(CreditoPreparado preparado, List<Pagamento> devolucao, UUID sessaoCaixa);

    interface CreditoPreparado {
        BigDecimal total();

        /** O que o cliente pagou a mais depois de abatida a dívida. */
        BigDecimal aDevolver();

        /** O que volta ao stock. */
        List<Linha> linhas();
    }
}
