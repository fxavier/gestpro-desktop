package mz.gestpro.nucleo.dividas;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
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
