package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** O que se pode fazer no POS conforme o estado dele e dos três módulos de que depende. */
@TestPropertySource(properties = "teste.contexto=pos-licenca") // muda a licença e adianta o relógio
class PosELicencaTest extends CenarioDoPos {
    private static final List<String> TODOS = List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS");
    private static int revisao;

    private Balcao b;
    private String produto, venda;

    /** A licença é a de cada teste. */
    @Override
    protected boolean comLicenca() {
        return false;
    }

    /** Com a Faturação desligada não se consulta; lê-se a base. */
    @Override
    boolean integridadePelaApi() {
        return false;
    }

    private void licenciar(List<String> modulos) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, INICIO.plus(Duration.ofDays(200)), l -> {
            alterarLicenca(l);
            l.put("modulos", modulos);
        });
        feito(200, pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)));
    }

    private String estadoDoPos() {
        return pedir("GET", "/modulos", admin, null).corpo().valueStream().filter(m -> m.get("codigo").asString().equals("VENDAS_POS")).findFirst().orElseThrow().get("estado").asString();
    }

    @BeforeEach
    void umaVendaFeita() {
        // O relógio pode ter ficado adiantado por outro teste: corrige-se como em produção.
        feito(204, pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, INICIO))));
        licenciar(TODOS);
        loja();
        b = balcaoDe(admin, "0");
        produto = comStock("5");
        venda = vendida(b, venda(b, produto)).texto("id");
    }

    /** Só consultar, fechar a sessão POS e fechar o caixa. O resto recusa-se sem deixar rasto. */
    private void soSeConsultaEFecha(CodigoErro recusa) {
        b = new Balcao(admin, b.terminal(), b.caixa(), b.sessao());
        var antes = retrato();
        assertThat(escritas().map(R::codigo)).containsOnly(recusa);
        assertThat(retrato()).isEqualTo(antes);
        for (var caminho : consultas()) feito(200, pedir("GET", caminho, admin, null));
        assertThat(feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", admin, null)).texto("fechadaEm")).isNotNull();
        feito(200, fecharCaixa(b, "116"));
    }

    private Stream<R> escritas() {
        return Stream.of(definirArmazem(b.terminal(), armazem), abrirSessao(admin, b.terminal()), vender(b, venda(b, produto)), devolver(admin, venda, devolucao(por("DINHEIRO", "116"))),
            devolver(admin, venda, parte(0, "0.5", por("DINHEIRO", "58"))));
    }

    private List<String> consultas() {
        return List.of("/pos/terminais/" + b.terminal() + "/armazem", "/pos/produtos?terminal=" + b.terminal(), "/pos/vendas", "/pos/vendas/" + venda);
    }

    @Test
    void semDireitoAQualquerDosQuatroModulosOPosFicaEmLeitura() {
        for (var falta : TODOS) {
            var restantes = new ArrayList<>(TODOS);
            restantes.remove(falta);
            licenciar(restantes);
            assertThat(estadoDoPos()).as(falta).isEqualTo("LEITURA");
            soSeConsultaEFecha(MODULO_EM_LEITURA);
            umaVendaFeita();
        }
    }

    @Test
    void depoisDeALicencaExpirarSoSeConsultaEFecha() {
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        soSeConsultaEFecha(INSTALACAO_EM_LEITURA);
    }

    @Test
    void comOPosDesligadoNadaPassaMasOFechoDoCaixaFechaASessao() {
        feito(204, pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null));
        try {
            assertThat(Stream.concat(escritas(), consultas().stream().map(c -> pedir("GET", c, admin, null))).map(R::codigo)).containsOnly(MODULO_DESLIGADO);
            feito(200, fecharCaixa(b, "116"));
        } finally {
            feito(204, pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null));
        }
        assertThat(vender(b, venda(b, produto)).codigo()).isEqualTo(SESSAO_POS_FECHADA);
        assertThat(feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", admin, null)).texto("fechadaEm")).isEqualTo(INICIO.toString());
    }

    /** Desligar um deles sem desligar o POS não se pode: o POS nunca fica a vender sem os outros. */
    @Test
    void osModulosDeQueOPosDependeNaoSeDesligamComEleLigado() {
        for (var m : List.of("FATURACAO", "INVENTARIO", "CAIXA")) assertThat(pedir("DELETE", "/modulos/" + m + "/ligacao", admin, null).codigo()).as(m).isEqualTo(MODULO_COM_DEPENDENTES);
    }

    /** A partir do primeiro Terminal com armazém já há dados do cliente para ler. */
    @Test
    void oUsoContaDesdeOPrimeiroTerminalComArmazem() {
        assertThat(bd.fetchCount(mz.gestprobd.Tables.TERMINAL_ARMAZEM)).isPositive();
        licenciar(List.of("FATURACAO"));
        assertThat(estadoDoPos()).isEqualTo("LEITURA");
    }
}
