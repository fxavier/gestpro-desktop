package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /**
     * Factura-Recibo, ou Factura se alguma parte for a crédito. O histórico do lançamento cita o número do documento, como no
     * gespro; o movimento de caixa, que também se regista aqui, cita {@code numeroDaVenda}.
     *
     * @param sessaoCaixa onde entra o dinheiro; pode faltar se nada for pago em dinheiro. Sem ela, ou sem Caixa, recusa com
     *                    {@code SESSAO_CAIXA_FECHADA}. Quem trancar stock pelo meio tranca-a antes
     */
    Emitida emitir(Preparada preparada, String numeroDaVenda, UUID sessaoCaixa);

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
     * que têm de somar {@code aDevolver} ao cêntimo: {@code PAGAMENTOS_NAO_BATEM_TOTAL}. O movimento de caixa regista-se aqui e
     * cita {@code numeroDaVenda}. Quem trancar stock pelo meio tranca antes a sessão, com {@code Gaveta.exigirAbertaComSaldo}.
     */
    Emitida creditar(CreditoPreparado preparado, String numeroDaVenda, List<Pagamento> devolucao, UUID sessaoCaixa);

    interface CreditoPreparado {
        BigDecimal total();

        /** O que o cliente pagou a mais depois de abatida a dívida. */
        BigDecimal aDevolver();

        /** O que volta ao stock. */
        List<Linha> linhas();
    }

    /** O documento de uma venda, tal como se emitiu. */
    record Faturada(UUID id, String tipo, String numero, String clienteNome, BigDecimal subtotal, BigDecimal ivaTotal, BigDecimal total, List<LinhaDeFatura> linhas) {}

    /**
     * Uma nota de crédito, com o que se pediu para a emitir.
     *
     * @param devolvido por que meios, sem ordem certa
     */
    record Creditada(UUID id, String numero, BigDecimal total, List<LinhaACreditar> linhas, List<Pagamento> devolvido) {}

    /** Só leitura, por id. As que não existirem faltam no resultado. */
    Map<UUID, Faturada> faturadas(Set<UUID> faturas);

    Map<UUID, Creditada> creditadas(Set<UUID> notas);

    /** As faturas com este texto no número ou no nome do cliente. */
    Set<UUID> procurar(String pesquisa);
}
