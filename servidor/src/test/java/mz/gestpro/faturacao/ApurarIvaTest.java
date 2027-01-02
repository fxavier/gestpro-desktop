package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Apurar, estornar, declarar, consultar e exportar o IVA de um mês, pela API (docs/contratos/periodos.md). */
class ApurarIvaTest extends CenarioDePeriodos {
    private static final Instant DIA_20_DE_DEZEMBRO = em("2025-12-20T10:00:00Z"), DIA_15_DE_JANEIRO = em("2026-01-15T10:00:00Z");

    @Autowired Lancamentos lancamentos;

    private static String totais(JsonNode apuramento) {
        return String.join(" ", campos(apuramento, "liquidado", "dedutivel", "regularizacoes", "creditoAnterior", "saldo"));
    }

    private static List<String> linhas(JsonNode apuramento) {
        return apuramento.get("linhas").valueStream().map(l -> String.join(" ", campos(l, "conta", "taxa", "base", "imposto", "divergencia"))).toList();
    }

    @Test
    void apuraPorTaxaESaldaAsContasNoUltimoInstanteDoMes() {
        ir("2025-12-20T10:00:00Z");
        var miudezas = java.util.stream.Stream.generate(() -> linha("quantidade", "1", "precoUnitario", "0.03")).limit(10);
        var tudo = java.util.stream.Stream.concat(miudezas, java.util.stream.Stream.of(linha("quantidade", "1", "precoUnitario", "100"), linha("quantidade", "1", "precoUnitario", "200", "taxaIva", "0.05"), isenta())).toList();
        emitida(fatura("dataEmissao", DIA_20_DE_DEZEMBRO, "dataVencimento", em("2026-07-20T10:00:00Z"), "linhas", tudo));
        ir("2026-01-02T08:00:00Z");
        var a = apurado(DEZEMBRO);

        assertThat(totais(a)).isEqualTo("26.00 0.00 0.00 0.00 26.00");
        assertThat(linhas(a)).containsExactly("44331 0.16 100.30 16.00 null", "44331 0.05 200.00 10.00 null", "44331 0 750.00 0.00 null", "4437 null null 26.00 null");
        assertThat(campos(a, "versao", "semIvaDasCompras", "por", "porNome", "em", "declaracao")).containsExactly("1", "true", autor.toString(), "Ana", "2026-01-02T08:00:00Z", null);
        assertThat(lancamento(a.get("lancamento").asString())).containsExactly("OP AJUSTE ApuramentoIva Apuramento IVA 2025-12", "44331 DEBITO 26.00", "4435 CREDITO 26.00", "4435 DEBITO 26.00", "4437 CREDITO 26.00");
        var l = pedir("GET", "/contabilidade/lancamentos/" + a.get("lancamento").asString(), admin, null);
        assertThat(List.of(l.texto("periodo"), l.texto("data"))).containsExactly(DEZEMBRO, "2025-12-31T21:59:59.999Z");
        assertThat(saldo(DEZEMBRO, "44331")).isEqualTo("0.00");

        var m = mes(DEZEMBRO);
        assertThat(campos(m, "mes", "estado", "saltado", "fecho", "reabertura")).containsExactly(DEZEMBRO, "IVA_APURADO", "false", null, null);
        assertThat(m.get("apuramento")).isEqualTo(a);
        assertThat(impedimentos(m)).containsExactly("INTEGRIDADE_POR_VERIFICAR");
        var lista = feito(200, periodo("GET", "", null)).corpo();
        assertThat(lista).hasSize(1);
        assertThat(lista.get(0).has("impedimentos")).isFalse();
        assertThat(lista.get(0).get("apuramento")).isEqualTo(a);
    }

    @Test
    void soSeApuraUmMesAcabadoEPelaOrdem() {
        recusado(PERIODO_POR_TERMINAR, () -> apurar(DEZEMBRO));
        recusado(PERIODO_POR_TERMINAR, () -> apurar("2026-05"));
        for (var mau : List.of("2026-13", "1999-12", "2026-1", "2026-01-01", "x")) recusado(PEDIDO_INVALIDO, () -> apurar(mau));
        vendido(em("2025-12-10T07:00:00Z"), "1");
        ir("2025-12-31T21:59:59Z");
        recusado(PERIODO_POR_TERMINAR, () -> apurar(DEZEMBRO));
        ir("2026-01-15T10:00:00Z");
        vendido(DIA_15_DE_JANEIRO, "1");
        ir("2026-03-02T08:00:00Z");
        var r = recusado(PERIODO_ANTERIOR_POR_APURAR, () -> apurar(JANEIRO));
        assertThat(r.corpo().get("detalhes").get("mes").asString()).isEqualTo(DEZEMBRO);
        assertThat(recusado(PERIODO_ANTERIOR_POR_APURAR, () -> apurar(FEVEREIRO)).corpo().get("detalhes").get("mes").asString()).as("o mais antigo").isEqualTo(DEZEMBRO);
        apurado(DEZEMBRO);
        recusado(PERIODO_JA_APURADO, () -> apurar(DEZEMBRO));
        apurado(JANEIRO);
        apurado(FEVEREIRO);
        recusado(PERIODO_SEGUINTE_APURADO, () -> apurar("2025-11"));
        assertThat(campos(mes("2025-11"), "estado", "saltado")).containsExactly("FECHADO", "true");
        assertThat(impedimentos(mes("2025-11"))).isEmpty();
        recusado(PERIODO_NAO_APURADO, () -> estornar("2025-11"));
        assertThat(feito(200, periodo("GET", "", null)).corpo().valueStream().map(m -> m.get("mes").asString())).containsExactly(FEVEREIRO, JANEIRO, DEZEMBRO);
        assertThat(campos(mes("2026-04"), "estado", "saltado")).as("um mês sem movimento existe").containsExactly("ABERTO", "false");
    }

    /** Conta o maior entre o relógio e o último instante visto. Com o relógio atrasado recusa-se, mesmo um mês acabado. */
    @Test
    void oRelogioAtrasadoNaoApura() {
        vendido(em("2025-12-10T07:00:00Z"), "1");
        ir("2026-01-01T00:01:00Z");
        pedir("GET", "/licenca", admin, null);
        relogio.agora = em("2025-12-31T21:00:00Z");
        recusado(RELOGIO_RECUADO, () -> apurar(DEZEMBRO));
        relogio.agora = em("2025-12-31T23:58:00Z");
        apurado(DEZEMBRO);
    }

    /** O último instante visto vale dentro da tolerância: o mês que já acabou não volta a começar. */
    @Test
    void cincoMinutosDeAtrasoNaoDesfazemOFimDoMes() {
        vendido(em("2025-12-10T07:00:00Z"), "1");
        ir("2025-12-31T22:02:00Z");
        pedir("GET", "/licenca", admin, null);
        relogio.agora = em("2025-12-31T21:58:00Z");
        apurado(DEZEMBRO);
    }

    /**
     * Dezembro vende, Janeiro só devolve e fica com 32,00 a favor da empresa. Fevereiro não teve nada e saltou-se. O papel de Fevereiro
     * só entra depois de estornar Março, e o crédito gasta-se uma vez.
     */
    @Test
    void umPapelDeFevereiroDepoisDeApurarMarcoNaoGastaDuasVezesOCreditoDeJaneiro() {
        ir("2025-12-20T10:00:00Z");
        var venda = vendido(DIA_20_DE_DEZEMBRO, "5");
        ir("2026-01-15T10:00:00Z");
        creditado(venda, DIA_15_DE_JANEIRO, "2");
        ir("2026-03-10T10:00:00Z");
        vendido(em("2026-03-10T09:00:00Z"), "3");
        ir("2026-04-02T08:00:00Z");
        apurado(DEZEMBRO);
        assertThat(totais(apurado(JANEIRO))).isEqualTo("-32.00 0.00 0.00 0.00 -32.00");
        assertThat(linhas(mes(JANEIRO).get("apuramento"))).containsExactly("44331 0.16 -200.00 -32.00 null", "4438 null null 32.00 null");
        assertThat(totais(apurado(MARCO))).isEqualTo("48.00 0.00 0.00 32.00 16.00");

        recusado(PERIODO_FECHADO, () -> registar(papel("2026-02-10")));
        recusado(PERIODO_SEGUINTE_APURADO, () -> apurar(FEVEREIRO));
        feito(200, estornar(MARCO));
        assertThat(campos(mes(FEVEREIRO), "estado", "saltado")).containsExactly("ABERTO", "false");
        feito(201, registar(papel("2026-02-10")));
        recusado(PERIODO_ANTERIOR_POR_APURAR, () -> apurar(MARCO));
        assertThat(totais(apurado(FEVEREIRO))).isEqualTo("16.00 0.00 0.00 32.00 -16.00");
        assertThat(totais(apurado(MARCO))).isEqualTo("48.00 0.00 0.00 16.00 32.00");
        assertThat(saldo(MARCO, "4438")).isEqualTo("0.00");
        assertThat(saldo(MARCO, "4437")).as("80 de Dezembro e 32 de Março").isEqualTo("-112.00");
    }

    @Test
    void umMesSoComRecebimentosEntreDoisComVendasApuraSeAZero() {
        ir("2025-12-20T10:00:00Z");
        var venda = vendido(DIA_20_DE_DEZEMBRO, "1");
        ir("2026-01-15T10:00:00Z");
        feito(201, receberNoBanco(venda, "50", DIA_15_DE_JANEIRO));
        ir("2026-02-10T10:00:00Z");
        vendido(em("2026-02-10T09:00:00Z"), "2");
        ir("2026-03-02T08:00:00Z");
        apurado(DEZEMBRO);
        assertThat(recusado(PERIODO_ANTERIOR_POR_APURAR, () -> apurar(FEVEREIRO)).corpo().get("detalhes").get("mes").asString()).isEqualTo(JANEIRO);
        var a = apurado(JANEIRO);
        assertThat(totais(a)).isEqualTo("0.00 0.00 0.00 0.00 0.00");
        assertThat(a.has("lancamento")).isFalse();
        assertThat(a.get("linhas")).isEmpty();
        assertThat(totais(apurado(FEVEREIRO))).isEqualTo("32.00 0.00 0.00 0.00 32.00");
    }

    @Test
    void estornarDesfazOLancamentoEOSeguinteEOutraVersao() {
        ir("2025-12-20T10:00:00Z");
        vendido(DIA_20_DE_DEZEMBRO, "1");
        recusado(PERIODO_NAO_APURADO, () -> estornar(DEZEMBRO));
        ir("2026-02-02T08:00:00Z");
        var primeiro = apurado(DEZEMBRO);
        apurado(JANEIRO);
        recusado(PERIODO_SEGUINTE_APURADO, () -> estornar(DEZEMBRO));
        for (var motivo : List.of("curto", "x".repeat(501), " ".repeat(12), "com um nulo \0 aqui")) recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + JANEIRO + "/iva/estorno", Map.of("motivo", motivo)));
        assertThat(campos(feito(200, estornar(JANEIRO)).corpo(), "estado", "apuramento")).as("sem lançamento também se estorna").containsExactly("ABERTO", null);
        recusado(PERIODO_NAO_APURADO, () -> estornar(JANEIRO));

        var r = feito(200, estornar(DEZEMBRO)).corpo();
        assertThat(campos(r, "estado", "apuramento")).containsExactly("ABERTO", null);
        assertThat(impedimentos(r)).contains("IVA_POR_APURAR");
        assertThat(saldo(DEZEMBRO, "44331")).isEqualTo("16.00");
        assertThat(saldo(DEZEMBRO, "4437")).isEqualTo("0.00");
        var contrario = bd.fetchSingle("SELECT lancamento::text FROM apuramento_iva_estorno WHERE lancamento IS NOT NULL").get(0, String.class);
        assertThat(lancamento(contrario).getFirst()).isEqualTo("OP AJUSTE Lancamento ESTORNO: Apuramento IVA 2025-12");
        assertThat(pedir("GET", "/contabilidade/lancamentos/" + contrario, admin, null).texto("data")).isEqualTo("2025-12-31T21:59:59.999Z");

        feito(201, registar(papel("2025-12-28")));
        var segundo = apurado(DEZEMBRO);
        assertThat(campos(segundo, "versao", "saldo")).containsExactly("2", "32.00");
        assertThat(segundo.get("id")).isNotEqualTo(primeiro.get("id"));
    }

    @Test
    void declararEDefinitivo() {
        ir("2025-12-20T10:00:00Z");
        vendido(DIA_20_DE_DEZEMBRO, "1");
        ir("2026-01-15T08:00:00Z");
        recusado(PERIODO_NAO_APURADO, () -> declarar(DEZEMBRO, "2026-01-10"));
        apurado(DEZEMBRO);
        recusado(PEDIDO_INVALIDO, () -> declarar(DEZEMBRO, "2025-12-30"));
        recusado(PEDIDO_INVALIDO, () -> declarar(DEZEMBRO, "2026-01-16"));
        var certo = Map.of("apuramento", apuramento(DEZEMBRO), "entregueEm", "2026-01-10", "referencia", "AT-1");
        recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/iva/declaracao", com(certo, "referencia", " ")));
        for (var falta : certo.keySet()) {
            var incompleto = new java.util.HashMap<>(certo);
            incompleto.remove(falta);
            assertThat(recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/iva/declaracao", incompleto)).corpo().get("campos").propertyNames()).containsExactly(falta);
        }
        // Quem declara é quem tem a sessão: não se diz no pedido.
        recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/iva/declaracao", com(certo, "por", UUID.randomUUID())));
        var r = feito(200, declarar(DEZEMBRO, "2026-01-15")).corpo();
        assertThat(campos(r.get("apuramento").get("declaracao"), "entregueEm", "referencia", "por", "porNome", "em"))
            .containsExactly("2026-01-15", "AT-2025-12", autor.toString(), "Ana", relogio.agora.toString());
        recusado(IVA_JA_DECLARADO, () -> declarar(DEZEMBRO, "2026-01-15"));
        recusado(IVA_JA_DECLARADO, () -> estornar(DEZEMBRO));
    }

    /** Quem declara viu um apuramento no ecrã. Se entretanto já é outro, não se grava a declaração de números que ninguém viu. */
    @Test
    void soSeDeclaraOApuramentoQueSeViu() {
        ir("2025-12-20T10:00:00Z");
        vendido(DIA_20_DE_DEZEMBRO, "1");
        ir("2026-01-15T08:00:00Z");
        var visto = apurado(DEZEMBRO).get("id").asString();
        feito(200, estornar(DEZEMBRO));
        recusado(PERIODO_NAO_APURADO, () -> declarar(DEZEMBRO, "2026-01-15", visto));
        feito(201, registar(papel("2025-12-28")));
        var novo = apurado(DEZEMBRO).get("id").asString();
        recusado(PERIODO_NAO_APURADO, () -> declarar(DEZEMBRO, "2026-01-15", visto));
        assertThat(mes(DEZEMBRO).get("apuramento").has("declaracao")).isFalse();
        assertThat(feito(200, declarar(DEZEMBRO, "2026-01-15", novo)).corpo().get("apuramento").get("declaracao").get("entregueEm").asString()).isEqualTo("2026-01-15");
    }

    /** Os cêntimos que se perdem em cada factura não são um erro. O IVA lançado sem documento é, e para os dois lados. */
    @Test
    void aDivergenciaEOQueOsDocumentosNaoExplicam() {
        ir("2025-12-20T10:00:00Z");
        for (int i = 0; i < 5; i++)
            emitida(fatura("dataEmissao", DIA_20_DE_DEZEMBRO, "dataVencimento", em("2026-07-20T10:00:00Z"), "linhas", List.of(linha("quantidade", "1", "precoUnitario", "10.03"))));
        ir("2026-01-02T08:00:00Z");
        assertThat(linhas(apurado(DEZEMBRO))).containsExactly("44331 0.16 50.15 8.00 null", "4437 null null 8.00 null");

        feito(200, estornar(DEZEMBRO));
        aMao(DIA_20_DE_DEZEMBRO, true, "421", "44331", "5.00");
        assertThat(linhas(apurado(DEZEMBRO))).containsExactly("44331 0.16 50.15 8.00 null", "44331 null null 5.00 5.00", "4437 null null 13.00 null");
        assertThat(new String(pedirBytes("/contabilidade/periodos/" + DEZEMBRO + "/iva/mapa", admin).corpo(), StandardCharsets.UTF_8)).contains("\"44331\";;;5,00;5,00");

        feito(200, estornar(DEZEMBRO));
        aMao(DIA_20_DE_DEZEMBRO, true, "44331", "421", "10.00");
        assertThat(linhas(apurado(DEZEMBRO))).containsExactly("44331 0.16 50.15 8.00 null", "44331 null null -5.00 -5.00", "4437 null null 3.00 null");
    }

    /** Ninguém lança na 4432x. Se alguém lá pusesse IVA, o pro rata não se sabe fazer. */
    @Test
    void ivaDedutivelNaoSeSabeApurar() {
        aMao(em("2025-12-15T10:00:00Z"), true, "44321", "421", "48.00");
        ir("2026-01-02T08:00:00Z");
        recusado(PRORATA_NAO_SUPORTADO, () -> apurar(DEZEMBRO));
    }

    /** Compras ainda não existe: o IVA suportado entra por {@link Lancamentos}, como ela o há-de fazer. */
    @Test
    void oIvaDasComprasNaoImpedeApurarEFicaOndeEstava() {
        ir("2025-12-20T10:00:00Z");
        vendido(DIA_20_DE_DEZEMBRO, "1");
        aMao(DIA_20_DE_DEZEMBRO, false, "44311", "421", "48.00");
        ir("2026-01-02T08:00:00Z");
        assertThat(totais(apurado(DEZEMBRO))).isEqualTo("16.00 0.00 0.00 0.00 16.00");
        assertThat(balancete(DEZEMBRO)).contains("44311 48.00 0.00 48.00");
        aMao(DIA_20_DE_DEZEMBRO, false, "44311", "421", "10.00"); // uma recepção que chega depois ainda entra
        assertThat(saldo(DEZEMBRO, "44311")).isEqualTo("58.00");
    }

    private void aMao(Instant quando, boolean fiscal, String debito, String credito, String valor) {
        transaccao.executeWithoutResult(t -> {
            lancamentos.exigirPeriodoAberto(quando, fiscal);
            lancamentos.registar(new Lancamento("OP", quando, "COMPRA", "RecebimentoCompra", UUID.randomUUID(), "Compra", autor,
                List.of(new Partida(debito, Lado.DEBITO, new BigDecimal(valor), "Compra"), new Partida(credito, Lado.CREDITO, new BigDecimal(valor), "Compra"))));
        });
    }

    @Test
    void oMapaSaiDoQueFicouGravado() {
        recusado(PERIODO_NAO_APURADO, () -> periodo("GET", "/" + DEZEMBRO + "/iva/mapa", null));
        ir("2025-12-20T10:00:00Z");
        emitida(fatura("dataEmissao", DIA_20_DE_DEZEMBRO, "dataVencimento", em("2026-07-20T10:00:00Z"), "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100"), isenta())));
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        var r = pedirBytes("/contabilidade/periodos/" + DEZEMBRO + "/iva/mapa", admin);
        assertThat(r.estado()).isEqualTo(200);
        assertThat(r.tipo()).startsWith("text/csv");
        var texto = new String(r.corpo(), StandardCharsets.UTF_8);
        assertThat(texto.lines()).containsExactly(
            "\uFEFFmes;versao;descricao;conta;taxa;base;imposto;divergencia;marca",
            "\"2025-12\";1;\"IVA liquidado nas vendas\";\"44331\";0,16;100,00;16,00;;",
            "\"2025-12\";1;\"IVA liquidado nas vendas\";\"44331\";0;750,00;0,00;;",
            "\"2025-12\";1;\"Total do IVA liquidado nas vendas\";;;;16,00;;",
            "\"2025-12\";1;\"Total do IVA dedutível\";;;;0,00;;",
            "\"2025-12\";1;\"Total das regularizações\";;;;0,00;;",
            "\"2025-12\";1;\"Crédito do mês anterior\";;;;0,00;;",
            "\"2025-12\";1;\"Saldo do apuramento: positivo a favor do Estado, negativo a favor da empresa\";;;;16,00;;",
            "\"2025-12\";1;\"Não entra o IVA das compras: o contabilista desconta-o fora do sistema\";;;;;;",
            "\"2025-12\";1;\"Não há custo das vendas: este mapa é do IVA, não é um apuramento de resultado\";;;;;;");
        assertThat(texto).doesNotContain("a pagar");
    }

    @Test
    void cadaPapelFazOSeu() {
        ir("2025-12-20T10:00:00Z");
        vendido(DIA_20_DE_DEZEMBRO, "1");
        ir("2026-01-02T08:00:00Z");
        for (var papel : List.of("OPERADOR", "LEITURA")) {
            var quem = entrarComo(papel);
            assertThat(pedir("GET", "/contabilidade/periodos", quem, null).estado()).as(papel).isEqualTo(200);
            assertThat(pedir("GET", "/contabilidade/periodos/" + DEZEMBRO, quem, null).estado()).as(papel).isEqualTo(200);
            semPermissao(quem, "iva", null);
            semPermissao(quem, "iva/estorno", Map.of("motivo", MOTIVO));
            semPermissao(quem, "iva/declaracao", Map.of("apuramento", UUID.randomUUID(), "entregueEm", "2026-01-02", "referencia", "AT"));
        }
        var gestor = entrarComo("GESTOR");
        assertThat(pedir("POST", "/contabilidade/periodos/" + DEZEMBRO + "/iva", gestor, null).texto("porNome")).isEqualTo("Uma Pessoa");
        semPermissao(gestor, "iva/declaracao", Map.of("apuramento", UUID.randomUUID(), "entregueEm", "2026-01-02", "referencia", "AT"));
        assertThat(pedir("POST", "/contabilidade/periodos/" + DEZEMBRO + "/iva/declaracao", entrarComo("FINANCEIRO"), Map.of("apuramento", apuramento(DEZEMBRO), "entregueEm", "2026-01-02", "referencia", "AT")).estado()).isEqualTo(200);
    }

    private void semPermissao(String quem, String operacao, Object corpo) {
        assertThat(pedir("POST", "/contabilidade/periodos/" + DEZEMBRO + "/" + operacao, quem, corpo).codigo()).as(operacao).isEqualTo(CodigoErro.SEM_PERMISSAO);
    }
}
