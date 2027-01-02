package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

public interface TaxasDeIva {
    /**
     * Recusa com {@code TAXA_IVA_SEM_VIGENCIA} se alguma não vigorar no dia de Maputo de {@code data}. A escala não conta.
     * Até ao fim da transacção de quem chama, nenhum pacote as muda: a ordem desta tranca está em docs/contratos/servidor.md.
     */
    void exigirVigentes(Set<BigDecimal> taxas, Instant data);

    /** A dessa categoria no dia de Maputo de {@code data}; nula se não houver. Prende as taxas como {@link #exigirVigentes}. */
    BigDecimal vigente(String categoria, Instant data);

    /** Só a tranca de {@link #exigirVigentes}, para quem não lê taxas mas vai tomar o período, o caixa ou o stock: depois deles já era tarde. */
    void prender();

    /**
     * Os dois dias contam, e são de Maputo.
     *
     * @param ate vazio sem fim marcado
     */
    record Vigencia(String categoria, BigDecimal taxa, LocalDate desde, LocalDate ate) {
        public boolean vigora(LocalDate dia) {
            return !desde.isAfter(dia) && !acabaAntesDe(dia);
        }

        public boolean sobrepoeSe(Vigencia outra) {
            return !acabaAntesDe(outra.desde) && !outra.acabaAntesDe(desde);
        }

        private boolean acabaAntesDe(LocalDate dia) {
            return ate != null && ate.isBefore(dia);
        }
    }
}
