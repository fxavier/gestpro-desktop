package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.UtilizadorAutenticado;

/**
 * O que o POS pede à Faturação, sempre na transacção de quem chama. Divide-se em dois passos por causa da ordem das trancas:
 * {@code preparar} tranca o documento e recusa o que houver a recusar; depois o POS trata do stock e do seu próprio número;
 * só então {@code emitir} tranca a série e o diário. Entre os dois nada fica gravado.
 */
public interface Vendas {
    enum Meio {
        DINHEIRO, CARTAO, TRANSFERENCIA, CHEQUE, MPESA, EMOLA, CREDITO;

        /** A que precisa quem recebe ou devolve por este meio, além da permissão da operação. */
        public String permissao() {
            return this == DINHEIRO ? "caixa:operar" : "financas:banca:escrita";
        }
    }

    /** O preço, a taxa, a descrição e a conta são sempre os do produto. */
    record Linha(UUID produto, BigDecimal quantidade, BigDecimal descontoPercentagem) {}

    /** @param valor sem o troco */
    record Pagamento(Meio meio, BigDecimal valor) {}

    /** @param cliente vazio: Consumidor Final */
    Preparada preparar(UUID id, UUID cliente, List<Linha> linhas, List<Pagamento> pagamentos, UtilizadorAutenticado autor);

    /**
     * Factura-Recibo, ou Factura se alguma parte for a crédito. O histórico do lançamento cita o número do documento, como no
     * gespro; o movimento de caixa, que também se regista aqui, cita {@code numeroDaVenda}.
     *
     * @param sessaoCaixa onde entra o dinheiro; pode faltar se nada for pago em dinheiro. Sem ela, ou sem Caixa, recusa com
     *                    {@code SESSAO_CAIXA_FECHADA}; noutro Posto que não o do autor, com {@code TERMINAL_DE_OUTRO_POSTO}. Quem trancar stock pelo meio tranca-a antes
     */
    Emitida emitir(Preparada preparada, String numeroDaVenda, UUID sessaoCaixa);

    interface Preparada {
        BigDecimal total();

        /** A do documento. Quem gravar mais alguma coisa desta venda usa a mesma: outra leitura do relógio podia já ser de outro dia, ou de outro ano. */
        Instant data();
    }

    /** @param avisoDeCredito nulo, salvo se foi uma venda a crédito que deixou o cliente acima do limite */
    record Emitida(UUID fatura, String numero, BigDecimal total, AvisoDeCredito avisoDeCredito) {}

    /** Só avisa: a emissão faz-se na mesma. */
    record AvisoDeCredito(BigDecimal utilizado, BigDecimal limite) {}

    /** @param ordem a da linha da fatura */
    record LinhaACreditar(int ordem, BigDecimal quantidade) {}

    /**
     * Sem linhas é uma anulação: credita tudo o que ainda se pode creditar, e recusa com {@code VENDA_COM_NOTA_CREDITO} se houver
     * uma nota por liquidar, que ainda se pode cancelar. Com linhas é uma devolução, mesmo que sejam todas. Recusa com {@code NC_EXCEDE_FATURA}.
     */
    CreditoPreparado prepararCredito(UUID nota, UUID fatura, List<LinhaACreditar> linhas, String motivo, UtilizadorAutenticado autor);

    /**
     * Emite a nota e liquida-a: abate primeiro o que estiver em aberto na fatura e devolve o resto pelos meios indicados,
     * que têm de somar {@code aDevolver} ao cêntimo: {@code PAGAMENTOS_NAO_BATEM_TOTAL}. O movimento de caixa regista-se aqui e
     * cita {@code numeroDaVenda}. Quem trancar stock pelo meio tranca antes a sessão, com {@code Gaveta.exigirAbertaComSaldo}.
     */
    Emitida creditar(CreditoPreparado preparado, String numeroDaVenda, List<Pagamento> devolucao, UUID sessaoCaixa);

    interface CreditoPreparado {
        BigDecimal total();

        /** A da nota, como em {@link Preparada}. */
        Instant data();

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
