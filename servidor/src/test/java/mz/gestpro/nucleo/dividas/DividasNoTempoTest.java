package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.INSTALACAO_EM_LEITURA;
import static mz.gestpro.contratos.CodigoErro.MODULO_DESLIGADO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.SESSAO_CAIXA_FECHADA;
import static mz.gestpro.contratos.CodigoErro.SESSAO_INVALIDA;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.context.TestPropertySource;

/** O que muda só por o tempo passar, e quem pode o quê. */
@TestPropertySource(properties = "teste.contexto=dividas-no-tempo") // adianta o relógio e gasta a licença
@TestMethodOrder(MethodOrderer.MethodName.class) // o que adianta o relógio corre no fim
class DividasNoTempoTest extends CenarioDeDividas {
    private Map<String, Object> escritas(String conta) {
        var pedidos = new LinkedHashMap<String, Object>();
        pedidos.put("/contas-a-pagar", conta());
        pedidos.put("/contas-a-pagar/" + conta + "/pagamentos", porBanco("1", "TRANSFERENCIA", contaBancaria("BANCO", "121")));
        pedidos.put("/contas-a-pagar/" + conta + "/cancelamento", Map.of("motivo", "Engano"));
        return pedidos;
    }

    private static List<String> consultas(String conta) {
        return List.of("/contas-a-pagar", "/contas-a-pagar/antiguidade", "/contas-a-pagar/" + conta);
    }

    @Test
    void aQuemSoLeRecusaAsEscritasEDeixaConsultar() {
        var leitor = entrarComo("LEITURA");
        var conta = registada(conta()).texto("id");
        var pedidos = escritas(conta);
        var antes = retrato();
        pedidos.forEach((caminho, corpo) -> {
            assertThat(pedir("POST", caminho, leitor, corpo).codigo()).as(caminho).isEqualTo(SEM_PERMISSAO);
            assertThat(pedir("POST", caminho, null, corpo).codigo()).as(caminho).isEqualTo(SESSAO_INVALIDA);
        });
        assertThat(retrato()).isEqualTo(antes);
        for (var c : consultas(conta)) {
            assertThat(pedir("GET", c, leitor, null).estado()).as(c).isEqualTo(200);
            assertThat(pedir("GET", c, null, null).codigo()).as(c).isEqualTo(SESSAO_INVALIDA);
        }
        assertThat(pedir("GET", "/contas-a-pagar/contas-a-debitar", leitor, null).codigo()).as("só serve a quem cria").isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void comACaixaDesligadaPagaSePeloBancoMasNaoEmDinheiro() {
        var conta = registada(conta()).texto("id");
        var caixa = abrirCaixa("500");
        var emDinheiro = emDinheiro("1", caixa);
        for (var m : List.of("VENDAS_POS", "CAIXA")) feito(204, pedir("DELETE", "/modulos/" + m + "/ligacao", admin, null));
        try {
            recusa(MODULO_DESLIGADO, () -> pagar(conta, emDinheiro)); // é o que a Gaveta diz, mesmo com a sessão ainda aberta
            recusa(SESSAO_CAIXA_FECHADA, () -> pagar(conta, com(emDinheiro, "sessaoCaixa", null)));
            pago(conta, porBanco("1", "TRANSFERENCIA", contaBancaria("BANCO", "121")));
        } finally {
            for (var m : List.of("CAIXA", "VENDAS_POS")) feito(204, pedir("PUT", "/modulos/" + m + "/ligacao", admin, null));
        }
        pago(conta, emDinheiro);
    }

    @Test
    void venceMeiaNoiteDeMaputoDepoisDoDia() {
        var vence = em("2027-01-16T10:00:00Z");
        var inteira = registada(conta("venceEm", vence)).texto("id");
        var emParte = registada(conta("venceEm", vence)).texto("id");
        pago(emParte, porBanco("100", "TRANSFERENCIA", contaBancaria("BANCO", "121")));
        relogio.agora = em("2027-01-16T21:59:59.999Z");
        admin = entrar("admin");
        assertThat(situacoes(inteira, emParte)).containsExactly("ABERTA", "PARCIALMENTE_PAGA");
        assertThat(corrente()).isEqualTo("500.00");
        relogio.agora = em("2027-01-16T22:00:00Z");
        assertThat(situacoes(inteira, emParte)).containsExactly("VENCIDA", "VENCIDA");
        assertThat(corrente()).isEqualTo("0.00");
        pago(emParte, porBanco("200", "TRANSFERENCIA", contaBancaria("BANCO", "121")));
        assertThat(situacoes(inteira, emParte)).as("paga com atraso está paga").containsExactly("VENCIDA", "PAGA");
    }

    private List<String> situacoes(String... contas) {
        var lista = feito(200, pedir("GET", "/contas-a-pagar?fornecedor=" + fornecedor, admin, null)).corpo().get("itens").valueStream().toList();
        for (var c : lista) assertThat(c.get("situacao").asString()).isEqualTo(consultar(c.get("id").asString()).texto("situacao"));
        return List.of(contas).stream().map(c -> consultar(c).texto("situacao")).toList();
    }

    private String corrente() {
        return feito(200, pedir("GET", "/contas-a-pagar/antiguidade", admin, null)).corpo().valueStream().filter(f -> f.get("fornecedor").asString().equals(fornecedor)).findFirst().orElseThrow().get("corrente").asString();
    }

    @Test
    void zEmLeituraConsultaSeMasNadaSeRegista() {
        relogio.agora = em("2027-01-17T08:00:00Z"); // o servidor não aceita andar para trás do teste anterior
        admin = entrar("admin");
        var conta = registada(conta()).texto("id");
        var pedidos = escritas(conta);
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        var antes = retrato();
        pedidos.forEach((caminho, corpo) -> assertThat(pedir("POST", caminho, admin, corpo).codigo()).as(caminho).isEqualTo(INSTALACAO_EM_LEITURA));
        assertThat(retrato()).isEqualTo(antes);
        for (var c : consultas(conta)) assertThat(pedir("GET", c, admin, null).estado()).as(c).isEqualTo(200);
    }
}
