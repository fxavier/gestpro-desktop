package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.APROVACAO_NECESSARIA;
import static mz.gestpro.contratos.CodigoErro.EXIGE_PALAVRA_PASSE;
import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.TERMINAL_DE_OUTRO_POSTO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.Recusa;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Em que computador funciona cada Terminal POS, e o que só se faz nele. */
class TerminalEPostoTest extends CenarioDeCaixa {
    private static final String PIN = "739158";

    @Test
    void umPostoSoTemUmTerminalELargaOQueTinha() {
        var um = terminal();
        var outro = terminal();
        var operador = entrarComo("OPERADOR");
        feito(204, ligar(um, Map.of("posto", postoDe(operador))));
        assertThat(visto(operador, um)).isEqualTo(postoDe(operador) + " deste");
        assertThat(visto(admin, um)).isEqualTo(postoDe(operador) + " de outro");

        for (int i = 0; i < 2; i++) feito(204, ligar(outro, Map.of("posto", postoDe(operador))));
        assertThat(visto(operador, um)).isEqualTo("nenhum de outro");
        assertThat(visto(operador, outro)).isEqualTo(postoDe(operador) + " deste");
        for (int i = 0; i < 2; i++) feito(204, ligar(outro, Map.of()));
        assertThat(visto(operador, outro)).isEqualTo("nenhum de outro");

        // Também o que o Posto largou sem ninguém o pedir. Repetir não muda nada, logo não se regista.
        assertThat(mudancas(um)).containsExactlyInAnyOrder("nenhum > " + postoDe(admin), postoDe(admin) + " > nenhum", "nenhum > " + postoDe(operador), postoDe(operador) + " > nenhum");
        assertThat(mudancas(outro)).containsExactlyInAnyOrder("nenhum > " + postoDe(admin), postoDe(admin) + " > " + postoDe(operador), postoDe(operador) + " > nenhum");
    }

    @Test
    void soSeLigaAUmPostoActivo() {
        var t = terminal();
        var segredo = emparelhar();
        var sessao = entrar("admin", segredo);
        var desactivado = postoDe(sessao);
        feito(204, pedir("DELETE", "/postos/" + desactivado + "/activacao", admin, null));
        for (var posto : List.of(desactivado, UUID.randomUUID().toString())) assertThat(ligar(t, Map.of("posto", posto)).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(ligar(UUID.randomUUID().toString(), Map.of("posto", postoDe(admin))).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(ligar(t, Map.of("posto", "x")).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(visto(admin, t)).isEqualTo(postoDe(admin) + " deste");
        assertThat(pedir("PUT", "/terminais-pos/" + t + "/posto", entrarComo("OPERADOR"), Map.of()).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void soNoPostoDoTerminalSeAbreESeMexeNoDinheiroMasFechaSeEmQualquer() {
        var t = terminal();
        // A mesma pessoa, noutro computador: não é por ela que se recusa.
        var noutro = entrar("admin", emparelhar());
        var pedido = abertura(t, "100");
        assertThat(pedir("POST", "/caixa/sessoes", noutro, pedido).codigo()).isEqualTo(TERMINAL_DE_OUTRO_POSTO);
        var c = feito(201, pedir("POST", "/caixa/sessoes", admin, pedido)).texto("id");
        var antes = gravado();
        for (var rota : List.of("/reforcos", "/sangrias"))
            assertThat(pedir("POST", "/caixa/sessoes/" + c + rota, noutro, movimento("1")).codigo()).as(rota).isEqualTo(TERMINAL_DE_OUTRO_POSTO);
        assertThat(gravado()).isEqualTo(antes);
        feito(200, fechar(noutro, c, "100"));

        var cancelado = feito(201, pedir("POST", "/caixa/sessoes", admin, abertura(t, "1"))).texto("id");
        feito(200, cancelar(noutro, cancelado));
        feito(204, ligar(t, Map.of()));
        assertThat(pedir("POST", "/caixa/sessoes", admin, abertura(t, "1")).codigo()).as("sem Posto nenhum").isEqualTo(TERMINAL_DE_OUTRO_POSTO);
    }

    @Test
    void mudarDePostoComOCaixaAbertoEContinuarNoOutroERepetirRespondeIgual() {
        var t = terminal();
        var noutro = entrar("admin", emparelhar());
        var pedido = abertura(t, "100");
        var c = feito(201, pedir("POST", "/caixa/sessoes", admin, pedido)).texto("id");
        var sangria = movimento("10");
        feito(201, pedir("POST", "/caixa/sessoes/" + c + "/sangrias", admin, sangria));
        feito(204, ligar(t, Map.of("posto", postoDe(noutro))));

        assertThat(pedir("POST", "/caixa/sessoes/" + c + "/reforcos", admin, movimento("5")).codigo()).isEqualTo(TERMINAL_DE_OUTRO_POSTO);
        feito(201, pedir("POST", "/caixa/sessoes/" + c + "/reforcos", noutro, movimento("5")));
        // A resposta perdeu-se antes da mudança: o Posto antigo repete e ouve o mesmo.
        feito(201, pedir("POST", "/caixa/sessoes", admin, pedido));
        feito(201, pedir("POST", "/caixa/sessoes/" + c + "/sangrias", admin, sangria));
        assertThat(movimentos(c)).containsExactlyInAnyOrder("ABERTURA 100.00", "SANGRIA 10.00", "REFORCO 5.00");
    }

    @Test
    void duasTrocasCruzadasAoMesmoTempoNaoDaoImpasse() throws Exception {
        var t = List.of(terminal(), terminal());
        var p = List.of(postoDe(entrarComo("OPERADOR")), postoDe(entrarComo("OPERADOR")));
        for (int volta = 0; volta < 15; volta++) {
            for (int i = 0; i < 2; i++) feito(204, ligar(t.get(i), Map.of("posto", p.get(i))));
            aoMesmoTempo(2, i -> feito(204, ligar(t.get(i), Map.of("posto", p.get(1 - i)))));
            assertThat(t.stream().map(x -> visto(admin, x)).filter(x -> !x.startsWith("nenhum"))).doesNotHaveDuplicates().isNotEmpty();
        }
    }

    /** A verificação que o POS vai usar. */
    @Test
    void aInterfaceDoCaixaFazAMesmaVerificacao() {
        var t = UUID.fromString(terminal());
        caixas.exigirNoPosto(t, UUID.fromString(postoDe(admin)));
        for (var par : List.of(List.of(t, UUID.randomUUID()), List.of(UUID.randomUUID(), UUID.fromString(postoDe(admin)))))
            assertThatThrownBy(() -> caixas.exigirNoPosto(par.get(0), par.get(1))).isInstanceOf(Recusa.class)
                .hasMessage(par.get(0).equals(t) ? "TERMINAL_DE_OUTRO_POSTO" : "NAO_ENCONTRADO");
    }

    @Test
    void oCaixaDeOutroFechaSeComAAprovacaoDeUmSupervisorQueFicaNaAuditoria() {
        var operador = entrarComo("OPERADOR");
        var financeiro = entrarComo("FINANCEIRO");
        var gestor = comPin("GESTOR");
        var fechado = aberto(operador, "10");
        var cancelado = aberto(operador, "10");
        for (var acto : List.of(List.of(fechado, "/fecho"), List.of(cancelado, "/cancelamento"))) {
            var caminho = "/caixa/sessoes/" + acto.get(0) + acto.get(1);
            Map<String, Object> corpo = acto.get(1).equals("/fecho") ? Map.of("contado", "10") : Map.of("motivo", "Terminal errado");
            assertThat(pedir("POST", caminho, financeiro, corpo).codigo()).isEqualTo(APROVACAO_NECESSARIA);
            var r = pedirDe(PostosDeTeste.da(financeiro, dados), "POST", caminho, financeiro, corpo, "X-GestPro-Aprovador", idDe(gestor), "X-GestPro-Aprovacao", PIN);
            assertThat(feito(200, r).texto("terminadaPor")).isEqualTo(idDe(financeiro));
            assertThat(aprovacoes(acto.get(0))).containsExactly(idDe(financeiro) + " " + idDe(gestor));
        }
        var proprio = aberto(operador, "10");
        feito(200, fechar(operador, proprio, "10"));
        assertThat(aprovacoes(proprio)).as("não precisou").containsExactly(idDe(operador) + " -");
    }

    /** Tudo o que um operador faz ao caixa durante o turno, sem palavra-passe. A lista completa prova-a PinTest. */
    @Test
    void comASessaoPorPinAbreSeMexeSeEFechaSe() {
        var palavraPasse = comPin("OPERADOR");
        var segredo = PostosDeTeste.da(palavraPasse, dados);
        var t = terminal();
        ligar(palavraPasse, t);
        var aberta = feito(201, pedirDe(segredo, "POST", "/sessao/pin", null, Map.of("utilizador", idDe(palavraPasse), "pin", PIN)));
        var porPin = aberta.texto("testemunho");
        PostosDeTeste.abriu(porPin, segredo);

        var c = feito(201, pedir("POST", "/caixa/sessoes", porPin, abertura(t, "100"))).texto("id");
        feito(201, pedir("POST", "/caixa/sessoes/" + c + "/reforcos", porPin, movimento("5")));
        feito(201, pedir("POST", "/caixa/sessoes/" + c + "/sangrias", porPin, movimento("15")));
        assertThat(contas(feito(200, fechar(porPin, c, "90")))).containsExactly("5.00", "15.00", "90.00", "90.00", "0.00");
        assertThat(pedir("PUT", "/terminais-pos/" + t + "/posto", porPin, Map.of()).codigo()).isEqualTo(EXIGE_PALAVRA_PASSE);
    }

    private String comPin(String papel) {
        var quem = entrarComo(papel);
        feito(204, pedir("PUT", "/sessao/pin", quem, Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)));
        return quem;
    }

    private String visto(String quem, String terminal) {
        JsonNode t = feito(200, pedir("GET", "/terminais-pos", quem, null)).corpo().get("itens").valueStream().filter(x -> x.get("id").asString().equals(terminal)).findFirst().orElseThrow();
        return (t.has("posto") ? t.get("posto").asString() : "nenhum") + (t.get("destePosto").asBoolean() ? " deste" : " de outro");
    }

    private List<String> mudancas(String terminal) {
        return bd.fetch("SELECT coalesce(nullif(antes ->> 'posto', ''), 'nenhum') || ' > ' || coalesce(nullif(depois ->> 'posto', ''), 'nenhum') FROM registo_auditoria "
            + "WHERE entidade = 'terminal_pos' AND entidade_id = ? AND operacao = 'LIGAR'", terminal).getValues(0, String.class);
    }

    private List<String> aprovacoes(String caixa) {
        return bd.fetch("SELECT autor::text || ' ' || coalesce(depois ->> 'aprovadaPor', '-') FROM registo_auditoria WHERE entidade = 'sessao_caixa' AND entidade_id = ?", caixa).getValues(0, String.class);
    }
}
