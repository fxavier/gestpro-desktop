package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import endpointsdeteste.EndpointsDeTeste;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.OperacaoDoContrato;
import mz.gestpro.PostosDeTeste;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** Entrar por PIN e aprovar com ele, por HTTPS. A operação aprovável é de teste: as verdadeiras são da caixa e do POS. */
@TestPropertySource(properties = "teste.contexto=pin")
@Import(EndpointsDeTeste.AprovacoesDeTeste.class)
class PinTest extends CenarioDaApi {
    /** Tudo a que um caixa entrado por PIN chega. Acrescentar uma linha é uma decisão. */
    private static final Set<String> POR_PIN = Set.of("consultarSessao", "sair", "listarModulos", "consultarLicenca", "listarAvisos",
        "listarTerminais", "listarSessoesDeCaixa", "abrirCaixa", "consultarSessaoDeCaixa", "listarMovimentosDeCaixa", "reforcarCaixa", "sangrarCaixa", "fecharCaixa", "cancelarCaixa",
        "abrirSessaoPos", "fecharSessaoPos", "procurarProdutosPos", "listarVendas", "vender", "consultarVenda", "devolverVenda",
        "imprimirDocumento", "imprimirNotaDeCredito", "imprimirNotaDeDebito", "registarResultado", "folhaDeTeste", "imprimirResumoDeCaixa");
    private static final String PIN = "739158", ERRADO = "862047";

    @Autowired DSLContext bd;

    /** Com sessão por palavra-passe aberta no seu Posto. */
    private record Pessoa(String id, String nome, String posto, String sessao) {}

    private Pessoa pessoa(String papel) {
        var nome = "u" + unico();
        var id = pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Pessoa " + nome, "palavraPasse", PALAVRA_PASSE, "papeis", List.of(papel))).texto("id");
        var posto = emparelhar();
        return new Pessoa(id, nome, posto, entrar(nome, posto));
    }

    private Pessoa comPin(String papel) {
        var p = pessoa(papel);
        assertThat(definir(p, PALAVRA_PASSE, PIN).estado()).isEqualTo(204);
        return p;
    }

    private R definir(Pessoa p, String palavraPasse, String pin) {
        return pedir("PUT", "/sessao/pin", p.sessao(), Map.of("palavraPasse", palavraPasse, "pin", pin));
    }

    private R entrarComPin(String posto, Pessoa p, String pin) {
        var r = pedirDe(posto, "POST", "/sessao/pin", null, Map.of("utilizador", p.id(), "pin", pin));
        if (r.estado() == 201) PostosDeTeste.abriu(r.texto("testemunho"), posto);
        return r;
    }

    /** Com sessão por PIN aberta. */
    private String caixa(Pessoa p) {
        var r = entrarComPin(p.posto(), p, PIN);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("testemunho");
    }

    @Test
    void umaSessaoPorPinSoChegaAsOperacoesDaLista() {
        var contrato = OperacaoDoContrato.todas();
        assertThat(contrato).filteredOn(OperacaoDoContrato::porPin).extracting(OperacaoDoContrato::id).containsExactlyInAnyOrderElementsOf(POR_PIN);

        var alguem = comPin("ADMIN");
        var passam = new TreeSet<String>();
        for (var o : contrato) {
            if (o.publica()) continue;
            var sessao = caixa(alguem); // a anterior pode ter saído
            if (pedir(o.metodo(), o.exemplo(), sessao, null).codigo() != EXIGE_PALAVRA_PASSE) passam.add(o.id());
        }
        var feitas = new TreeSet<>(POR_PIN);
        for (var o : contrato) if (o.porConstruir()) feitas.remove(o.id());
        assertThat(passam).isEqualTo(feitas);
    }

    @Test
    void aQuintaFalhaBloqueiaMesmoComVinteAoMesmoTempoESoAPalavraPasseDesbloqueia() throws Exception {
        var p = comPin("OPERADOR");
        var codigos = aoMesmoTempo(20, i -> entrarComPin(p.posto(), p, ERRADO).codigo());
        assertThat(Collections.frequency(codigos, PIN_ERRADO)).isEqualTo(5);
        assertThat(Collections.frequency(codigos, PIN_BLOQUEADO)).isEqualTo(15);
        assertThat(entrarComPin(p.posto(), p, PIN).codigo()).isEqualTo(PIN_BLOQUEADO);
        relogio.agora = INICIO.plus(Duration.ofDays(1)).plusSeconds(1);
        admin = entrar("admin");
        assertThat(entrarComPin(emparelhar(), p, PIN).codigo()).as("um dia depois, noutro Posto").isEqualTo(PIN_BLOQUEADO);

        entrar(p.nome(), p.posto());
        assertThat(entrarComPin(p.posto(), p, PIN).estado()).isEqualTo(201);
        assertThat(accoes(p)).contains("PIN_FALHADO", "PIN_BLOQUEADO", "ENTRADA_POR_PIN");
        assertThat(bd.fetchSingle("SELECT count(*), count(posto), count(DISTINCT posto) FROM registo_acesso WHERE accao LIKE 'PIN_%ADO' AND accao NOT IN ('PIN_APAGADO') AND utilizador = '" + p.id() + "'").intoList())
            .as("cinco falhas e um bloqueio, todos com o Posto").isEqualTo(java.util.List.of(6L, 6L, 1L));
    }

    @Test
    void acertarOuDefinirOutroPinPoeAContagemAZero() {
        var p = comPin("OPERADOR");
        for (var i = 0; i < 4; i++) assertThat(entrarComPin(p.posto(), p, ERRADO).codigo()).isEqualTo(PIN_ERRADO);
        assertThat(entrarComPin(p.posto(), p, PIN).estado()).isEqualTo(201);
        for (var i = 0; i < 4; i++) assertThat(entrarComPin(p.posto(), p, ERRADO).codigo()).isEqualTo(PIN_ERRADO);
        assertThat(entrarComPin(p.posto(), p, PIN).estado()).isEqualTo(201);

        var sessao = entrar(p.nome(), p.posto());
        for (var i = 0; i < 5; i++) assertThat(entrarComPin(emparelhar(), p, ERRADO).codigo()).isEqualTo(PIN_ERRADO);
        assertThat(entrarComPin(p.posto(), p, PIN).codigo()).isEqualTo(PIN_BLOQUEADO);
        assertThat(definir(new Pessoa(p.id(), p.nome(), p.posto(), sessao), PALAVRA_PASSE, ERRADO).estado()).isEqualTo(204);
        assertThat(entrarComPin(p.posto(), p, ERRADO).estado()).isEqualTo(201);
    }

    @Test
    void oPinCertoNaoServeForaDeUmPostoActivo() {
        var p = comPin("OPERADOR");
        assertThat(entrarComPin(null, p, PIN).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        var outro = emparelhar();
        var id = pedir("GET", "/postos", entrar("admin", outro), null).corpo().get("itens").valueStream().filter(x -> x.get("esteProprio").asBoolean()).findFirst().orElseThrow().get("id").asString();
        assertThat(entrarComPin(outro, p, PIN).estado()).isEqualTo(201);
        assertThat(pedir("DELETE", "/postos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(entrarComPin(outro, p, PIN).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
    }

    @Test
    void trocarDeOperadorTerminaASessaoAnteriorDoPosto() {
        var gerente = pessoa("GESTOR");
        var caixa = comPin("OPERADOR");
        var nova = entrarComPin(gerente.posto(), caixa, PIN).texto("testemunho");
        assertThat(pedir("GET", "/sessao", gerente.sessao(), null).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/sessao", nova, null).texto("nomeUtilizador")).isEqualTo(caixa.nome());
    }

    @Test
    void aSessaoPorPinAcabaAoFimDeQuinzeMinutosSemUsoOuDozeHoras() {
        var p = comPin("OPERADOR");
        var sessao = caixa(p);
        var agora = INICIO;
        while (agora.isBefore(INICIO.plus(Duration.ofHours(12)).minus(Duration.ofMinutes(14)))) {
            agora = agora.plus(Duration.ofMinutes(14));
            relogio.agora = agora;
            assertThat(pedir("GET", "/sessao", sessao, null).estado()).as("%s", agora).isEqualTo(200);
        }
        relogio.agora = INICIO.plus(Duration.ofHours(12));
        assertThat(pedir("GET", "/sessao", sessao, null).codigo()).as("doze horas, sempre em uso").isEqualTo(SESSAO_INVALIDA);

        var parada = caixa(p);
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(15));
        assertThat(pedir("GET", "/sessao", parada, null).codigo()).as("quinze minutos parada").isEqualTo(SESSAO_INVALIDA);
    }

    @Test
    void osPinsFracosSaoRecusadosENaoGastamTentativas() {
        var p = pessoa("OPERADOR");
        for (var fraco : List.of("0000", "777777", "1234", "456789", "9876", "4321", "8901"))
            for (var i = 0; i < 2; i++) assertThat(definir(p, "palavra-passe errada", fraco).codigo()).as(fraco).isEqualTo(PIN_FRACO);
        for (var invalido : List.of("", "123", "1234567", "12a4", "१२३४")) assertThat(definir(p, PALAVRA_PASSE, invalido).codigo()).as(invalido).isEqualTo(PEDIDO_INVALIDO);
        for (var bom : List.of("1357", "2580", "112233")) assertThat(definir(p, PALAVRA_PASSE, bom).estado()).as(bom).isEqualTo(204);
    }

    @Test
    void definirOPinComAPalavraPasseErradaContaParaOBloqueio() {
        var p = pessoa("OPERADOR");
        for (var i = 0; i < 10; i++) assertThat(definir(p, "palavra-passe errada", PIN).codigo()).isEqualTo(CREDENCIAIS_INVALIDAS);
        assertThat(definir(p, PALAVRA_PASSE, PIN).codigo()).isEqualTo(CONTA_BLOQUEADA);
        assertThat(operadores()).doesNotContain(p.id());
    }

    @Test
    void soSeEscolheQuemTemPinPodeOperarEEstaActivo() {
        var operador = comPin("OPERADOR");
        var semPin = pessoa("OPERADOR");
        var semPermissao = comPin("LEITURA");
        var inactivo = comPin("OPERADOR");
        assertThat(pedir("DELETE", "/utilizadores/" + inactivo.id() + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(operadores()).contains(operador.id()).doesNotContain(semPin.id(), semPermissao.id(), inactivo.id());
        for (var p : List.of(semPin, semPermissao, inactivo)) assertThat(entrarComPin(operador.posto(), p, PIN).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void oAdministradorApagaOPinDosOutrosMasUmGestorNaoOApagaAoAdministrador() {
        var p = comPin("OPERADOR");
        var gestor = pessoa("GESTOR");
        var chefe = comPin("ADMIN");
        assertThat(pedir("DELETE", "/utilizadores/" + chefe.id() + "/pin", gestor.sessao(), null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/utilizadores/" + UUID.randomUUID() + "/pin", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        for (var i = 0; i < 2; i++) assertThat(pedir("DELETE", "/utilizadores/" + p.id() + "/pin", admin, null).estado()).isEqualTo(204);
        assertThat(operadores()).doesNotContain(p.id()).contains(chefe.id());
        assertThat(entrarComPin(p.posto(), p, PIN).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(accoes(p)).containsOnlyOnce("PIN_APAGADO");
    }

    /** Quem perde o PIN perde também o caixa que ele abriu, noutro Posto e agora. */
    @Test
    void apagarOuDefinirOPinTerminaAsSessoesAbertasComEleEDeixaAsDaPalavraPasse() {
        var p = comPin("OPERADOR");
        var outro = emparelhar();
        var porPin = entrarComPin(outro, p, PIN).texto("testemunho");
        assertThat(definir(p, PALAVRA_PASSE, ERRADO).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/sessao", porPin, null).codigo()).as("definir").isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/sessao", p.sessao(), null).estado()).as("a de quem o definiu").isEqualTo(200);

        porPin = entrarComPin(outro, p, ERRADO).texto("testemunho");
        assertThat(pedir("DELETE", "/utilizadores/" + p.id() + "/pin", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/sessao", porPin, null).codigo()).as("apagar").isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/sessao", p.sessao(), null).estado()).as("a da palavra-passe").isEqualTo(200);
    }

    private R anular(String sessao, UUID venda, String... cabecalhos) {
        return pedirDe(PostosDeTeste.da(sessao, dados), "POST", "/teste/aprovacoes/" + venda, sessao, null, cabecalhos);
    }

    private static String[] aprovacao(Pessoa supervisor, String pin) {
        return new String[] {"X-GestPro-Aprovador", supervisor.id(), "X-GestPro-Aprovacao", pin};
    }

    private List<String> anulacoes(UUID venda) {
        return bd.fetch("SELECT autor::text || ' ' || (depois ->> 'aprovadaPor') FROM registo_auditoria WHERE entidade = 'teste' AND entidade_id = ?", venda.toString()).getValues(0, String.class);
    }

    @Test
    void anularSemPermissaoExigeOPinDeQuemATemActivoEQueNaoSejaOProprio() {
        var operador = comPin("OPERADOR");
        var colega = comPin("OPERADOR");
        var supervisor = comPin("GESTOR");
        var antigo = comPin("GESTOR");
        assertThat(pedir("DELETE", "/utilizadores/" + antigo.id() + "/activacao", admin, null).estado()).isEqualTo(204);
        var sessao = caixa(operador);
        var venda = UUID.randomUUID();

        assertThat(anular(sessao, venda).codigo()).as("sem aprovação").isEqualTo(APROVACAO_NECESSARIA);
        assertThat(anular(sessao, venda, aprovacao(colega, PIN)).codigo()).as("quem não a tem").isEqualTo(APROVACAO_NECESSARIA);
        assertThat(anular(sessao, venda, aprovacao(operador, PIN)).codigo()).as("o próprio").isEqualTo(APROVACAO_NECESSARIA);
        assertThat(anular(sessao, venda, aprovacao(antigo, PIN)).codigo()).as("quem já saiu").isEqualTo(PIN_ERRADO);
        assertThat(anular(sessao, venda, aprovacao(supervisor, ERRADO)).codigo()).as("o PIN errado").isEqualTo(PIN_ERRADO);
        assertThat(anulacoes(venda)).isEmpty();

        assertThat(anular(sessao, venda, aprovacao(supervisor, PIN)).estado()).isEqualTo(200);
        assertThat(anulacoes(venda)).containsExactly(operador.id() + " " + supervisor.id());
        // Não sobra nada que se possa usar outra vez.
        assertThat(anular(sessao, venda).codigo()).isEqualTo(APROVACAO_NECESSARIA);
        assertThat(anulacoes(venda)).hasSize(1);
    }

    /** O próprio aprovar-se seria só repetir o seu PIN, mesmo quando tem a permissão. */
    @Test
    void quemTemAPermissaoNaoPrecisaDeAprovacaoNemSeAprovaASiProprio() {
        var supervisor = comPin("GESTOR");
        var sessao = caixa(supervisor);
        var venda = UUID.randomUUID();
        assertThat(anular(sessao, venda, aprovacao(supervisor, PIN)).codigo()).isEqualTo(APROVACAO_NECESSARIA);
        assertThat(anular(sessao, venda).estado()).isEqualTo(200);
        assertThat(anulacoes(venda)).containsExactly(supervisor.id() + " ");
    }

    @Test
    void aAprovacaoNaoSubstituiAPermissaoDaOperacao() {
        var semPos = pessoa("LEITURA");
        var supervisor = comPin("GESTOR");
        assertThat(anular(semPos.sessao(), UUID.randomUUID(), aprovacao(supervisor, PIN)).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void seAOperacaoFalhaAAprovacaoNaoExistiu() {
        var operador = comPin("OPERADOR");
        var supervisor = comPin("GESTOR");
        var sessao = caixa(operador);
        var venda = UUID.randomUUID();
        var r = pedirDe(operador.posto(), "POST", "/teste/aprovacoes/" + venda + "?falhar=true", sessao, null, aprovacao(supervisor, PIN));
        assertThat(r.codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(anulacoes(venda)).isEmpty();
        assertThat(anular(sessao, venda).codigo()).isEqualTo(APROVACAO_NECESSARIA);
    }

    @Test
    void osPinsErradosDoSupervisorTambemOBloqueiam() throws Exception {
        var operador = comPin("OPERADOR");
        var supervisor = comPin("GESTOR");
        var sessao = caixa(operador);
        var codigos = aoMesmoTempo(20, i -> anular(sessao, UUID.randomUUID(), aprovacao(supervisor, ERRADO)).codigo());
        assertThat(Collections.frequency(codigos, PIN_ERRADO)).isEqualTo(5);
        assertThat(Collections.frequency(codigos, PIN_BLOQUEADO)).isEqualTo(15);
        assertThat(anular(sessao, UUID.randomUUID(), aprovacao(supervisor, PIN)).codigo()).isEqualTo(PIN_BLOQUEADO);
        assertThat(entrarComPin(supervisor.posto(), supervisor, PIN).codigo()).isEqualTo(PIN_BLOQUEADO);
    }

    @Test
    void osCabecalhosDaAprovacaoSoSeAceitamOndeAOperacaoOsEsperaECompletos() {
        var operador = comPin("OPERADOR");
        var supervisor = comPin("GESTOR");
        var sessao = caixa(operador);
        assertThat(pedirDe(operador.posto(), "GET", "/sessao", sessao, null, aprovacao(supervisor, PIN)).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedirDe(operador.posto(), "GET", "/sessao/operadores", null, null, aprovacao(supervisor, PIN)).codigo()).as("pública").isEqualTo(PEDIDO_INVALIDO);
        var venda = UUID.randomUUID();
        assertThat(anular(sessao, venda, "X-GestPro-Aprovador", supervisor.id()).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(anular(sessao, venda, "X-GestPro-Aprovacao", PIN).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(anular(sessao, venda, "X-GestPro-Aprovador", "gerente", "X-GestPro-Aprovacao", PIN).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    /** Procura cada segredo em tudo o que o servidor escreveu e em cada resposta de erro. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void nenhumPinCodigoSegredoOuTestemunhoChegaAosRegistosOuAosErros(CapturedOutput registos) {
        var operador = comPin("OPERADOR");
        var supervisor = comPin("GESTOR");
        var sessao = caixa(operador);
        var codigo = codigoDeEmparelhamento(admin);
        var ilegivel = "73915x8";
        var erros = new ArrayList<R>();
        erros.add(entrarComPin(operador.posto(), operador, ERRADO));
        erros.add(entrarComPin(operador.posto(), operador, ilegivel));
        erros.add(pedirDe(operador.posto(), "POST", "/sessao/pin", null, "{\"utilizador\":\"x\",\"pin\":\"" + PIN + "\"}"));
        erros.add(pedirDe(operador.posto(), "POST", "/sessao/pin", null, "{\"pin\":\"" + PIN + "\""));
        erros.add(definir(supervisor, "palavra-passe errada", PIN));
        erros.add(definir(supervisor, PALAVRA_PASSE, ilegivel));
        erros.add(anular(sessao, UUID.randomUUID(), aprovacao(supervisor, ERRADO)));
        erros.add(anular(sessao, UUID.randomUUID(), "X-GestPro-Aprovador", PIN, "X-GestPro-Aprovacao", PIN));
        erros.add(pedirDe(operador.posto(), "GET", "/sessao", sessao, null, aprovacao(supervisor, PIN)));
        erros.add(pedirDe(PostosDeTeste.novoSegredo(), "POST", "/postos", null, Map.of("codigo", codigo, "nome", "")));
        erros.add(pedirDe(operador.posto() + "x", "GET", "/sessao", sessao, null));
        erros.add(pedirDe(supervisor.posto(), "GET", "/sessao", sessao, null));
        assertThat(anular(sessao, UUID.randomUUID(), aprovacao(supervisor, PIN)).estado()).isEqualTo(200);
        assertThat(pedirDe(PostosDeTeste.novoSegredo(), "POST", "/postos", null, Map.of("codigo", codigo, "nome", "Balcão " + unico())).estado()).isEqualTo(201);

        assertThat(erros).allSatisfy(r -> assertThat(r.estado()).isBetween(400, 499));
        var tudo = registos.getAll() + erros.stream().map(r -> r.corpo().toString()).toList();
        assertThat(tudo).doesNotContain(PIN, ERRADO, ilegivel, codigo, codigo.replace("-", ""), sessao, operador.posto(), supervisor.posto());
    }

    private List<String> operadores() {
        return pedir("GET", "/sessao/operadores", null, null).corpo().get("itens").valueStream().map(o -> o.get("id").asString()).toList();
    }

    private List<String> accoes(Pessoa p) {
        return bd.fetch("SELECT accao FROM registo_acesso WHERE utilizador = ?::uuid ORDER BY id", p.id()).getValues(0, String.class);
    }
}
