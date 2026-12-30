package mz.gestpro.caixa;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

    @Autowired DSLContext bd;
    @Autowired Caixas caixas;
    @Autowired GanchoDeTeste gancho;
    @Autowired PlatformTransactionManager gestor;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        var limites = new HashMap<String, Object>();
        limites.put("utilizadores", 500);
        limites.put("postos", 3);
        limites.put("armazens", null);
        licenca.put("limites", limites);
    }

    @BeforeEach
    void ganchoCalado() {
        gancho.chamadas.clear();
        gancho.fazer = () -> {};
    }

    String terminal() {
        return feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão"))).texto("id");
    }

    static Map<String, Object> abertura(String terminal, String fundo) {
        return Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", fundo);
    }

    R abrir(String quem, Map<String, Object> pedido) {
        relogio.agora = relogio.agora.plusSeconds(1);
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
            if (tipo == Gaveta.Movimento.DEVOLUCAO || tipo == Gaveta.Movimento.PAGAMENTO) caixas.exigirAbertaComSaldo(sessao, quantia);
            else caixas.exigirAberta(sessao);
            caixas.registar(sessao, tipo, quantia, "Documento de teste", "Venda", UUID.randomUUID(), UUID.randomUUID());
        });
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
