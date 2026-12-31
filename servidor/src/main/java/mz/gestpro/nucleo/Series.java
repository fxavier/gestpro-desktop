package mz.gestpro.nucleo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface Series {
    /**
     * Dá o número seguinte da série do ano de Maputo de {@code data}. A série fica trancada até ao fim da transacção,
     * por isso chama-se depois de todas as verificações: se a transacção falhar, o número não se gasta.
     * Cria a série desse ano se faltar e for o ano corrente ou o seguinte. Outros anos: {@code SERIE_NAO_ENCONTRADA}.
     * Recusa com {@code SERIES_POR_CONFIRMAR} ou {@code REGISTO_DE_SERIES_INDISPONIVEL} se o Registo externo o mandar, e com
     * esta última também depois do COMMIT: o documento existe, mas ainda não pode sair (docs/contratos/servidor.md).
     * Recusa com {@code DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE} um dia de Maputo anterior ao do último documento.
     */
    Numero numerar(Tipo tipo, Instant data);

    /** Guarda os hashes do documento acabado de numerar: é daqui que o seguinte se encadeia. Só para séries com cadeia. */
    void selar(UUID serie, String hash, String hashCompleto);

    /** Recusa com {@code REGISTO_DE_SERIES_INDISPONIVEL} entregar ou imprimir um documento cujo número ainda não está no Registo externo. */
    void exigirNoRegisto(UUID serie, int sequencia);

    /** Os números que se deram por perdidos num restauro, por ordem. Só valem os que têm decisão. */
    List<Lacuna> lacunas(UUID serie);

    /** Quantos números cada série já deu. Quem verifica os documentos descobre assim que falta o último. */
    List<Estado> estados(Tipo tipo);

    /** @param ultimo zero se ainda não deu nenhum */
    record Estado(UUID serie, String prefixo, int ano, int ultimo) {
        public String numero(int sequencia) {
            return "%s/%d/%06d".formatted(prefixo, ano, sequencia);
        }
    }

    /**
     * @param hash     o do último perdido, em que o documento seguinte se encadeou
     * @param decidida se há um restauro decidido pela mesma pessoa no mesmo instante; se não, alguém a inventou
     */
    record Lacuna(int desde, int ate, String hash, String hashCompleto, boolean decidida) {
        public boolean tem(int sequencia) {
            return desde <= sequencia && sequencia <= ate;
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

    /**
     * @param texto        por exemplo {@code FAT/2026/000001}
     * @param hashAnterior nulo no primeiro número e nas séries sem cadeia
     */
    record Numero(UUID serie, int sequencia, String texto, String hashAnterior, String hashCompletoAnterior) {}
}
