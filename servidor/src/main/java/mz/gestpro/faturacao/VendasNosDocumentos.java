package mz.gestpro.faturacao;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** O POS implementa-a: a Faturação não sabe que documentos nasceram de uma venda. */
public interface VendasNosDocumentos {
    /** O número da venda de cada documento que veio de uma: a factura da venda ou a nota de crédito de uma devolução. Os outros faltam. */
    Map<UUID, String> numeros(Collection<UUID> documentos);
}
