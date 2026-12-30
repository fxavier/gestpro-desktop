package mz.gestpro.nucleo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface Series {
    /**
     * Dá o número seguinte da série do ano de Maputo de {@code data}. A série fica trancada até ao fim da transacção,
     * por isso chama-se depois de todas as verificações: se a transacção falhar, o número não se gasta.
     * Cria a série desse ano se faltar e for o ano corrente ou o seguinte. Outros anos: {@code SERIE_NAO_ENCONTRADA}.
     * Recusa com {@code DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE} um dia de Maputo anterior ao do último documento.
     */
    Numero numerar(Tipo tipo, Instant data);

    /** Quantos números cada série já deu. Quem verifica os documentos descobre assim que falta o último. */
    List<Estado> estados(Tipo tipo);

    /** @param ultimo zero se ainda não deu nenhum */
    record Estado(UUID serie, String prefixo, int ano, int ultimo) {
        public String numero(int sequencia) {
            return "%s/%d/%06d".formatted(prefixo, ano, sequencia);
        }
    }

    enum Tipo {
        FATURA("FAT"), FATURA_RECIBO("FR"), NOTA_CREDITO("NC"), NOTA_DEBITO("ND"), VENDA("VND"), SESSAO_CAIXA("CXS"), CONTAGEM_STOCK("CTG");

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
