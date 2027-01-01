package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Os dados são do cliente: nenhum estado da Licença, dos módulos ou do relógio os prende. */
@TestPropertySource(properties = "teste.contexto=exportacao-licenca") // muda a licença e adianta o relógio
class ExportacaoELicencaTest extends CenarioDaExportacao {
    @Override
    protected boolean comLicenca() {
        return false;
    }

    /** Há aqui um módulo desligado e outro sem direito. */
    @Override
    boolean integridadePelaApi() {
        return false;
    }

    @Test
    void exportaSeSempre() throws Exception {
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("situacao").asString()).isEqualTo("LEITURA");
        var vazio = exportar();
        assertThat(texto(vazio.get("LEIA-ME.txt"))).contains("Empresa: por saber");
        assertThat(linhas(vazio, "vendas")).isEmpty();

        licenciar(1, List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS"));
        loja();
        var b = balcaoDe(admin, "0");
        var produto = comStock("5");
        vendida(b, venda(b, produto));

        feito(204, pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null));
        assertThat(pedir("GET", "/pos/vendas", admin, null).codigo()).isEqualTo(MODULO_DESLIGADO);
        levaAVenda();

        licenciar(2, List.of("RH"));
        assertThat(vender(b, venda(b, produto)).estado()).isEqualTo(403);
        levaAVenda();

        // Depois da Tolerância, a Instalação inteira fica em Leitura.
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        assertThat(pedir("POST", "/clientes", admin, Map.of("nome", "X", "tipo", "FISICA", "nuit", unico())).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        levaAVenda();

        // E com o relógio recuado. Um dia, para a sessão continuar a servir.
        relogio.agora = INICIO.plus(Duration.ofDays(299));
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("relogioRecuado").asBoolean()).isTrue();
        levaAVenda();
    }

    private void levaAVenda() throws Exception {
        var pacote = exportar();
        for (var ficheiro : List.of("vendas", "facturas", "caixa-sessoes")) assertThat(linhas(pacote, ficheiro)).as(ficheiro).hasSize(1);
        assertThat(linhas(pacote, "stock-movimentos")).as("a entrada e a venda").hasSize(2);
        assertThat(linhas(pacote, "empresa")).singleElement().satisfies(e -> assertThat(e).containsEntry("cidade", "Maputo").extractingByKey("nuit").isNotNull());
    }

    private void licenciar(int revisao, List<String> modulos) {
        var ficheiro = emissor.licenca(instalacao, revisao, INICIO, INICIO.plus(Duration.ofDays(200)), l -> {
            alterarLicenca(l);
            l.put("modulos", modulos);
        });
        feito(200, pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)));
    }
}
