package mz.gestpro.nucleo;

import java.util.UUID;

/** Quem guarda o stock implementa-a. O Núcleo pergunta antes de um produto deixar de o controlar, já com o produto trancado. */
public interface StockDeProdutos {
    /** Tem saldo em algum armazém ou está numa contagem aberta. */
    boolean emUso(UUID produto);
}
