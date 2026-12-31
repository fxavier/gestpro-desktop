package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Gaveta;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=caixa-em-leitura") // muda a licença e adianta o relógio
class CaixaEmLeituraTest extends CenarioDeCaixa {
    private static int revisao;

    /** A licença é a de cada teste. */
    @Override
    protected boolean comLicenca() {
        return false;
    }

    @BeforeEach
    void licencaCompleta() {
        // O relógio pode ter ficado adiantado por outro teste: corrige-se como em produção.
        feito(204, pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, INICIO))));
        licenciar(List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS"));
    }

    @Test
    void depoisDeALicencaExpirarFechaSeOQueFicouAbertoENaoSeAbreNemSeMexe() {
        var t = terminal();
        var fechar = aberto(admin, "10");
        var cancelar = aberto(admin, "20");
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        soSeEncerra(t, fechar, cancelar, INSTALACAO_EM_LEITURA);
    }

    @Test
    void semDireitoAoModuloFicaEmLeituraEFechaSe() {
        var t = terminal();
        var fechar = aberto(admin, "10");
        var cancelar = aberto(admin, "20");
        licenciar(List.of("FATURACAO"));
        soSeEncerra(t, fechar, cancelar, MODULO_EM_LEITURA);
    }

    /** O Caixa só com terminais já tem dados do cliente. */
    @Test
    void umTerminalJaContaComoUso() {
        terminal();
        licenciar(List.of("FATURACAO"));
        feito(200, pedir("GET", "/terminais-pos", admin, null));
    }

    @Test
    void comOPosDesligadoOFechoPassaEOGanchoCorre() {
        var c = aberto(admin, "10");
        feito(204, pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null));
        try {
            feito(200, fechar(admin, c, "10"));
            assertThat(gancho.chamadas).containsExactly(UUID.fromString(c));
        } finally {
            feito(204, pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null));
        }
    }

    /** O ponto único recusa tudo num módulo desligado, seja de que classe for: para fechar, o administrador volta a ligá-lo. */
    @Test
    void comOCaixaDesligadoNadaPassaAteOVoltarALigar() {
        var t = terminal();
        var c = aberto(admin, "10");
        for (var m : List.of("VENDAS_POS", "CAIXA")) feito(204, pedir("DELETE", "/modulos/" + m + "/ligacao", admin, null));
        try {
            assertThat(abrir(admin, abertura(t, "1")).codigo()).isEqualTo(MODULO_DESLIGADO);
            assertThat(reforcar(c, movimento("1")).codigo()).isEqualTo(MODULO_DESLIGADO);
            assertThat(fechar(admin, c, "10").codigo()).isEqualTo(MODULO_DESLIGADO);
            aGavetaRecusa(c, MODULO_DESLIGADO);
        } finally {
            for (var m : List.of("CAIXA", "VENDAS_POS")) feito(204, pedir("PUT", "/modulos/" + m + "/ligacao", admin, null));
        }
        feito(200, fechar(admin, c, "10"));
    }

    @Test
    void comORelogioRecuadoOFechoPassa() {
        var c = aberto(admin, "10");
        relogio.agora = INICIO.minus(Duration.ofDays(2));
        feito(200, fechar(admin, c, "10"));
    }

    /** Desligado e depois sem direito, já não há como o ligar: fica em Leitura, e o que estava aberto fecha-se. */
    @Test
    void desligadoECaducadoNaoSeLigaMasFechaSe() {
        var c = aberto(admin, "10");
        for (var m : List.of("VENDAS_POS", "CAIXA")) feito(204, pedir("DELETE", "/modulos/" + m + "/ligacao", admin, null));
        try {
            relogio.agora = INICIO.plus(Duration.ofDays(300));
            admin = entrar("admin");
            assertThat(pedir("PUT", "/modulos/CAIXA/ligacao", admin, null).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
            feito(200, fechar(admin, c, "10"));
        } finally {
            relogio.agora = INICIO;
            admin = entrar("admin");
            licencaCompleta();
            for (var m : List.of("CAIXA", "VENDAS_POS")) feito(204, pedir("PUT", "/modulos/" + m + "/ligacao", admin, null));
        }
    }

    /** O dinheiro que vem de outro módulo não passa pelo ponto único do Caixa. */
    private void aGavetaRecusa(String caixa, CodigoErro codigo) {
        for (var tipo : List.of(Gaveta.Movimento.RECEBIMENTO, Gaveta.Movimento.DEVOLUCAO))
            assertThatThrownBy(() -> naGaveta(caixa, tipo, "1")).as("%s", tipo).isInstanceOf(Recusa.class).hasMessage(codigo.name());
    }

    private void soSeEncerra(String terminal, String porFechar, String porCancelar, CodigoErro recusa) {
        assertThat(abrir(admin, abertura(terminal, "1")).codigo()).isEqualTo(recusa);
        assertThat(sangrar(porFechar, movimento("1")).codigo()).isEqualTo(recusa);
        assertThat(reforcar(porFechar, movimento("1")).codigo()).isEqualTo(recusa);
        aGavetaRecusa(porFechar, MODULO_EM_LEITURA);
        assertThat(contas(feito(200, fechar(admin, porFechar, "9")))).containsExactly("0.00", "0.00", "10.00", "9.00", "-1.00");
        feito(200, cancelar(admin, porCancelar));
        assertThat(gancho.chamadas).containsExactly(UUID.fromString(porFechar), UUID.fromString(porCancelar));
        feito(200, pedir("POST", "/caixa/sessoes/" + porFechar + "/resumo", admin, Map.of("colunas", 42, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 3))));
        feito(200, pedir("POST", "/impressoes/prova", admin, Map.of("colunas", 42, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 3))));
        // Trocar o computador avariado do balcão não espera pela Licença.
        feito(204, ligar(terminal, Map.of("posto", postoDe(admin))));
        for (var caminho : List.of("/terminais-pos", "/caixa/sessoes", "/caixa/sessoes/" + porFechar, "/caixa/sessoes/" + porFechar + "/movimentos"))
            feito(200, pedir("GET", caminho, admin, null));
    }

    private void licenciar(List<String> modulos) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, INICIO.plus(Duration.ofDays(200)), l -> {
            alterarLicenca(l);
            l.put("modulos", modulos);
        });
        feito(200, pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)));
    }
}
