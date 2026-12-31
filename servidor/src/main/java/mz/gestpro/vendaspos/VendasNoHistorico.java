package mz.gestpro.vendaspos;

import static mz.gestprobd.Tables.VENDA;
import static mz.gestprobd.Tables.VENDA_DEVOLUCAO;
import static org.jooq.impl.DSL.select;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.faturacao.VendasNosDocumentos;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class VendasNoHistorico implements VendasNosDocumentos {
    private final DSLContext bd;

    VendasNoHistorico(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public Map<UUID, String> numeros(Collection<UUID> documentos) {
        return bd.fetch(select(VENDA.FATURA, VENDA.NUMERO).from(VENDA).where(VENDA.FATURA.in(documentos))
            .unionAll(select(VENDA_DEVOLUCAO.NOTA_CREDITO, VENDA.NUMERO).from(VENDA_DEVOLUCAO).join(VENDA).on(VENDA.ID.eq(VENDA_DEVOLUCAO.VENDA))
                .where(VENDA_DEVOLUCAO.NOTA_CREDITO.in(documentos))))
            .intoMap(r -> r.value1(), r -> r.value2());
    }
}
