package mz.gestpro;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Faz de ligação nativa nos testes: guarda os segredos dos Postos, emparelhados pela API, e sabe de que Posto é cada
 * sessão. É estático porque o contexto do Spring, e com ele a base, passa de uma classe de teste para outra.
 */
public final class PostosDeTeste {
    public static final String CABECALHO = "X-GestPro-Posto";
    public static final String CABECALHO_NOVO = "X-GestPro-Posto-Novo";
    /** Por pasta de dados, que é uma por servidor: o da janela que criou o administrador. */
    private static final Map<String, String> PRINCIPAL = new ConcurrentHashMap<>();
    private static final Map<String, String> DA_SESSAO = new ConcurrentHashMap<>();

    private PostosDeTeste() {}

    public static String novo(HttpResponse<?> resposta) {
        return resposta.headers().firstValue(CABECALHO_NOVO).orElseThrow(() -> new AssertionError("Sem segredo do Posto: " + resposta.statusCode()));
    }

    public static void principal(String dados, String segredo) {
        PRINCIPAL.put(dados, segredo);
    }

    public static String principal(String dados) {
        return PRINCIPAL.get(dados);
    }

    public static void abriu(String testemunho, String segredo) {
        DA_SESSAO.put(testemunho, segredo);
    }

    /** O do Posto onde se abriu a sessão. Sem sessão conhecida, o principal; nulo antes de haver algum. */
    public static String da(String testemunho, String dados) {
        var segredo = testemunho == null ? null : DA_SESSAO.get(testemunho);
        return segredo == null ? PRINCIPAL.get(dados) : segredo;
    }
}
