package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * O dinheiro em caixa, para quem recebe ou devolve. O Caixa implementa-a; está aqui porque a Faturação se vende sem ele.
 * Com o módulo Caixa em Leitura, desligado ou indisponível, tudo aqui é recusado com o código desse estado, mesmo que tenha
 * ficado uma sessão aberta. Exige sempre a transacção de quem chama.
 */
public interface Gaveta {
    record Aberta(UUID sessao, UUID terminal, UUID responsavel) {}

    enum Movimento { VENDA, RECEBIMENTO, DEVOLUCAO, PAGAMENTO }

    /** Impede que o caixa feche até ao fim da transacção. Recusa com {@code NAO_ENCONTRADO} ou {@code SESSAO_CAIXA_FECHADA}. */
    Aberta exigirAberta(UUID sessao);

    /**
     * O mesmo, para tirar dinheiro: serializa as saídas desta sessão e recusa com {@code SALDO_DE_CAIXA_INSUFICIENTE}
     * se o saldo esperado não chegar. Chama-se em vez de {@code exigirAberta}, nunca depois: subir de tranca dá impasse.
     */
    Aberta exigirAbertaComSaldo(UUID sessao, BigDecimal valor);

    /** Só depois de um dos métodos anteriores, na mesma transacção. O valor é positivo; o sentido vem do tipo. */
    void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor);
}
