package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.CodigoErro;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Uma Licença com Compras. Depois de cada teste não fica nenhum circuito activo: só cabe um de cada tipo na Instalação. */
@TestPropertySource(properties = "teste.contexto=compras")
abstract class CenarioDeCompras extends CenarioDaApi {
    static final String REQUISICAO = "REQUISICAO_COMPRA", PEDIDO = "PEDIDO_COMPRA";

    /** @param sessao nula enquanto não entrar */
    record Pessoa(String id, String nome, String sessao) {}

    @Autowired DSLContext bd;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("modulos", List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS", "COMPRAS"));
    }

    @AfterEach
    void semCircuitosActivos() {
        var r = pedir("GET", "/compras/circuitos", admin, null);
        if (r.estado() != 200) return;
        for (var c : r.corpo()) if (c.get("activo").asBoolean()) feito(200, pedir("POST", "/compras/circuitos/" + c.get("id").asString() + "/activacao", admin, Map.of("activo", false)));
    }

    /** Sem entrar: um Posto e uma sessão por pessoa demoram. */
    Pessoa criarPessoa(String papel) {
        var nome = "Pessoa " + unico();
        var id = feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nomeDeUtilizador(nome), "nome", nome, "palavraPasse", PALAVRA_PASSE, "papeis", List.of(papel)))).texto("id");
        return new Pessoa(id, nome, null);
    }

    Pessoa pessoa(String papel) {
        var p = criarPessoa(papel);
        return new Pessoa(p.id(), p.nome(), entrar(nomeDeUtilizador(p.nome())));
    }

    private static String nomeDeUtilizador(String nome) {
        return nome.replace("Pessoa ", "u");
    }

    void desactivar(Pessoa p) {
        feito(204, pedir("DELETE", "/utilizadores/" + p.id() + "/activacao", admin, null));
    }

    static Map<String, Object> nivel(int nivel, String minimo, String maximo, String quorum, Pessoa... aprovadores) {
        var ids = new ArrayList<String>();
        for (var a : aprovadores) ids.add(a.id());
        return com(Map.of(), "nivel", nivel, "nome", "Nível " + nivel, "minimo", minimo, "maximo", maximo, "quorum", quorum, "aprovadores", ids);
    }

    static Map<String, Object> circuito(String tipo, Object... niveis) {
        return com(Map.of(), "id", UUID.randomUUID().toString(), "tipo", tipo, "nome", "Circuito " + unico(), "activo", true, "niveis", List.of(niveis));
    }

    /** O corpo de uma alteração: sem o que não muda. */
    static Map<String, Object> dados(Map<String, Object> circuito, Object... mudancas) {
        var d = com(circuito, mudancas);
        d.remove("id");
        d.remove("tipo");
        return d;
    }

    R criado(String caminho, Object corpo) {
        return feito(201, pedir("POST", caminho, admin, corpo));
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    int contar(String sql, Object... valores) {
        return bd.fetchOne(sql, valores).get(0, Integer.class);
    }

    /** As operações que a auditoria tem deste documento, sem ordem: com o relógio parado são todas do mesmo instante. */
    List<String> auditoria(String id) {
        return pedir("GET", "/auditoria?entidadeId=" + id, admin, null).corpo().get("itens").valueStream().map(f -> f.get("operacao").asString()).toList();
    }

    /** O que uma recusa tem de deixar igual. {@code numeros}: quantos já deu a série REQ de 2027. */
    record Gravado(int requisicoes, int linhas, int niveis, int decisoes, int numeros) {}

    Gravado gravado() {
        return new Gravado(contar("SELECT count(*) FROM requisicao_compra"), contar("SELECT count(*) FROM requisicao_compra_linha"), contar("SELECT count(*) FROM aprovacao_nivel"),
            contar("SELECT count(*) FROM aprovacao_decisao"), contar("SELECT coalesce(max(proximo_numero) - 1, 0) FROM serie_documento WHERE tipo = 'REQUISICAO_COMPRA' AND ano = 2027"));
    }

    String criarProduto() {
        return criado("/produtos", Map.of("sku", "P" + unico(), "nome", "Arroz", "unidadeMedida", "un", "precoVenda", "100", "categoriaIva", "NORMAL")).texto("id");
    }

    static Map<String, Object> linha(Object... mudancas) {
        return com(Map.of("descricao", "Papel A4", "unidadeMedida", "resma", "quantidade", "1", "precoEstimado", "485.50"), mudancas);
    }

    static Map<String, Object> requisicao(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID().toString(), "data", INICIO.toString(), "departamento", "Loja", "justificacao", "Acabou o papel da loja", "linhas", List.of(linha())), mudancas);
    }

    static Map<String, Object> cabecalho(Map<String, Object> requisicao, Object... mudancas) {
        var c = com(requisicao, mudancas);
        c.remove("id");
        if (List.of(mudancas).stream().noneMatch("linhas"::equals)) c.remove("linhas");
        return c;
    }

    static String id(Map<String, Object> documento) {
        return (String) documento.get("id");
    }

    static String caminho(Map<String, Object> requisicao) {
        return "/compras/requisicoes/" + id(requisicao);
    }

    JsonNode ler(Map<String, Object> requisicao) {
        return feito(200, pedir("GET", caminho(requisicao), admin, null)).corpo();
    }

    JsonNode mudar(Map<String, Object> requisicao, String operacao, Object corpo) {
        var r = feito(200, pedir("POST", caminho(requisicao) + "/" + operacao, admin, corpo)).corpo();
        assertThat(r).as("a resposta é o documento inteiro").isEqualTo(ler(requisicao));
        return r;
    }

    void recusaPeloEstado(R r, Map<String, Object> requisicao, String estado) {
        assertThat(r.codigo()).isEqualTo(CodigoErro.DOCUMENTO_NOUTRO_ESTADO);
        var d = r.corpo().get("detalhes");
        assertThat(List.of(d.get("documento").asString(), d.get("numero").asString(), d.get("estado").asString())).containsExactly(REQUISICAO, ler(requisicao).get("numero").asString(), estado);
    }

    static List<String> ids(JsonNode pagina) {
        return pagina.get("itens").valueStream().map(i -> i.get("id").asString()).toList();
    }

    private TransactionTemplate transaccao;

    @Autowired
    void transaccoes(PlatformTransactionManager gestor) {
        transaccao = new TransactionTemplate(gestor);
    }

    <T> T desfazendo(Supplier<T> que) {
        return transaccao.execute(t -> {
            t.setRollbackOnly();
            return que.get();
        });
    }

    /** Faz {@code primeiro} e só o confirma quando {@code segundo}, noutra ligação, estiver à espera dele ou já tiver acabado sem esperar. */
    <T> T aMeioDe(Runnable primeiro, Callable<T> segundo) throws Exception {
        try (var fio = Executors.newSingleThreadExecutor()) {
            return transaccao.execute(t -> {
                primeiro.run();
                var resultado = fio.submit(segundo);
                await().pollInSameThread().until(() -> resultado.isDone()
                    || bd.fetchValue("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid))").equals(1L));
                return resultado;
            }).get();
        }
    }
}
