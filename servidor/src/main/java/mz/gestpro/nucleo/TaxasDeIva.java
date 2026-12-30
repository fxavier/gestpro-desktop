package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

public interface TaxasDeIva {
    /** Recusa com {@code TAXA_IVA_SEM_VIGENCIA} se alguma não vigorar no dia de Maputo de {@code data}. A escala não conta. */
    void exigirVigentes(Set<BigDecimal> taxas, Instant data);
}
