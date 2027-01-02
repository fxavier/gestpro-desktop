package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/** Uma loja que começa em 10 de Dezembro de 2025 e anda de mês em mês. Cada teste tem a sua base, porque os meses são de todos. */
@TestPropertySource(properties = {"teste.contexto=periodos-da-api", "teste.inicio=2025-12-10T08:00:00Z"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
abstract class CenarioDePeriodos extends CenarioComDinheiro {
    static final String DEZEMBRO = "2025-12", JANEIRO = "2026-01", FEVEREIRO = "2026-02", MARCO = "2026-03", MOTIVO = "Faltava um papel do mês";

    @BeforeEach
    void semCaixaAberto() {
        fecharCaixa(caixa);
    }

    /** Com a sessão renovada: a de antes já caducou. */
    void ir(String instante) {
        relogio.agora = em(instante);
        admin = entrar("admin");
    }

    R periodo(String metodo, String caminho, Object corpo) {
        return pedir(metodo, "/contabilidade/periodos" + caminho, admin, corpo);
    }

    JsonNode mes(String mes) {
        return feito(200, periodo("GET", "/" + mes, null)).corpo();
    }

    R apurar(String mes) {
        return periodo("POST", "/" + mes + "/iva", null);
    }

    JsonNode apurado(String mes) {
        return feito(201, apurar(mes)).corpo();
    }

    R estornar(String mes) {
        return periodo("POST", "/" + mes + "/iva/estorno", Map.of("motivo", MOTIVO));
    }

    /** O apuramento que está à vista, ou um qualquer se não houver nenhum. */
    Object apuramento(String mes) {
        var visto = mes(mes).get("apuramento");
        return visto == null ? UUID.randomUUID() : visto.get("id").asString();
    }

    R declarar(String mes, String dia) {
        return declarar(mes, dia, apuramento(mes));
    }

    R declarar(String mes, String dia, Object apuramento) {
        return periodo("POST", "/" + mes + "/iva/declaracao", Map.of("apuramento", apuramento, "entregueEm", dia, "referencia", "AT-" + mes));
    }

    R fechar(String mes) {
        return fechar(mes, UUID.randomUUID());
    }

    R fechar(String mes, UUID id) {
        return periodo("POST", "/" + mes + "/fecho", Map.of("id", id));
    }

    JsonNode fechado(String mes) {
        return feito(201, fechar(mes)).corpo();
    }

    R reabrir(String mes) {
        return periodo("POST", "/" + mes + "/reabertura", Map.of("motivo", MOTIVO));
    }

    void verificar() {
        feito(200, pedir("GET", "/faturas/integridade", admin, null));
    }

    static R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    /** Recusa e não muda nada: nem documentos, nem lançamentos, nem auditoria, nem períodos. */
    R recusado(CodigoErro codigo, java.util.function.Supplier<R> pedido) {
        var antes = List.of(retrato(), dosPeriodos());
        var r = pedido.get();
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(codigo);
        assertThat(List.of(retrato(), dosPeriodos())).as("%s não deixa rasto", codigo).isEqualTo(antes);
        return r;
    }

    private List<Integer> dosPeriodos() {
        return List.of(contar("apuramento_iva"), contar("apuramento_iva_linha"), contar("apuramento_iva_estorno"), contar("apuramento_iva_declaracao"), contar("fecho_periodo"), contar("reabertura_periodo"));
    }

    /** 100,00 mais 16,00 de IVA por unidade. */
    String vendido(Instant quando, String quantidade) {
        return emitida(fatura("dataEmissao", quando, "dataVencimento", em("2026-07-20T10:00:00Z"), "linhas", List.of(linha("quantidade", quantidade, "precoUnitario", "100")))).texto("id");
    }

    String creditado(String fatura, Instant quando, String quantidade) {
        return creditada(nota(fatura, "dataEmissao", quando, "linhas", List.of(aCreditar(0, quantidade)))).texto("id");
    }

    Map<String, Object> papel(String dia) {
        return Map.of("id", UUID.randomUUID(), "numero", "A/" + unico(), "cliente", cliente, "dataEmissao", dia, "dataVencimento", "2026-07-20", "total", "116.00",
            "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100")));
    }

    R registar(Map<String, Object> papel) {
        return pedir("POST", "/faturas/contingencia", admin, papel);
    }

    R receberNoBanco(String fatura, String valor, Instant quando) {
        return receber(fatura, com(porBanco(valor, "TRANSFERENCIA", banco), "recebidoEm", quando));
    }

    static List<String> impedimentos(JsonNode periodoOuErro) {
        return periodoOuErro.get("impedimentos").valueStream().map(i -> i.get("codigo").asString()).toList();
    }

    /** «conta débitos créditos saldo», do balancete que a API refaz dos lançamentos. */
    List<String> balancete(String mes) {
        var m = java.time.YearMonth.parse(mes);
        return feito(200, pedir("GET", "/contabilidade/balancete?de=" + m.atDay(1) + "&ate=" + m.atEndOfMonth(), admin, null)).corpo().get("contas").valueStream()
            .map(c -> String.join(" ", campos(c, "codigo", "debitos", "creditos", "saldoActual"))).toList();
    }

    static List<String> gravadoNoFecho(JsonNode periodo) {
        return periodo.get("fecho").get("balancete").valueStream().map(c -> String.join(" ", campos(c, "conta", "debitos", "creditos", "saldo"))).toList();
    }

    String saldo(String mes, String conta) {
        return balancete(mes).stream().filter(l -> l.startsWith(conta + " ")).map(l -> l.substring(l.lastIndexOf(' ') + 1)).findFirst().orElse("0.00");
    }
}
