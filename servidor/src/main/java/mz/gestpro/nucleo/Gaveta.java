package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * O dinheiro em caixa, para quem recebe ou devolve. O Caixa implementa-a; está aqui porque a Faturação se vende sem ele.
 * Com o módulo Caixa em Leitura, desligado ou indisponível, o que mexe em dinheiro é recusado com o código desse estado, mesmo
 * que tenha ficado uma sessão aberta, e exige sempre a transacção de quem chama.
 */
public interface Gaveta {
    record Aberta(UUID sessao, UUID terminal, UUID responsavel) {}

    enum Movimento { VENDA, RECEBIMENTO, DEVOLUCAO, PAGAMENTO }

    /**
     * Impede que o caixa feche até ao fim da transacção. Recusa com {@code NAO_ENCONTRADO}, {@code SESSAO_CAIXA_FECHADA} ou, se o
     * Terminal dele não funciona no Posto de onde vem o pedido, {@code TERMINAL_DE_OUTRO_POSTO}: o dinheiro é o da gaveta à frente de quem mexe nele.
     */
    Aberta exigirAberta(UUID sessao, UUID posto);

    /**
     * O mesmo, para tirar dinheiro: serializa as saídas desta sessão e recusa com {@code SALDO_DE_CAIXA_INSUFICIENTE}
     * se o saldo esperado não chegar. Chama-se em vez de {@code exigirAberta}, nunca depois: subir de tranca dá impasse.
     */
    Aberta exigirAbertaComSaldo(UUID sessao, UUID posto, BigDecimal valor);

    /** Só depois de um dos métodos anteriores, na mesma transacção. O valor é positivo; o sentido vem do tipo. */
    void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor);

    /**
     * Se este documento, ao emitir-se, trouxe dinheiro para o caixa de um Terminal ligado a este Posto. Não olha para o estado
     * da sessão, para o mesmo pedido repetido dar os mesmos octetos. Só leitura: responde também com o Caixa em Leitura ou desligado.
     */
    boolean recebeuNaVenda(UUID documento, UUID posto);

    /**
     * O que o Posto manda à impressora para a gaveta abrir, na resposta de quem lá mexeu em numerário. Também ao repetir o pedido,
     * mas só com o caixa ainda aberto e a partir do Posto do Terminal dele: noutro, abria a gaveta errada.
     *
     * @return nulo se não é para abrir
     */
    byte[] impulso(UUID sessao, UUID posto);
}
