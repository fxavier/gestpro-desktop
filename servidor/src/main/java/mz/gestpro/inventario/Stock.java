package mz.gestpro.inventario;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * O stock, para quem vende. Tudo o que grava exige a transacção de quem chama e ignora os produtos que não controlam stock.
 * Quem vai numerar ou lançar a seguir chama primeiro {@code trancar}: a ordem das trancas está em docs/contratos/servidor.md.
 */
public interface Stock {
    record Linha(UUID produto, BigDecimal quantidade) {}

    /** Tranca os saldos todos de uma vez, pela mesma ordem para toda a gente. */
    void trancar(UUID armazem, Set<UUID> produtos);

    /**
     * Um movimento por linha, pela ordem recebida. Recusa tudo com {@code STOCK_INSUFICIENTE}, com o produto, o nome,
     * o disponível e o pedido nos detalhes. Recusa com {@code ARMAZEM_INACTIVO} um armazém desactivado.
     */
    void baixarDaVenda(UUID venda, UUID armazem, List<Linha> linhas, UUID autor);

    /** Tranca os saldos do armazém de onde a venda saiu. */
    void trancarDaVenda(UUID venda, Set<UUID> produtos);

    /**
     * Repõe no armazém de onde a venda saiu, mesmo que entretanto tenha sido desactivado.
     * Nunca repõe mais do que a venda baixou, somando o que já voltou: seria um erro de quem chama.
     * Conta o que a venda baixou e não o que o produto é hoje: um produto que ela não moveu, por ser então um serviço, é ignorado.
     */
    void reporDaVenda(UUID venda, UUID documento, List<Linha> linhas, String motivo, UUID autor);

    /** Zero para um produto sem saldo. Não inclui os que não controlam stock. */
    Map<UUID, BigDecimal> disponivel(UUID armazem, Set<UUID> produtos);
}
