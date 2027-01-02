package mz.gestpro.nucleo.dividas;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.CodigoErro;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Um fornecedor, sem Compras na licença: as dívidas e os pagamentos são do Núcleo e não precisam dela. */
@TestPropertySource(properties = "teste.contexto=dividas")
abstract class CenarioDeDividas extends CenarioDaApi {
    @Autowired DSLContext bd;
    String fornecedor;

    @BeforeEach
    void aQuemSeDeve() {
        var compras = pedir("GET", "/modulos", admin, null).corpo().valueStream().filter(m -> m.get("codigo").asString().equals("COMPRAS")).findFirst().orElseThrow();
        assertThat(compras.get("licenciado").asBoolean()).isFalse();
        fornecedor = criarFornecedor(30);
    }

    String criarFornecedor(int diasPagamento) {
        return feito(201, pedir("POST", "/fornecedores", admin,
            Map.of("codigo", "F" + unico(), "nome", "Moageira " + unico(), "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", diasPagamento))).texto("id");
    }

    /** 300,00 sem IVA nem documento, emitida hoje e a vencer daqui a 30 dias. */
    Map<String, Object> conta(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "fornecedor", fornecedor, "descricao", "Táxi", "valor", "300", "contaDebito", "63223", "emitidaEm", relogio.agora, "venceEm", relogio.agora.plusSeconds(30 * 86_400)), mudancas);
    }

    /** Uma factura do fornecedor, com o IVA de cada taxa em «taxa base iva», e o valor certo. */
    Map<String, Object> factura(String numero, List<String> linhas, Object... mudancas) {
        var partes = linhas.stream().map(l -> l.split(" ")).toList();
        var valor = partes.stream().map(p -> d(p[1]).add(d(p[2]))).reduce(BigDecimal.ZERO, BigDecimal::add);
        return com(conta("descricao", "Manutenção da grua", "contaDebito", "63221", "valor", valor.toPlainString(), "documento", Map.of("numero", numero, "data", relogio.agora),
            "iva", Map.of("tipoAquisicao", "OUTROS_BENS_SERVICOS", "linhas", partes.stream().map(p -> Map.of("taxa", p[0], "base", p[1], "iva", p[2])).toList())), mudancas);
    }

    R registar(Map<String, Object> conta) {
        return pedir("POST", "/contas-a-pagar", admin, conta);
    }

    R registada(Map<String, Object> conta) {
        return feito(201, registar(conta));
    }

    R cancelar(Object conta, String motivo) {
        return pedir("POST", "/contas-a-pagar/" + conta + "/cancelamento", admin, com(Map.of(), "motivo", motivo));
    }

    String contaBancaria(String tipo, String conta) {
        return feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", tipo + " " + unico(), "tipo", tipo, "conta", conta))).texto("id");
    }

    /** No Posto do administrador, que fica com o Terminal. */
    String abrirCaixa(String fundo) {
        var terminal = feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão"))).texto("id");
        feito(204, pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(admin))));
        return feito(201, pedir("POST", "/caixa/sessoes", admin, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", fundo))).texto("id");
    }

    Map<String, Object> emDinheiro(String valor, String caixa) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "pagoEm", relogio.agora, "meio", "DINHEIRO", "sessaoCaixa", caixa);
    }

    Map<String, Object> porBanco(String valor, String meio, String contaBancaria) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "pagoEm", relogio.agora, "meio", meio, "contaBancaria", contaBancaria);
    }

    R pagar(Object conta, Map<String, Object> pagamento) {
        return pedir("POST", "/contas-a-pagar/" + conta + "/pagamentos", admin, pagamento);
    }

    R pago(Object conta, Map<String, Object> pagamento) {
        return feito(201, pagar(conta, pagamento));
    }

    R consultar(Object conta) {
        return feito(200, pedir("GET", "/contas-a-pagar/" + conta, admin, null));
    }

    /** Os campos pedidos, por esta ordem; nulo o que falta. */
    static List<String> campos(R r, String... campos) {
        return Arrays.stream(campos).map(r::texto).toList();
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    static BigDecimal d(String valor) {
        return new BigDecimal(valor);
    }

    static Instant em(String instante) {
        return Instant.parse(instante);
    }

    /** Uma coluna, em texto. */
    List<String> ler(String sql, Object... valores) {
        return bd.fetch(sql, valores).getValues(0, String.class);
    }

    /** Cabeçalho e partidas, pela ordem em que se gravaram. Dia de Maputo. */
    List<String> lancamento(Object id) {
        var tudo = new ArrayList<>(ler("SELECT concat_ws(' ', diario, origem, documento_tipo, (data AT TIME ZONE 'Africa/Maputo')::date, historico) FROM lancamento WHERE id = ?::uuid", id.toString()));
        tudo.addAll(ler("SELECT concat_ws(' ', conta, lado, valor) FROM partida WHERE lancamento = ?::uuid ORDER BY ordem", id.toString()));
        return tudo;
    }

    /** Tudo o que uma operação daqui pode escrever. Uma recusa tem de o deixar igual. */
    List<String> retrato() {
        var tudo = new ArrayList<String>();
        for (var t : List.of("conta_pagar", "conta_pagar_iva", "conta_pagar_cancelamento", "pagamento_fornecedor", "lancamento", "partida", "movimento_caixa", "registo_auditoria"))
            tudo.add(t + " " + bd.fetchSingle("SELECT count(*) FROM " + t).get(0));
        tudo.addAll(ler("SELECT prefixo || '/' || ano || ' ' || proximo_numero FROM serie_documento ORDER BY id"));
        return tudo;
    }

    void recusa(CodigoErro codigo, Supplier<R> pedido) {
        var antes = retrato();
        var r = pedido.get();
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(codigo);
        assertThat(retrato()).as("%s não deixa rasto", codigo).isEqualTo(antes);
    }
}
