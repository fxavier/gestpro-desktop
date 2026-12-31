package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import mz.gestpro.faturacao.Vendas.Meio;

/**
 * O que o talão de uma venda mostra e a Faturação não guarda: cada meio de pagamento, com o troco. O POS implementa-a.
 * Só leitura; responde também com o POS em Leitura ou desligado.
 */
public interface PagamentosDaVenda {
    /** @param valor sem o troco. A parte a {@code CREDITO} é o que ficou em dívida */
    record Pago(Meio meio, BigDecimal valor, BigDecimal troco) {}

    /** Pela ordem em que se pagou. Vazia se a fatura não é de uma venda. */
    List<Pago> daFatura(UUID fatura);
}
