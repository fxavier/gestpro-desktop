package mz.gestpro.nucleo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface Series {
    /**
     * Dá o número seguinte da série do ano de Maputo de {@code data}. A série fica trancada até ao fim da transacção,
     * por isso chama-se depois de todas as verificações: se a transacção falhar, o número não se gasta.
     * Cria a série desse ano se faltar e for o ano corrente ou o seguinte, e também o anterior nos tipos de Compras. Outros anos: {@code SERIE_NAO_ENCONTRADA}.
     * Recusa com {@code SERIES_POR_CONFIRMAR} ou {@code REGISTO_DE_SERIES_INDISPONIVEL} se o Registo externo o mandar, e com
     * esta última também depois do COMMIT: o documento existe, mas ainda não pode sair (docs/contratos/servidor.md).
     * Recusa com {@code DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE} um dia de Maputo anterior ao do último documento, salvo nos tipos de Compras.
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
        FATURA("FAT", Regra.FISCAL), FATURA_RECIBO("FR", Regra.FISCAL), NOTA_CREDITO("NC", Regra.FISCAL), NOTA_DEBITO("ND", Regra.FISCAL),
        VENDA("VND", Regra.DA_CASA), SESSAO_CAIXA("CXS", Regra.DA_CASA), CONTAGEM_STOCK("CTG", Regra.DA_CASA),
        REQUISICAO_COMPRA("REQ", Regra.DE_COMPRAS), COTACAO_RFQ("RFQ", Regra.DE_COMPRAS), PEDIDO_COMPRA("PC", Regra.DE_COMPRAS),
        CONTA_PAGAR("CP", Regra.DE_COMPRAS), PAGAMENTO("PAG", Regra.DE_COMPRAS);

        /** O que se exige aos números. Os de Compras seguem documentos de outros, que chegam com a data deles. */
        private enum Regra { FISCAL, DA_CASA, DE_COMPRAS }

        private final String prefixo;
        private final Regra regra;

        Tipo(String prefixo, Regra regra) {
            this.prefixo = prefixo;
            this.regra = regra;
        }

        public String prefixo() {
            return prefixo;
        }

        /** Cada documento encadeia-se no hash do anterior. */
        public boolean comCadeia() {
            return regra == Regra.FISCAL;
        }

        /** Recusa-se uma data anterior à do último documento. */
        public boolean datasCrescentes() {
            return regra != Regra.DE_COMPRAS;
        }

        /** Uma factura de Dezembro pode ser a primeira desse ano que se regista, já em Janeiro. */
        public boolean nasceNoAnoAnterior() {
            return regra == Regra.DE_COMPRAS;
        }
    }

    /**
     * @param texto        por exemplo {@code FAT/2026/000001}
     * @param hashAnterior nulo no primeiro número e nas séries sem cadeia
     */
    record Numero(UUID serie, int sequencia, String texto, String hashAnterior, String hashCompletoAnterior) {}
}
