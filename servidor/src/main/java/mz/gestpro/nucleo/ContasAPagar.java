package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Dívidas a fornecedores que nascem noutro módulo. */
public interface ContasAPagar {
    /** Grava-se {@code RecebimentoCompra}. */
    enum Origem { RECEBIMENTO_COMPRA }

    /**
     * @param data   a da recepção: dá o ano da série, o mês do lançamento e a emissão
     * @param linhas uma por taxa, sem repetir, a 2 casas. A soma é o valor da dívida, maior do que zero
     */
    record Divida(Origem origem, UUID origemId, UUID fornecedor, Instant data, List<PorTaxa> linhas, String descricao) {}

    record PorTaxa(BigDecimal taxa, BigDecimal base, BigDecimal iva) {}

    record Reconhecida(UUID conta, String numero) {}

    /**
     * Numera, grava e lança D 211 base, D 44311 IVA, C 421 total, sem as partidas a zero. Vence «dias de pagamento» do fornecedor
     * depois de {@code data}. Exige a transacção de quem chama, que já tomou o período com {@link Lancamentos#exigirPeriodoAberto}
     * e todas as trancas de stock: aqui só se tomam a série e o diário. Chama-se no máximo uma vez por transacção.
     */
    Reconhecida reconhecer(Divida divida, UUID autor);

    /** Só leitura, pelas origens pedidas. As recepções que não geraram dívida faltam no resultado. */
    Map<UUID, Resumo> daOrigem(Origem origem, Set<UUID> ids);

    record Resumo(UUID conta, String numero, BigDecimal valor, BigDecimal emFalta, Instant vencimento) {}
}
