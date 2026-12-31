package mz.gestpro.nucleo.importacao;

import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import mz.gestpro.nucleo.Importacoes.Erro;
import mz.gestpro.nucleo.Importacoes.Linha;

final class LinhaLida implements Linha {
    private static final Pattern SIMPLES = Pattern.compile("-?[0-9]+(?:[.,][0-9]+)?");
    /** Um só separador antes de três algarismos: 1.234 tanto pode ser mil duzentos e trinta e quatro como um e pouco. */
    private static final Pattern AMBIGUO = Pattern.compile("-?[1-9][0-9]{0,2}[.,][0-9]{3}");
    /** O separador dos milhares repete-se sempre igual, e o decimal é outro. */
    private static final Pattern COM_MILHARES = Pattern.compile("(-?[0-9]{1,3}(?:([., \u00a0\u202f])[0-9]{3})(?:\\2[0-9]{3})*)(?:(?!\\2)[.,]([0-9]+))?");
    private static final Map<String, Boolean> SIM_OU_NAO = Map.of("sim", true, "s", true, "1", true, "nao", false, "n", false, "0", false);

    /** De um número ou de uma escolha: convertidos em milhares de linhas, textos enormes esgotavam a memória e o tempo. */
    private static final int MAXIMO = 50;

    private final int numero;
    private final Validator validador;
    private final Map<String, Celula> celulas = new HashMap<>();
    private final Map<String, String> erros = new LinkedHashMap<>();

    LinhaLida(int numero, Validator validador) {
        this.numero = numero;
        this.validador = validador;
    }

    void guardar(String coluna, Celula celula) {
        celulas.put(coluna, celula);
    }

    List<Erro> erros() {
        return erros.entrySet().stream().map(e -> new Erro(numero, e.getKey(), e.getValue())).toList();
    }

    @Override
    public int numero() {
        return numero;
    }

    @Override
    public String texto(String coluna) {
        var c = celulas.get(coluna);
        if (c == null) return null;
        if (c.especie() != Celula.Especie.ERRO) return c.texto();
        recusar(coluna, c.texto());
        return null;
    }

    @Override
    public String decimal(String coluna) {
        var texto = texto(coluna);
        if (texto == null || celulas.get(coluna).especie() == Celula.Especie.NUMERO) return texto;
        if (texto.length() > MAXIMO) {
            recusar(coluna, "Não é um número.");
            return null;
        }
        if (AMBIGUO.matcher(texto).matches()) {
            recusar(coluna, "Número ambíguo. Escreva-o sem separador de milhares, por exemplo 1234 ou 1234,00.");
            return null;
        }
        if (SIMPLES.matcher(texto).matches()) return texto.replace(',', '.');
        var m = COM_MILHARES.matcher(texto);
        if (m.matches()) return m.group(1).replaceAll("[^-0-9]", "") + (m.group(3) == null ? "" : "." + m.group(3));
        recusar(coluna, "Não é um número.");
        return null;
    }

    @Override
    public Boolean simOuNao(String coluna) {
        return traduzir(coluna, SIM_OU_NAO, "Escreva sim ou não.");
    }

    @Override
    public String escolha(String coluna, Map<String, String> opcoes) {
        return traduzir(coluna, opcoes, "Escolha uma destas: " + String.join(", ", opcoes.keySet().stream().sorted().toList()) + ".");
    }

    private <T> T traduzir(String coluna, Map<String, T> opcoes, String mensagem) {
        var texto = texto(coluna);
        if (texto == null) return null;
        var valor = texto.length() > MAXIMO ? null : opcoes.get(Grelha.chave(texto));
        if (valor == null) recusar(coluna, mensagem);
        return valor;
    }

    @Override
    public void recusar(String coluna, String mensagem) {
        erros.putIfAbsent(coluna, mensagem);
    }

    @Override
    public void validar(Object dados, Map<String, String> colunas) {
        validador.validate(dados).stream().map(v -> Map.entry(v.getPropertyPath().toString(), v.getMessage()))
            .sorted(Map.Entry.<String, String>comparingByKey().thenComparing(Map.Entry.comparingByValue()))
            .forEach(e -> recusar(colunas.getOrDefault(e.getKey(), e.getKey()), e.getValue()));
    }
}
