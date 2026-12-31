package mz.gestpro.nucleo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mz.gestpro.licenciamento.Emissor;

/** Assina pacotes de taxas com uma chave que só existe durante o teste, e que não é a das licenças. */
public final class EmissorDeTaxas {
    public static final String TIPO = "gestpro-taxas+jws";
    private final Emissor emissor = new Emissor();

    public ChavesDeTaxas chaves() {
        return new ChavesDeTaxas(emissor.chaves().porKid());
    }

    public String pacote(int numero, List<Map<String, Object>> iva) {
        return emissor.assinar(TIPO, conteudo(numero, iva));
    }

    public String assinar(String tipo, Map<String, Object> conteudo) {
        return emissor.assinar(tipo, conteudo);
    }

    public static Map<String, Object> conteudo(int numero, List<Map<String, Object>> iva) {
        return new LinkedHashMap<>(Map.of("versao", 1, "numero", numero, "emitidoEm", "2027-01-10T08:00:00Z", "iva", iva, "irps", List.of(), "inss", List.of()));
    }

    public static Map<String, Object> linha(String categoria, String taxa, String desde, String ate) {
        var linha = new LinkedHashMap<String, Object>(Map.of("categoria", categoria, "taxa", taxa, "desde", desde));
        linha.put("ate", ate);
        return linha;
    }

    /** As que vêm com o programa, com a normal fechada em {@code ate}, e mais {@code outras}. */
    @SafeVarargs
    public static List<Map<String, Object>> tabela(String ate, Map<String, Object>... outras) {
        var tabela = new ArrayList<>(List.of(linha("ISENTA", "0", "2023-01-01", null), linha("REDUZIDA", "0.05", "2023-01-01", null), linha("NORMAL", "0.16", "2023-01-01", ate)));
        for (var outra : outras) tabela.add(outra);
        return tabela;
    }
}
