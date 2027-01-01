package mz.gestpro;

import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Faz de ligação nativa nos testes: guarda os segredos dos Postos, emparelhados pela API, e sabe de que Posto é cada
 * sessão. É estático porque o contexto do Spring, e com ele a base, passa de uma classe de teste para outra.
 */
public final class PostosDeTeste {
    public static final String CABECALHO = "X-GestPro-Posto";
    /** Por pasta de dados, que é uma por servidor: o da janela que criou o administrador. */
    private static final Map<String, String> PRINCIPAL = new ConcurrentHashMap<>();
    /** De cada segredo, o id do Posto. */
    static final Map<String, String> ID = new ConcurrentHashMap<>();
    private static final Map<String, String> DA_SESSAO = new ConcurrentHashMap<>();

    private PostosDeTeste() {}

    /** Como a ligação nativa: cria-o antes de falar com o servidor. */
    public static String novoSegredo() {
        var bytes = new byte[32];
        ThreadLocalRandom.current().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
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
