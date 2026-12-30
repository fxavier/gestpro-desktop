package mz.gestpro.nucleo;

import java.time.Instant;
import java.util.UUID;

public interface Series {
    /**
     * Dá o número seguinte da série do ano de Maputo de {@code data}. A série fica trancada até ao fim da transacção,
     * por isso chama-se depois de todas as verificações: se a transacção falhar, o número não se gasta.
     * Cria a série do ano corrente e a do seguinte quando faltam. Outros anos: {@code SERIE_NAO_ENCONTRADA}.
     * Recusa com {@code DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE} um dia de Maputo anterior ao do último documento.
     */
    Numero numerar(Tipo tipo, Instant data);

    enum Tipo {
        FATURA("FAT");

        private final String prefixo;

        Tipo(String prefixo) {
            this.prefixo = prefixo;
        }

        public String prefixo() {
            return prefixo;
        }
    }

    /** @param texto por exemplo {@code FAT/2026/000001} */
    record Numero(UUID serie, int sequencia, String texto) {}
}
