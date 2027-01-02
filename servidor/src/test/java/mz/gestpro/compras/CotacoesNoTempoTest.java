package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Uma cotação responde-se e adjudica-se até ao fim do último dia, em Maputo. Um só teste: o relógio do servidor não anda para trás. */
@TestPropertySource(properties = {"teste.contexto=cotacoes-no-tempo", "teste.inicio=2027-01-15T21:50:00Z"})
class CotacoesNoTempoTest extends CenarioDeCotacoes {
    @Test
    void aValidadeAcabaAMeiaNoiteDeMaputo() {
        var a = criarFornecedor();
        var completa = resposta(preco(1, "1"), preco(2, "1"));
        var rascunho = cotacao(List.of(a), "validaAte", HOJE);
        criado("/compras/cotacoes", rascunho);
        var vazia = cotacao(List.of(), "validaAte", HOJE);
        criado("/compras/cotacoes", vazia);
        var enviada = enviada(List.of(a), "validaAte", HOJE);
        var respondida = enviada(List.of(a), "validaAte", HOJE);
        var adjudicada = enviada(List.of(a), "validaAte", HOJE);
        var cancelada = cotacao(List.of(a), "validaAte", HOJE);
        criado("/compras/cotacoes", cancelada);
        feito(200, cancelar(cancelada));
        var amanha = enviada(List.of(a), "validaAte", "2027-01-16");

        relogio.agora = Instant.parse("2027-01-15T21:59:59.999Z");
        feito(200, responder(respondida, a, completa));
        feito(200, responder(adjudicada, a, completa));
        feito(200, adjudicar(adjudicada, a));
        assertThat(cotacoes("").get("itens").valueStream().filter(i -> i.get("vencida").asBoolean())).isEmpty();
        assertThat(indicadores()).containsExactly(7, 2, 1, 1);

        relogio.agora = Instant.parse("2027-01-15T22:00:00Z");
        var antes = cotacoesGravadas();
        assertThat(enviar(rascunho).codigo()).isEqualTo(COTACAO_VENCIDA);
        assertThat(enviar(vazia).codigo()).as("a validade vê-se logo depois do estado").isEqualTo(COTACAO_VENCIDA);
        assertThat(responder(enviada, a, completa).codigo()).isEqualTo(COTACAO_VENCIDA);
        assertThat(responder(respondida, a, resposta(preco(1, "2"))).codigo()).isEqualTo(COTACAO_VENCIDA);
        assertThat(adjudicar(respondida, a).codigo()).isEqualTo(COTACAO_VENCIDA);
        noutroEstado(adjudicar(enviada, a), enviada, "ENVIADA");
        assertThat(pedir("POST", "/compras/cotacoes", admin, cotacao(List.of(a), "validaAte", HOJE)).codigo()).as("já é ontem").isEqualTo(PEDIDO_INVALIDO);
        assertThat(criado("/compras/cotacoes", enviada).texto("id")).as("repetir não depende do dia").isEqualTo(id(enviada));
        assertThat(cotacoesGravadas()).isEqualTo(antes);

        assertThat(ids(cotacoes("?estado=VENCIDA"))).containsExactlyInAnyOrder(id(rascunho), id(vazia), id(enviada), id(respondida));
        assertThat(ids(cotacoes("?estado=ENVIADA"))).as("traz também as vencidas").containsExactlyInAnyOrder(id(enviada), id(amanha));
        assertThat(indicadores()).as("as vencidas já não estão em aberto").containsExactly(7, 1, 0, 1);
        assertThat(cotada(respondida).get("vencida").asBoolean()).isTrue();
        assertThat(cotada(respondida).get("estado").asString()).isEqualTo("RESPONDIDA");
        for (var c : List.of(adjudicada, cancelada, amanha)) assertThat(cotada(c).get("vencida").asBoolean()).isFalse();

        for (var c : List.of(rascunho, enviada, respondida)) assertThat(mudada(c, cancelar(c)).get("vencida").asBoolean()).as("cancela-se mesmo vencida").isFalse();
        feito(200, responder(amanha, a, completa));
        assertThat(mudada(amanha, adjudicar(amanha, a)).get("vencedor").asString()).isEqualTo(a);
    }

    private List<Integer> indicadores() {
        var i = cotacoes("").get("indicadores");
        return List.of(i.get("total").asInt(), i.get("emAberto").asInt(), i.get("comResposta").asInt(), i.get("adjudicadas").asInt());
    }
}
