package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.caixa.AoTerminarCaixa;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** O armazém de cada Terminal, e quem está a vender em cada caixa. */
class SessoesPosTest extends CenarioDoPos {
    @Autowired(required = false) List<AoTerminarCaixa> ganchos = List.of();

    /** Uma lista vazia passava em silêncio, e as sessões POS ficavam abertas depois do fecho. */
    @Test
    void oPosEstaLigadoAoFechoDoCaixa() {
        assertThat(ganchos).extracting(g -> g.getClass().getPackageName()).containsExactly("mz.gestpro.vendaspos");
    }

    private String armazemDe(String terminal) {
        return pedir("GET", "/pos/terminais/" + terminal + "/armazem", admin, null).texto("armazem");
    }

    private List<String> auditoria(String terminal) {
        return bd.fetch("SELECT operacao || ' ' || coalesce(antes ->> 'armazem', '-') || ' > ' || (depois ->> 'armazem') FROM registo_auditoria WHERE entidade = 'terminal_armazem' AND entidade_id = ? "
            + "ORDER BY antes ->> 'armazem' NULLS FIRST", terminal).getValues(0, String.class);
    }

    @Test
    void cadaTerminalVendeDeUmArmazemQueSePodeMudar() {
        var t = terminal();
        assertThat(pedir("GET", "/pos/terminais/" + t + "/armazem", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        for (int i = 0; i < 2; i++) feito(204, definirArmazem(t, armazem));
        assertThat(armazemDe(t)).isEqualTo(armazem);
        var outro = criarArmazem();
        feito(204, definirArmazem(t, outro));
        assertThat(armazemDe(t)).isEqualTo(outro);
        assertThat(auditoria(t)).as("repetir não muda nada").containsExactly("DEFINIR - > " + armazem, "DEFINIR " + armazem + " > " + outro);

        recusa(NAO_ENCONTRADO, () -> definirArmazem(UUID.randomUUID().toString(), armazem));
        recusa(NAO_ENCONTRADO, () -> definirArmazem(t, UUID.randomUUID()));
        recusa(PEDIDO_INVALIDO, () -> pedir("PUT", "/pos/terminais/" + t + "/armazem", admin, Map.of()));
        feito(204, pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null));
        recusa(ARMAZEM_INACTIVO, () -> definirArmazem(t, armazem));
        var operador = entrarComo("OPERADOR");
        assertThat(pedir("PUT", "/pos/terminais/" + t + "/armazem", operador, Map.of("armazem", outro)).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(feito(200, pedir("GET", "/pos/terminais/" + t + "/armazem", operador, null)).texto("armazem")).isEqualTo(outro);
    }

    @Test
    void abrirPedeOPostoOCaixaEOArmazemPorEssaOrdem() {
        var quem = entrarComo("OPERADOR");
        var t = terminal();
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> abrirSessao(quem, t));
        ligar(quem, t);
        recusa(TERMINAL_SEM_CAIXA, () -> abrirSessao(quem, t));
        var c = abrirCaixa(quem, t, "10");
        recusa(TERMINAL_SEM_ARMAZEM, () -> abrirSessao(quem, t));
        feito(204, definirArmazem(t, armazem));
        var s = feito(201, abrirSessao(quem, t));
        assertThat(campos(s.corpo(), "sessaoCaixa", "terminal", "operador", "abertaEm", "fechadaEm")).containsExactly(c, t, idDe(quem), INICIO.toString(), null);
        recusa(NAO_ENCONTRADO, () -> abrirSessao(quem, UUID.randomUUID().toString()));
        recusa(PEDIDO_INVALIDO, () -> pedir("POST", "/pos/sessoes", quem, Map.of()));
        assertThat(abrirSessao(entrarComo("FINANCEIRO"), t).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void repetirAAberturaDevolveAMesmaMesmoAoMesmoTempo() throws Exception {
        var b = balcao();
        assertThat(feito(201, abrirSessao(b.quem(), b.terminal())).texto("id")).isEqualTo(b.sessao());
        var fechada = feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", b.quem(), null));
        assertThat(fechada.texto("fechadaEm")).isNotNull();
        var novas = aoMesmoTempo(8, i -> feito(201, abrirSessao(b.quem(), b.terminal())).texto("id"));
        assertThat(novas).doesNotContain(b.sessao());
        assertThat(novas.stream().distinct()).hasSize(1);
    }

    /** O caixa é do Terminal: outro operador, no mesmo Posto, vende nele com a sessão dele. */
    @Test
    void cadaOperadorTemASuaSessaoNoMesmoCaixaESoFechaASua() {
        var b = balcao();
        var p = comStock("5");
        var segredo = mz.gestpro.PostosDeTeste.da(b.quem(), dados);
        var nome = "u" + unico();
        feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Outra Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR"))));
        var outro = entrar(nome, segredo); // sai quem lá estava
        var sua = feito(201, abrirSessao(outro, b.terminal()));
        assertThat(sua.texto("id")).isNotEqualTo(b.sessao());
        assertThat(sua.texto("sessaoCaixa")).isEqualTo(b.caixa());
        recusa(SESSAO_POS_DE_OUTRO, () -> pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", outro, null));
        recusa(SESSAO_POS_DE_OUTRO, () -> pedir("POST", "/pos/vendas", outro, venda(b, p)));
        var dele = new Balcao(outro, b.terminal(), b.caixa(), sua.texto("id"));
        assertThat(vendida(dele, venda(dele, p)).texto("operador")).isEqualTo(idDe(outro));
        assertThat(esperado(b.caixa())).isEqualTo("1116.00");
        recusa(NAO_ENCONTRADO, () -> pedir("POST", "/pos/sessoes/" + UUID.randomUUID() + "/fecho", outro, null));
    }

    @Test
    void fecharOuCancelarOCaixaFechaAsSessoesDeleESoAsDele() {
        var b = balcao();
        var outro = balcao();
        relogio.agora = INICIO.plusSeconds(60);
        feito(200, fecharCaixa(b, "1000"));
        assertThat(aberta(b.sessao())).isFalse();
        var fechada = feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", b.quem(), null));
        assertThat(fechada.texto("fechadaEm")).as("fechou-a o caixa; repetir não muda a hora").isEqualTo(INICIO.plusSeconds(60).toString());
        relogio.agora = INICIO.plusSeconds(90);
        assertThat(feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", b.quem(), null)).corpo()).isEqualTo(fechada.corpo());
        assertThat(feito(201, abrirSessao(outro.quem(), outro.terminal())).texto("id")).isEqualTo(outro.sessao());

        var cancelado = balcao("GESTOR", "0");
        feito(200, pedir("POST", "/caixa/sessoes/" + cancelado.caixa() + "/cancelamento", cancelado.quem(), Map.of("motivo", "Terminal errado")));
        assertThat(aberta(cancelado.sessao())).isFalse();
        assertThat(feito(200, pedir("POST", "/pos/sessoes/" + cancelado.sessao() + "/fecho", cancelado.quem(), null)).texto("fechadaEm")).isEqualTo(INICIO.plusSeconds(90).toString());
    }

    /**
     * Abrir a sessão enquanto o caixa fecha: o gancho já passou e não a viu. Fica órfã, não vende, e fecha-se quando o operador
     * abrir outra, seja em que Terminal for.
     */
    @Test
    void umaSessaoOrfaNaoVendeEFechaSeNaAberturaSeguinte() throws Exception {
        var b = balcao();
        var p = comStock("5");
        feito(200, pedir("POST", "/pos/sessoes/" + b.sessao() + "/fecho", b.quem(), null));
        var r = aMeio(() -> abrirSessao(b.quem(), b.terminal()), "sessao_pos", () -> fecharCaixa(b, "1000"));
        assertThat(r.esperou()).isTrue();
        feito(200, r.segundo());
        var orfa = feito(201, r.primeiro()).texto("id");
        assertThat(aberta(orfa)).isTrue();
        recusa(SESSAO_CAIXA_FECHADA, () -> vender(b, venda(new Balcao(b.quem(), b.terminal(), b.caixa(), orfa), p)));

        var outra = balcaoDe(b.quem(), "0");
        assertThat(aberta(orfa)).isFalse();
        assertThat(aberta(outra.sessao())).isTrue();
    }

    /** Com caixas abertos em dois Terminais, abrir num não fecha o outro. */
    @Test
    void abrirNoutroTerminalNaoFechaASessaoQueAindaTemCaixa() {
        var b = balcao();
        var outro = balcaoDe(b.quem(), "0");
        assertThat(aberta(b.sessao())).isTrue();
        assertThat(aberta(outro.sessao())).isTrue();
    }

    @Test
    void abrirDepoisDeOFechoTerPassadoPeloGanchoRecusaSe() throws Exception {
        var b = balcao();
        var r = aMeio(() -> fecharCaixa(b, "1000"), "sessao_pos", () -> abrirSessao(b.quem(), b.terminal()));
        feito(200, r.primeiro());
        assertThat(r.esperou()).isTrue();
        assertThat(r.segundo().codigo()).isEqualTo(SESSAO_CAIXA_FECHADA);
    }

    private boolean aberta(String sessao) {
        return valor(boolean.class, "SELECT fechada_em IS NULL FROM sessao_pos WHERE id = '" + sessao + "'");
    }
}
