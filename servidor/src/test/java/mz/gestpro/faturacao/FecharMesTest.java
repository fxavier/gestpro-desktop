package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Fechar e reabrir um mês, pela API (docs/contratos/periodos.md). */
class FecharMesTest extends CenarioDePeriodos {
    private static final Instant DIA_20_DE_DEZEMBRO = em("2025-12-20T10:00:00Z"), DIA_15_DE_JANEIRO = em("2026-01-15T10:00:00Z"), DIA_10_DE_FEVEREIRO = em("2026-02-10T10:00:00Z");
    private static final String ACEITE = "O suporte já sabe desta factura";

    @Autowired Lancamentos lancamentos;

    /** Dezembro com duas unidades vendidas. */
    private String dezembro() {
        ir("2025-12-20T10:00:00Z");
        return vendido(DIA_20_DE_DEZEMBRO, "2");
    }

    @Test
    void gravaOBalanceteQueSeConsultaEDepoisNadaEntra() {
        var venda = dezembro();
        ir("2026-01-15T10:00:00Z");
        feito(201, receberNoBanco(venda, "100", DIA_15_DE_JANEIRO));
        recusado(PERIODO_POR_TERMINAR, () -> fechar(JANEIRO));
        apurado(DEZEMBRO);
        verificar();
        var id = UUID.randomUUID();
        var r = feito(201, fechar(DEZEMBRO, id)).corpo();

        assertThat(campos(r, "mes", "estado", "saltado", "reabertura")).containsExactly(DEZEMBRO, "FECHADO", "false", null);
        assertThat(r.get("impedimentos")).isEmpty();
        assertThat(gravadoNoFecho(r)).isEqualTo(balancete(DEZEMBRO)).containsExactly("411 232.00 0.00 232.00", "44331 32.00 32.00 0.00", "4435 32.00 32.00 0.00", "4437 0.00 32.00 -32.00", "711 0.00 200.00 200.00");
        assertThat(campos(r.get("fecho"), "id", "versao", "apuramento", "semCustoDasVendas", "integridadeAceite", "por", "porNome", "em"))
            .containsExactly(id.toString(), "1", r.get("apuramento").get("id").asString(), "true", null, autor.toString(), "Ana", "2026-01-15T10:00:00Z");

        recusado(PERIODO_JA_FECHADO, () -> fechar(DEZEMBRO));
        recusado(PERIODO_FECHADO, () -> apurar(DEZEMBRO));
        recusado(PERIODO_FECHADO, () -> estornar(DEZEMBRO));
        recusado(PERIODO_FECHADO, () -> receberNoBanco(venda, "10", DIA_20_DE_DEZEMBRO));
        recusado(PERIODO_FECHADO, () -> registar(papel("2025-12-22")));
        ir("2026-02-02T08:00:00Z");
        apurado(JANEIRO);
        verificar();
        // O saldo é o acumulado: em Janeiro só se receberam 100,00.
        assertThat(gravadoNoFecho(fechado(JANEIRO))).isEqualTo(balancete(JANEIRO)).contains("411 0.00 100.00 132.00", "711 0.00 0.00 200.00");
    }

    @Test
    void osImpedimentosVemTodosDeUmaVez() {
        dezembro();
        var caixa = abrirCaixa("0");
        ir("2026-01-15T10:00:00Z");
        vendido(DIA_15_DE_JANEIRO, "1");
        ir("2026-02-02T08:00:00Z");
        var outro = abrirCaixa("0"); // de Fevereiro: não impede Janeiro
        var r = recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(JANEIRO));
        assertThat(impedimentos(r.corpo())).containsExactly("IVA_POR_APURAR", "MES_ANTERIOR_ABERTO", "INTEGRIDADE_POR_VERIFICAR", "CAIXA_ABERTO");
        var dados = r.corpo().get("impedimentos").valueStream().map(i -> i.get("dados")).toList();
        var terminal = bd.fetchSingle("SELECT terminal::text FROM sessao_caixa WHERE id = ?", caixa).get(0, String.class);
        assertThat(dados.get(0)).isEmpty();
        assertThat(campos(dados.get(1), "mes")).containsExactly(DEZEMBRO);
        assertThat(dados.get(2)).isEmpty();
        assertThat(dados.get(3).get("terminais")).singleElement().satisfies(t -> assertThat(campos(t, "id", "nome")).containsExactly(terminal, "Balcão"));
        assertThat(mes(JANEIRO).get("impedimentos")).as("quem consulta vê os mesmos").isEqualTo(r.corpo().get("impedimentos"));
        fecharCaixa(caixa);
        fecharCaixa(outro);
    }

    /** A base não deixa lançar desequilibrado: só se vê numa base alterada por fora. */
    @Test
    void umBalanceteQueNaoBateImpede() {
        dezembro();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        asEscondidas("UPDATE partida SET valor = valor + 1 WHERE conta = '4437'");
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(DEZEMBRO)).corpo())).containsExactly("BALANCETE_DESEQUILIBRADO");
        asEscondidas("UPDATE partida SET valor = valor - 1 WHERE conta = '4437'");
        fechado(DEZEMBRO);
    }

    private void asEscondidas(String sql, Object... valores) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            assertThat(t.dsl().execute(sql, valores)).isPositive();
        });
    }

    @Test
    void umMesSoSeFechaDepoisDosAnterioresTambemDeOutroAno() {
        var venda = dezembro();
        ir("2026-01-15T10:00:00Z");
        feito(201, receberNoBanco(venda, "10", DIA_15_DE_JANEIRO)); // um mês só com recebimentos
        ir("2026-02-10T10:00:00Z");
        vendido(DIA_10_DE_FEVEREIRO, "1");
        ir("2026-03-02T08:00:00Z");
        verificar();
        for (var m : List.of(DEZEMBRO, JANEIRO, FEVEREIRO)) apurado(m);
        for (var m : List.of(DEZEMBRO, JANEIRO)) {
            var r = recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(FEVEREIRO)).corpo().get("impedimentos");
            assertThat(r).singleElement().satisfies(i -> assertThat(List.of(i.get("codigo").asString(), i.get("dados").get("mes").asString())).as("o mais antigo").containsExactly("MES_ANTERIOR_ABERTO", m));
            fechado(m);
        }
        fechado(FEVEREIRO);
        recusado(PERIODO_JA_FECHADO, () -> fechar("2025-10"));
        recusado(PERIODO_SEGUINTE_FECHADO, () -> reabrir(JANEIRO));
    }

    @Test
    void repetirOFechoDevolveOQueExisteENuncaODeOutroMes() {
        dezembro();
        ir("2026-02-02T08:00:00Z");
        verificar();
        apurado(DEZEMBRO);
        apurado(JANEIRO);
        var id = UUID.randomUUID();
        var primeiro = feito(201, fechar(DEZEMBRO, id)).corpo();
        assertThat(feito(201, fechar(DEZEMBRO, id)).corpo()).isEqualTo(primeiro);
        assertThat(contar("fecho_periodo")).isOne();
        assertThat(bd.fetchSingle("SELECT count(*) FROM registo_auditoria WHERE entidade = 'fecho_periodo'").get(0, int.class)).isOne();
        recusado(OPERACAO_JA_REGISTADA, () -> fechar(JANEIRO, id));
        assertThat(campos(mes(JANEIRO), "estado", "fecho")).containsExactly("IVA_APURADO", null);

        // Reaberto, o id está gasto: nem fecha outra vez, nem finge que está fechado, nem depois de outro o fechar.
        feito(200, reabrir(DEZEMBRO));
        recusado(OPERACAO_JA_REGISTADA, () -> fechar(DEZEMBRO, id));
        assertThat(campos(mes(DEZEMBRO), "estado", "fecho")).containsExactly("IVA_APURADO", null);
        fechado(DEZEMBRO);
        recusado(OPERACAO_JA_REGISTADA, () -> fechar(DEZEMBRO, id));
        recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/fecho", Map.of()));
    }

    @Test
    void reabreSeOUltimoEParaEmitirEPrecisoTambemEstornar() {
        dezembro();
        ir("2026-02-02T08:00:00Z");
        verificar();
        apurado(DEZEMBRO);
        recusado(PERIODO_NAO_FECHADO, () -> reabrir(DEZEMBRO));
        fechado(DEZEMBRO);
        for (var motivo : List.of("curto", "x".repeat(501), " ".repeat(12))) recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/reabertura", Map.of("motivo", motivo)));
        recusado(PERIODO_NAO_FECHADO, () -> reabrir("2025-11")); // saltado
        var r = feito(200, reabrir(DEZEMBRO)).corpo();
        assertThat(campos(r, "estado", "fecho")).containsExactly("IVA_APURADO", null);
        assertThat(campos(r.get("reabertura"), "motivo", "por", "porNome", "em")).containsExactly(MOTIVO, autor.toString(), "Ana", "2026-02-02T08:00:00Z");
        recusado(PERIODO_IVA_APURADO, () -> registar(papel("2025-12-22")));
        feito(200, estornar(DEZEMBRO));
        feito(201, registar(papel("2025-12-22")));
        apurado(DEZEMBRO);
        var outra = fechado(DEZEMBRO);
        assertThat(campos(outra.get("fecho"), "versao")).containsExactly("2");
        assertThat(outra.has("reabertura")).isFalse();
        assertThat(gravadoNoFecho(outra)).isEqualTo(balancete(DEZEMBRO));

        feito(200, declarar(DEZEMBRO, "2026-02-01")); // depois do fecho também
        recusado(IVA_JA_DECLARADO, () -> reabrir(DEZEMBRO));
        recusado(IVA_JA_DECLARADO, () -> estornar(DEZEMBRO));
    }

    /** O saldo acumulado de Março já ficou gravado: um recebimento de Fevereiro, apurado e por fechar, mudava-o. */
    @Test
    void umRecebimentoDeFevereiroNaoEntraDepoisDeFecharMarco() {
        var venda = dezembro();
        ir("2026-04-02T08:00:00Z");
        vendido(em("2026-03-20T10:00:00Z"), "1");
        verificar();
        for (var m : List.of(DEZEMBRO, FEVEREIRO, MARCO)) apurado(m);
        fechado(DEZEMBRO);
        feito(201, receberNoBanco(venda, "10", DIA_10_DE_FEVEREIRO)); // só agora Fevereiro tem movimento
        recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(MARCO));
        fechado(FEVEREIRO);
        feito(200, reabrir(FEVEREIRO));
        feito(201, receberNoBanco(venda, "10", DIA_10_DE_FEVEREIRO));
        fechado(FEVEREIRO);
        fechado(MARCO);
        recusado(PERIODO_FECHADO, () -> receberNoBanco(venda, "10", DIA_10_DE_FEVEREIRO));
        assertThat(gravadoNoFecho(mes(MARCO))).isEqualTo(balancete(MARCO));
    }

    /** Fevereiro não teve nada e apurou-se. Fechar Março fecha-o também, sem fecho próprio. */
    @Test
    void umMesApuradoSemMovimentoFechaComOSeguinte() {
        var venda = dezembro();
        ir("2026-04-02T08:00:00Z");
        vendido(em("2026-03-20T10:00:00Z"), "1");
        verificar();
        for (var m : List.of(DEZEMBRO, FEVEREIRO, MARCO)) apurado(m);
        fechado(DEZEMBRO);
        fechado(MARCO);
        assertThat(campos(mes(FEVEREIRO), "estado", "saltado", "fecho")).containsExactly("FECHADO", "false", null);
        recusado(PERIODO_FECHADO, () -> receberNoBanco(venda, "10", DIA_10_DE_FEVEREIRO));
        recusado(PERIODO_JA_FECHADO, () -> fechar(FEVEREIRO));
        recusado(PERIODO_NAO_FECHADO, () -> reabrir(FEVEREIRO));
    }

    @Test
    void comAVerificacaoEmFalhaSoFechaQuemTambemPodeReabrir() {
        var venda = dezembro();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        mudarNuit(venda, "999999999");
        verificar();
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(DEZEMBRO)).corpo())).containsExactly("INTEGRIDADE_FALHADA");
        var financeiro = entrarComo("FINANCEIRO");
        var comAceite = Map.<String, Object>of("id", UUID.randomUUID(), "integridadeAceite", ACEITE);
        recusado(SEM_PERMISSAO, () -> pedir("POST", "/contabilidade/periodos/" + DEZEMBRO + "/fecho", financeiro, comAceite));
        for (var mau : List.of("curto", " ".repeat(12))) recusado(PEDIDO_INVALIDO, () -> periodo("POST", "/" + DEZEMBRO + "/fecho", com(comAceite, "integridadeAceite", mau)));
        // Aceita só essa: o que mais faltar continua a impedir.
        var caixa = abrirCaixaEm(DIA_20_DE_DEZEMBRO);
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> periodo("POST", "/" + DEZEMBRO + "/fecho", comAceite)).corpo())).containsExactly("CAIXA_ABERTO");
        fecharCaixa(caixa);
        var r = feito(201, periodo("POST", "/" + DEZEMBRO + "/fecho", comAceite)).corpo();
        assertThat(r.get("fecho").get("integridadeAceite").asString()).isEqualTo(ACEITE);
        assertThat(bd.fetchSingle("SELECT depois ->> 'integridadeAceite' FROM registo_auditoria WHERE entidade = 'fecho_periodo'").get(0)).isEqualTo(ACEITE);
        mudarNuit(venda, bd.fetchSingle("SELECT nuit FROM cliente WHERE id = ?::uuid", cliente).get(0, String.class));
    }

    /** O relógio volta ao dia: a sessão de caixa fica com essa abertura. */
    private UUID abrirCaixaEm(Instant quando) {
        var hoje = relogio.agora;
        relogio.agora = quando;
        try {
            return abrirCaixa("0");
        } finally {
            relogio.agora = hoje;
        }
    }

    private void mudarNuit(String fatura, String nuit) {
        asEscondidas("UPDATE fatura SET cliente_nuit = ? WHERE id = ?::uuid", nuit, fatura);
    }

    /** Mesmo sem nada para aceitar, pedir que se aceite exige a permissão; e o que não foi preciso aceitar não fica escrito. */
    @Test
    void semFalhaNaoFicaNadaAceite() {
        dezembro();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        var pedido = Map.of("id", UUID.randomUUID(), "integridadeAceite", ACEITE);
        var financeiro = entrarComo("FINANCEIRO");
        recusado(SEM_PERMISSAO, () -> pedir("POST", "/contabilidade/periodos/" + DEZEMBRO + "/fecho", financeiro, pedido));
        assertThat(feito(201, periodo("POST", "/" + DEZEMBRO + "/fecho", pedido)).corpo().get("fecho").has("integridadeAceite")).isFalse();
    }

    @Test
    void cadaPapelFazOSeu() {
        dezembro();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        var fecho = Map.of("id", UUID.randomUUID());
        var caminho = "/contabilidade/periodos/" + DEZEMBRO;
        for (var papel : List.of("OPERADOR", "LEITURA", "GESTOR")) {
            var quem = entrarComo(papel);
            assertThat(pedir("POST", caminho + "/fecho", quem, fecho).codigo()).as(papel).isEqualTo(SEM_PERMISSAO);
            assertThat(pedir("POST", caminho + "/reabertura", quem, Map.of("motivo", MOTIVO)).codigo()).as(papel).isEqualTo(SEM_PERMISSAO);
        }
        var financeiro = entrarComo("FINANCEIRO");
        feito(201, pedir("POST", caminho + "/fecho", financeiro, fecho));
        assertThat(pedir("POST", caminho + "/reabertura", financeiro, Map.of("motivo", MOTIVO)).codigo()).isEqualTo(SEM_PERMISSAO);
        feito(200, reabrir(DEZEMBRO));
    }

    /** Uma verificação feita antes de o mês acabar não viu o mês todo. */
    @Test
    void aVerificacaoTemDeSerDepoisDoFimDoMes() {
        dezembro();
        ir("2025-12-31T21:59:59Z");
        verificar();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(DEZEMBRO)).corpo())).containsExactly("INTEGRIDADE_POR_VERIFICAR");
        verificar();
        fechado(DEZEMBRO);
    }

    /** Mesmo depois de uma boa: o que se sabe agora é que não se conseguiu conferir. */
    @Test
    void umaVerificacaoQueNaoChegouAoFimNaoConta() {
        dezembro();
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        assertThat(mes(DEZEMBRO).get("impedimentos")).isEmpty();
        bd.execute("ALTER TABLE nota_debito_cancelamento RENAME TO fora_do_sitio");
        try {
            assertThat(pedir("GET", "/faturas/integridade", admin, null).estado()).isEqualTo(500);
        } finally {
            bd.execute("ALTER TABLE fora_do_sitio RENAME TO nota_debito_cancelamento");
        }
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(DEZEMBRO)).corpo())).containsExactly("INTEGRIDADE_POR_VERIFICAR");
        verificar();
        fechado(DEZEMBRO);
    }

    @Test
    void osModulosDesligadosTambemImpedem() {
        dezembro();
        var caixa = abrirCaixa("0");
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        for (var m : List.of("VENDAS_POS", "CAIXA", "FATURACAO")) assertThat(pedir("DELETE", "/modulos/" + m + "/ligacao", admin, null).estado()).as(m).isIn(204, 409);
        assertThat(impedimentos(recusado(PERIODO_COM_IMPEDIMENTOS, () -> fechar(DEZEMBRO)).corpo())).containsExactly("INTEGRIDADE_POR_VERIFICAR", "CAIXA_ABERTO");
        for (var m : List.of("FATURACAO", "CAIXA", "VENDAS_POS")) feito(204, pedir("PUT", "/modulos/" + m + "/ligacao", admin, null));
        fecharCaixa(caixa);
    }

    /** A Licença dura até Junho de 2026, e a tolerância mais 15 dias. */
    @Test
    void emLeituraConsultaSeEExportaSeMasNaoSeApuraNemFecha() {
        dezembro();
        ir("2026-02-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        ir("2026-10-02T08:00:00Z");
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        recusado(INSTALACAO_EM_LEITURA, () -> apurar(JANEIRO));
        recusado(INSTALACAO_EM_LEITURA, () -> estornar(DEZEMBRO));
        recusado(INSTALACAO_EM_LEITURA, () -> declarar(DEZEMBRO, "2026-02-02"));
        recusado(INSTALACAO_EM_LEITURA, () -> fechar(DEZEMBRO));
        recusado(INSTALACAO_EM_LEITURA, () -> reabrir(DEZEMBRO));
        assertThat(mes(DEZEMBRO).get("estado").asString()).isEqualTo("IVA_APURADO");
        feito(200, periodo("GET", "", null));
        var mapa = pedirBytes("/contabilidade/periodos/" + DEZEMBRO + "/iva/mapa", admin);
        assertThat(mapa.estado()).isEqualTo(200);
        assertThat(new String(mapa.corpo(), StandardCharsets.UTF_8)).contains("32,00");
    }

    /** Compras ainda não existe: o IVA suportado entra por {@link Lancamentos}, como ela o há-de fazer. */
    @Test
    void umMesComIvaDeComprasFechaEDeixaA44311ComoEstava() {
        dezembro();
        transaccao.executeWithoutResult(t -> {
            lancamentos.exigirPeriodoAberto(DIA_20_DE_DEZEMBRO, false);
            var valor = new BigDecimal("48.00");
            lancamentos.registar(new Lancamento("OP", DIA_20_DE_DEZEMBRO, "COMPRA", "RecebimentoCompra", UUID.randomUUID(), "Compra", autor,
                List.of(new Partida("44311", Lado.DEBITO, valor, "Compra"), new Partida("421", Lado.CREDITO, valor, "Compra"))));
        });
        ir("2026-01-02T08:00:00Z");
        apurado(DEZEMBRO);
        verificar();
        assertThat(gravadoNoFecho(fechado(DEZEMBRO))).contains("44311 48.00 0.00 48.00", "44331 32.00 32.00 0.00");
    }
}
