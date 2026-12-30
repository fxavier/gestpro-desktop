package mz.gestpro.inventario;

import static mz.gestprobd.Tables.CONTAGEM_STOCK;
import static mz.gestprobd.Tables.CONTAGEM_STOCK_ITEM;
import static mz.gestprobd.Tables.SALDO_STOCK;

import java.math.BigDecimal;
import java.util.UUID;
import mz.gestpro.nucleo.StockDeProdutos;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** À parte de {@link StockNaBase}, que usa os Produtos: os dois não se podem pedir um ao outro. */
@Service
class StockDeProdutosNaBase implements StockDeProdutos {
    private final DSLContext bd;

    StockDeProdutosNaBase(DSLContext bd) {
        this.bd = bd;
    }

    /** Numa só instrução: entre duas, uma reconciliação podia fechar a contagem e pôr o saldo sem nenhuma a ver. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean emUso(UUID produto) {
        return bd.fetchExists(DSL.selectOne().from(SALDO_STOCK).where(SALDO_STOCK.PRODUTO.eq(produto), SALDO_STOCK.SALDO.ne(BigDecimal.ZERO))
            .unionAll(DSL.selectOne().from(CONTAGEM_STOCK_ITEM).join(CONTAGEM_STOCK).on(CONTAGEM_STOCK.ID.eq(CONTAGEM_STOCK_ITEM.CONTAGEM))
                .where(CONTAGEM_STOCK_ITEM.PRODUTO.eq(produto), CONTAGEM_STOCK.ESTADO.eq(Contagens.Estado.EM_CONTAGEM.name()))));
    }
}
