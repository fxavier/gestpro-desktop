package mz.gestpro.faturacao;

import static mz.gestpro.faturacao.HashDaFatura.decimal;
import static mz.gestpro.faturacao.HashDaFatura.lista;
import static mz.gestpro.faturacao.HashDaFatura.texto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.TableRecord;

/**
 * O segundo hash (docs/contratos/servidor.md): cobre as colunas que o do gespro deixa de fora, mais ele próprio e o
 * segundo hash do documento anterior da série. A ordem das colunas é parte do formato: mudá-la ou acrescentar uma exige
 * outra versão, senão os documentos já emitidos deixam de bater.
 */
final class HashCompleto {
    private static final String VERSAO = "1";
    private static final List<String> COMUNS = List.of("id", "serie", "sequencia", "numero_de_linhas", "emitente_nome", "emitente_morada", "emitente_contacto",
        "emitente_regime_iva", "cliente", "cliente_nome", "cliente_morada", "lancamento", "emitida_por", "emitida_em");
    private static final Map<Especie, List<String>> DO_CABECALHO = Map.of(
        Especie.FATURA, List.of("data_vencimento", "observacoes", "recebido_na_emissao"),
        Especie.NOTA_CREDITO, List.of("fatura"),
        Especie.NOTA_DEBITO, List.of("fatura", "natureza", "conta_credito"));
    private static final Map<Especie, List<String>> DA_LINHA = Map.of(
        Especie.FATURA, List.of("ordem", "produto", "conta_vendas"),
        Especie.NOTA_CREDITO, List.of("ordem", "fatura", "fatura_ordem", "produto", "conta_vendas"),
        Especie.NOTA_DEBITO, List.of("ordem"));

    private HashCompleto() {}

    /** @param anterior o segundo hash do documento anterior da série, ou vazio se não houver */
    static String calcular(Documento<?> d, String anterior) {
        var campos = new ArrayList<String>(List.of(texto(VERSAO)));
        Stream.concat(COMUNS.stream(), DO_CABECALHO.get(d.especie()).stream()).forEach(c -> campos.add(valor(d.cabecalho(), c)));
        campos.add(d.registos().stream().map(l -> lista(DA_LINHA.get(d.especie()).stream().map(c -> valor(l, c)).toArray(String[]::new))).collect(Collectors.joining(",", "[", "]")));
        campos.add(texto(d.texto("hash")));
        campos.add(texto(anterior));
        return HashDaFatura.calcular(lista(campos.toArray(String[]::new)), "");
    }

    /** O ausente distingue-se do vazio. Os instantes levam os microssegundos que a base guarda. */
    private static String valor(TableRecord<?> registo, String campo) {
        return switch (registo.get(campo)) {
            case null -> "null";
            case BigDecimal v -> decimal(v);
            case Object v -> texto(v.toString());
        };
    }
}
