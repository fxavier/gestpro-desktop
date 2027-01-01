package mz.gestpro.caixa;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.nucleo.Gaveta;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Terminais novos em cada teste, e um gancho do fecho no lugar do POS. */
@Import(CenarioDeCaixa.GanchoDeTeste.class)
@TestPropertySource(properties = "teste.contexto=caixa") // cria outras séries: não partilha a base com quem conta as das faturas
abstract class CenarioDeCaixa extends CenarioDaApi {
    /** Por baixo do serviço, para provar o gatilho. */
    static final String MOVIMENTO_DIRECTO = "INSERT INTO movimento_caixa (id, sessao, tipo, valor, descricao, criado_por, criado_em) "
        + "VALUES (gen_random_uuid(), '%s', 'VENDA', 1, 'x', gen_random_uuid(), now())";

    /** O que muda numa operação. Uma recusa tem de o deixar igual. */
    record Gravado(int terminais, int sessoes, int movimentos, int auditoria, int lancamentos, List<Integer> ultimos) {}

    @TestConfiguration
    static class GanchoDeTeste implements AoTerminarCaixa {
        final List<UUID> chamadas = new ArrayList<>();
        volatile Runnable fazer = () -> {};

        @Override
        public void antesDeTerminar(UUID sessaoCaixa) {
            chamadas.add(sessaoCaixa);
            fazer.run();
        }
    }

    /** O Terminal que está em cada Posto, e o de cada caixa: só se liga quando muda. */
    private static final Map<String, String> NO_POSTO = new ConcurrentHashMap<>(), DO_CAIXA = new ConcurrentHashMap<>();

    @Autowired DSLContext bd;
    @Autowired Caixas caixas;
    @Autowired GanchoDeTeste gancho;
    @Autowired PlatformTransactionManager gestor;

    @BeforeEach
    void ganchoCalado() {
        gancho.chamadas.clear();
        gancho.fazer = () -> {};
    }

    /** Já no Posto do administrador. */
    String terminal() {
        var id = feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão"))).texto("id");
        ligar(admin, id);
        return id;
    }

    R ligar(String terminal, Object pedido) {
        return pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, pedido);
    }

    /** Passa o Terminal para o Posto onde esta pessoa trabalha, como faria o administrador. Um que não existe fica como está. */
    void ligar(String quem, String terminal) {
        var posto = postoDe(quem);
        if (terminal.equals(NO_POSTO.get(posto)) || ligar(terminal, Map.of("posto", posto)).estado() != 204) return;
        NO_POSTO.values().remove(terminal);
        NO_POSTO.put(posto, terminal);
    }

    void aberta(String caixa, String terminal) {
        DO_CAIXA.putIfAbsent(caixa, terminal);
    }

    void ligarAoCaixa(String quem, String caixa) {
        if (DO_CAIXA.containsKey(caixa)) ligar(quem, DO_CAIXA.get(caixa));
    }

    static Map<String, Object> abertura(String terminal, String fundo) {
        return Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", fundo);
    }

    R abrir(String quem, Map<String, Object> pedido) {
        relogio.agora = relogio.agora.plusSeconds(1);
        ligar(quem, pedido.get("terminal").toString());
        aberta(pedido.get("id").toString(), pedido.get("terminal").toString());
        return pedir("POST", "/caixa/sessoes", quem, pedido);
    }

    /** Um caixa aberto num terminal novo. */
    String aberto(String quem, String fundo) {
        return feito(201, abrir(quem, abertura(terminal(), fundo))).texto("id");
    }

    static Map<String, Object> movimento(String valor) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "motivo", "Trocos");
    }

    R sangrar(String caixa, Map<String, Object> pedido) {
        return mover(admin, caixa, "/sangrias", pedido);
    }

    R reforcar(String caixa, Map<String, Object> pedido) {
        return mover(admin, caixa, "/reforcos", pedido);
    }

    R mover(String quem, String caixa, String rota, Map<String, Object> pedido) {
        ligarAoCaixa(quem, caixa);
        return pedir("POST", "/caixa/sessoes/" + caixa + rota, quem, pedido);
    }

    R fechar(String quem, String caixa, String contado) {
        relogio.agora = relogio.agora.plusSeconds(1);
        return pedir("POST", "/caixa/sessoes/" + caixa + "/fecho", quem, Map.of("contado", contado));
    }

    R cancelar(String quem, String caixa) {
        relogio.agora = relogio.agora.plusSeconds(1);
        return pedir("POST", "/caixa/sessoes/" + caixa + "/cancelamento", quem, Map.of("motivo", "Terminal errado"));
    }

    R consultar(String caixa) {
        return feito(200, pedir("GET", "/caixa/sessoes/" + caixa, admin, null));
    }

    /** Os totais e a diferença, para comparar de uma vez. */
    static List<String> contas(R caixa) {
        return Stream.of("totalEntradas", "totalSaidas", "esperado", "contado", "diferenca").map(caixa::texto).toList();
    }

    String idDe(String testemunho) {
        return feito(200, pedir("GET", "/sessao", testemunho, null)).texto("id");
    }

    List<String> movimentos(String caixa) {
        return feito(200, pedir("GET", "/caixa/sessoes/" + caixa + "/movimentos", admin, null)).corpo().get("itens").valueStream()
            .map(m -> m.get("tipo").asString() + " " + m.get("valor").asString()).toList();
    }

    /** Como a Faturação e o POS mexem no dinheiro: pela interface, na transacção deles. */
    void naGaveta(String caixa, Gaveta.Movimento tipo, String valor) {
        relogio.agora = relogio.agora.plus(Duration.ofSeconds(1));
        var sessao = UUID.fromString(caixa);
        var quantia = new BigDecimal(valor);
        emTransaccao(() -> {
            if (tipo == Gaveta.Movimento.DEVOLUCAO || tipo == Gaveta.Movimento.PAGAMENTO) caixas.exigirAbertaComSaldo(sessao, postoDoCaixa(sessao), quantia);
            else caixas.exigirAberta(sessao, postoDoCaixa(sessao));
            caixas.registar(sessao, tipo, quantia, "Documento de teste", "Venda", UUID.randomUUID(), UUID.randomUUID());
        });
    }

    /** O do Terminal. Um que não existe, se não houver tal caixa. */
    UUID postoDoCaixa(UUID sessao) {
        return bd.fetchOptional("SELECT posto FROM terminal_pos JOIN sessao_caixa ON terminal = terminal_pos.id WHERE sessao_caixa.id = '" + sessao + "'").map(r -> r.get(0, UUID.class)).orElseGet(UUID::randomUUID);
    }

    void emTransaccao(Runnable accao) {
        new TransactionTemplate(gestor).executeWithoutResult(t -> accao.run());
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    Gravado gravado() {
        return new Gravado(contar("terminal_pos"), contar("sessao_caixa"), contar("movimento_caixa"), contar("registo_auditoria"), contar("lancamento"),
            bd.fetch("SELECT proximo_numero - 1 FROM serie_documento ORDER BY id").getValues(0, Integer.class));
    }

    int contar(String tabela) {
        return bd.fetchCount(org.jooq.impl.DSL.table(tabela));
    }
}
