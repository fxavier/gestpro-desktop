package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import mz.gestpro.nucleo.Formatos;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Series;
import org.jooq.TableRecord;

/** Um documento fiscal tal como está na base, seja de que espécie for: é daqui que saem os hashes, as contas e o PDF. */
record Documento<R extends TableRecord<?>>(R cabecalho, List<? extends TableRecord<?>> registos) {
    String texto(String campo) {
        return cabecalho.get(campo, String.class);
    }

    BigDecimal valor(String campo) {
        return cabecalho.get(campo, BigDecimal.class);
    }

    Instant instante(String campo) {
        return cabecalho.get(campo, Instant.class);
    }

    UUID uuid(String campo) {
        return cabecalho.get(campo, UUID.class);
    }

    int sequencia() {
        return cabecalho.get("sequencia", Integer.class);
    }

    Especie especie() {
        return Especie.de(cabecalho);
    }

    List<LinhaDeFatura> linhas() {
        return registos.stream().map(LinhaDeFatura::de).toList();
    }

    /** O tipo da série, como entra no hash. Numa fatura está gravado; numa nota é o da tabela. */
    String tipo() {
        return especie() == Especie.FATURA ? texto("tipo") : especie().name();
    }

    /** O nome que sai no papel. */
    String designacao() {
        return switch (Series.Tipo.valueOf(tipo())) {
            case FATURA_RECIBO -> "Factura-Recibo";
            case NOTA_CREDITO -> "Nota de crédito";
            case NOTA_DEBITO -> "Nota de débito";
            default -> "Factura";
        };
    }

    /** Uma factura em papel não tem série, e o número dela não diz nada. */
    boolean deEnsaio() {
        return uuid("serie") != null && NaturezaDaBase.deEnsaio(texto("numero"));
    }

    /** Pela ordem em que as taxas aparecem nas linhas. */
    LinkedHashMap<String, List<LinhaDeFatura>> porTaxa() {
        return linhas().stream().collect(Collectors.groupingBy(l -> Formatos.percentagem(l.taxaIva()), LinkedHashMap::new, Collectors.toList()));
    }

    List<String> mencoes() {
        var taxas = porTaxa().keySet();
        return List.of(
            taxas.stream().allMatch("0%"::equals) ? "Isento de IVA nos termos do Código do IVA." : "IVA incluído às taxas indicadas (" + String.join(", ", taxas) + ").",
            "Documento processado por programa informático.",
            "Documento emitido nos termos do Código do IVA (Moçambique).");
    }

    String serializacao() {
        // Uma nota de débito pode não referir nenhuma fatura.
        var notas = especie() == Especie.FATURA ? new String[0] : new String[] {Objects.requireNonNullElse(texto("fatura_numero"), ""), texto("motivo")};
        return HashDaFatura.serializar(tipo(), texto("numero"), instante("data_emissao"), texto("emitente_nuit"), texto("cliente_nuit"),
            valor("subtotal"), valor("iva_total"), valor("total"), linhas(), notas);
    }

    BigDecimal somar(String campo) {
        return somar(registos, r -> r.get(campo, BigDecimal.class));
    }

    static <T> BigDecimal somar(List<T> parcelas, Function<? super T, BigDecimal> valor) {
        return parcelas.stream().map(valor).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }
}
