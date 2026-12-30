package mz.gestpro.nucleo.importacao;

import jakarta.validation.Validator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Importacoes.Coluna;
import mz.gestpro.nucleo.Importacoes.Erro;
import mz.gestpro.nucleo.Importacoes.Linha;

/** Dá às células o nome das colunas pedidas, e nada mais guarda. */
final class Grelha implements Destino {
    private static final int MAXIMO_DE_LINHAS = 20_000;

    private final Validator validador;
    private final Map<String, Coluna> pedidas = new LinkedHashMap<>();
    /** {@code null} antes do cabeçalho. */
    private Map<Integer, String> posicoes;
    private int largura;
    private Erro erroDoCabecalho;
    private int total;
    private final List<LinhaLida> linhas = new ArrayList<>();

    Grelha(List<Coluna> colunas, Validator validador) {
        this.validador = validador;
        colunas.forEach(c -> pedidas.put(chave(c.nome()), c));
    }

    /** Sem acentos, maiúsculas, espaços nem pontuação. */
    static String chave(String nome) {
        return Normalizer.normalize(nome, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    @Override
    public void linha(int numero, List<Celula> celulas) {
        if (celulas.stream().allMatch(Objects::isNull)) return;
        if (posicoes == null) {
            lerCabecalho(celulas);
            return;
        }
        if (++total > MAXIMO_DE_LINHAS) throw new Recusa(CodigoErro.FICHEIRO_ILEGIVEL);
        if (erroDoCabecalho != null) return;
        var linha = new LinhaLida(numero, validador);
        for (int i = 0; i < celulas.size(); i++) {
            // Mesmo vazia: num .csv, um campo a mais quer dizer que os outros andaram para o lado.
            if (celulas.get(i) == null && i < largura) continue;
            var coluna = posicoes.get(i);
            if (coluna == null) linha.recusar(null, "Há dados fora das colunas do cabeçalho.");
            else linha.guardar(coluna, celulas.get(i));
        }
        linhas.add(linha);
    }

    private void lerCabecalho(List<Celula> celulas) {
        posicoes = new HashMap<>();
        largura = celulas.size();
        var desconhecidas = new ArrayList<String>();
        var repetidas = new ArrayList<String>();
        for (int i = 0; i < celulas.size(); i++) {
            if (celulas.get(i) == null) continue;
            var texto = celulas.get(i).texto();
            var coluna = pedidas.get(chave(texto));
            if (coluna == null) desconhecidas.add(texto.length() > 50 ? texto.substring(0, 50) + "…" : texto);
            else if (posicoes.containsValue(coluna.nome())) repetidas.add(coluna.nome());
            else posicoes.put(i, coluna.nome());
        }
        var emFalta = pedidas.values().stream().filter(c -> c.obrigatoria() && !posicoes.containsValue(c.nome())).map(Coluna::nome).toList();
        var mensagem = (frase("Faltam colunas", emFalta) + frase("Colunas desconhecidas", desconhecidas) + frase("Colunas repetidas", repetidas)).strip();
        if (!mensagem.isEmpty()) erroDoCabecalho = new Erro(1, null, mensagem);
    }

    private static String frase(String inicio, List<String> nomes) {
        return nomes.isEmpty() ? "" : " " + inicio + ": " + String.join(", ", nomes.subList(0, Math.min(nomes.size(), 10))) + (nomes.size() > 10 ? "…" : ".");
    }

    boolean semCabecalho() {
        return posicoes == null;
    }

    int total() {
        return total;
    }

    List<Linha> linhas() {
        return List.copyOf(linhas);
    }

    /** Por linha, e em cada uma pela ordem em que se encontraram. */
    List<Erro> erros() {
        if (erroDoCabecalho != null) return List.of(erroDoCabecalho);
        if (total == 0) return List.of(new Erro(1, null, "O ficheiro não tem linhas com dados."));
        return linhas.stream().flatMap(l -> l.erros().stream()).toList();
    }
}
