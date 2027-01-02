package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.OperacaoDoContrato;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "teste.contexto=postos")
class PostosTest extends CenarioDaApi {
    private static final Set<String> SEM_POSTO = Set.of("consultarSaude", "consultarArranque", "criarPrimeiroAdministrador", "recuperarAdministrador", "emparelharPosto",
        "procurarActualizacaoDoPosto", "descarregarActualizacaoDoPosto");

    /** Percorre o contrato, e não os endpoints: uma operação nova que escape aqui não passa. */
    @Test
    void semUmPostoActivoSoPassamAsOperacoesQueODispensam() {
        var desactivado = emparelhar();
        assertThat(pedir("DELETE", "/postos/" + este(desactivado).get("id").asString() + "/activacao", admin, null).estado()).isEqualTo(204);

        var contrato = OperacaoDoContrato.todas();
        assertThat(contrato).filteredOn(OperacaoDoContrato::semPosto).extracting(OperacaoDoContrato::id).containsExactlyInAnyOrderElementsOf(SEM_POSTO);
        for (var o : contrato)
            for (var segredo : new String[] {null, PostosDeTeste.novoSegredo(), desactivado}) {
                var codigo = pedirDe(segredo, o.metodo(), o.exemplo(), o.publica() ? null : admin, null).codigo();
                if (o.semPosto() && !o.porConstruir()) assertThat(codigo).as(o.id()).isNotEqualTo(POSTO_NAO_EMPARELHADO);
                else assertThat(codigo).as("%s com %s", o.id(), segredo == null ? "nenhum" : segredo.equals(desactivado) ? "um desactivado" : "um errado").isEqualTo(POSTO_NAO_EMPARELHADO);
            }
    }

    @Test
    void umTestemunhoSoServeNoPostoOndeSeEntrou() {
        var outro = emparelhar();
        assertThat(pedirDe(outro, "GET", "/sessao", admin, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/sessao", admin, null).estado()).isEqualTo(200);
    }

    @Test
    void oMesmoCodigoEmDoisPostosAoMesmoTempoSoServeUm() throws Exception {
        var codigo = codigoDeEmparelhamento(admin);
        var antes = activos();
        var respostas = aoMesmoTempo(4, i -> emparelharCom(codigo, "Simultâneo " + unico()));
        assertThat(respostas).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(respostas).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(CODIGO_EMPARELHAMENTO_INVALIDO);
        assertThat(activos()).isEqualTo(antes + 1);
    }

    @Test
    void oCodigoValeDezMinutosEONovoAnulaOAnterior() {
        var anulado = codigoDeEmparelhamento(admin);
        var codigo = codigoDeEmparelhamento(admin);
        assertThat(emparelharCom(anulado, "Anulado").codigo()).isEqualTo(CODIGO_EMPARELHAMENTO_INVALIDO);
        relogio.agora = INICIO.plus(Duration.ofMinutes(10)).plusSeconds(1);
        assertThat(emparelharCom(codigo, "Tarde").codigo()).isEqualTo(CODIGO_EMPARELHAMENTO_INVALIDO);
        relogio.agora = INICIO.plus(Duration.ofMinutes(10)).minusSeconds(1);
        // Como se escreve à mão.
        assertThat(emparelharCom(" " + codigo.toLowerCase().replace("-", " "), "A tempo " + unico()).estado()).isEqualTo(201);
    }

    @Test
    void oCodigoDeQuemFoiDesactivadoDeixaDeServir() {
        var outro = entrarComo("ADMIN");
        var codigo = codigoDeEmparelhamento(outro);
        var id = pedir("GET", "/sessao", outro, null).texto("id");
        assertThat(pedir("DELETE", "/utilizadores/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(emparelharCom(codigo, "De quem saiu").codigo()).isEqualTo(CODIGO_EMPARELHAMENTO_INVALIDO);
    }

    @Test
    void oConviteTrazOQueOPostoNovoPrecisaEOSegredoNuncaVolta() throws Exception {
        var convite = pedir("POST", "/postos/codigos", admin, null).corpo();
        assertThat(convite.propertyNames()).containsExactlyInAnyOrder("codigo", "expiraEm", "impressaoDigital", "enderecos");
        assertThat(convite.get("codigo").asString()).matches("[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){3}");
        assertThat(Instant.parse(convite.get("expiraEm").asString())).isEqualTo(INICIO.plus(Duration.ofMinutes(10)));
        assertThat(convite.get("impressaoDigital").asString()).isEqualTo(Files.readString(Path.of(dados, "impressao-digital.txt")).strip());
        for (var e : convite.get("enderecos")) assertThat(e.asString()).endsWith(":" + porto).doesNotContain("127.0.0.1");

        var nome = "Balcão " + unico();
        var segredo = PostosDeTeste.novoSegredo();
        var resposta = enviar(segredo, "POST", "/postos", null, Map.of("codigo", convite.get("codigo").asString(), "nome", " " + nome + " "));
        assertThat(new String(resposta.body(), StandardCharsets.UTF_8)).contains("\"" + nome + "\"").doesNotContain(segredo);
        assertThat(resposta.headers().toString()).doesNotContain(segredo);
        assertThat(pedir("GET", "/postos", admin, null).corpo().toString()).contains(nome).doesNotContain(segredo);
    }

    @Test
    void umPostoSoTemUmaSessaoMesmoComEntradasAoMesmoTempo() throws Exception {
        var segredo = emparelhar();
        var primeira = entrar("admin", segredo);
        var segunda = entrar("admin", segredo);
        assertThat(pedir("GET", "/sessao", primeira, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/sessao", segunda, null).estado()).isEqualTo(200);

        var abertas = aoMesmoTempo(4, i -> entrar("admin", segredo));
        assertThat(abertas).filteredOn(t -> pedir("GET", "/sessao", t, null).estado() == 200).hasSize(1);
        assertThat(pedir("GET", "/sessao", admin, null).estado()).as("a de outro Posto").isEqualTo(200);
    }

    @Test
    void desactivarUmPostoTerminaASuaSessaoELibertaONome() {
        var segredo = emparelhar();
        var sessao = entrar("admin", segredo);
        var posto = este(segredo);
        var id = posto.get("id").asString();
        assertThat(pedir("DELETE", "/postos/" + este(PostosDeTeste.principal(dados)).get("id").asString() + "/activacao", admin, null).codigo()).isEqualTo(POSTO_EM_USO);
        assertThat(pedir("DELETE", "/postos/" + UUID.randomUUID() + "/activacao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);

        var codigo = codigoDeEmparelhamento(admin);
        var nome = posto.get("nome").asString();
        assertThat(emparelharCom(codigo, nome.toUpperCase()).codigo()).isEqualTo(NOME_DE_POSTO_EM_USO);

        assertThat(pedir("DELETE", "/postos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("DELETE", "/postos/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/sessao", sessao, null).codigo()).isEqualTo(POSTO_NAO_EMPARELHADO);
        assertThat(postos()).filteredOn(p -> p.get("id").asString().equals(id)).singleElement().satisfies(p -> assertThat(p.get("activo").asBoolean()).isFalse());
        // A recusa pelo nome não gastou o código.
        assertThat(emparelharCom(codigo, nome).estado()).isEqualTo(201);
    }

    @Test
    void umPostoPorUsarDistingueSeDosOutros() {
        var segredo = emparelhar();
        var posto = postos().stream().filter(p -> p.get("nome").asString().startsWith("Balcão")).max(Comparator.comparing(p -> p.get("nome").asString())).orElseThrow();
        assertThat(posto.get("ultimoUsoEm").asString()).isEqualTo(posto.get("emparelhadoEm").asString());
        relogio.agora = INICIO.plusSeconds(2);
        var usado = este(segredo);
        assertThat(usado.get("id")).isEqualTo(posto.get("id"));
        assertThat(Instant.parse(usado.get("ultimoUsoEm").asString())).isEqualTo(INICIO.plusSeconds(2));
    }

    @Test
    void soQuemConfiguraAInstalacaoGereOsPostos() {
        var operador = entrarComo("OPERADOR");
        assertThat(pedir("POST", "/postos/codigos", operador, null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/postos/" + UUID.randomUUID() + "/activacao", operador, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void oNomeDoPostoTemDeSerLegivel() {
        for (var nome : List.of("", "   ", "x".repeat(61), "com\nlinha")) {
            var r = emparelharCom("AAAA-AAAA-AAAA-AAAA", nome);
            assertThat(r.codigo()).as(nome).isEqualTo(PEDIDO_INVALIDO);
            assertThat(r.corpo().get("campos").propertyNames()).containsExactly("nome");
        }
    }

    /** Uma linha por tentativa deixava qualquer máquina da rede encher o disco. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void osCodigosRecusadosRegistamSeNoMaximoUmaVezPorMinuto(CapturedOutput registos) {
        relogio.agora = INICIO.plus(Duration.ofHours(1));
        for (var i = 0; i < 3; i++) emparelharCom("AAAA-AAAA-AAAA-AAAA", "Curioso");
        assertThat(registos.getOut().split("Códigos de Emparelhamento recusados", -1)).hasSize(2);
        relogio.agora = INICIO.plus(Duration.ofMinutes(61));
        emparelharCom("AAAA-AAAA-AAAA-AAAA", "Curioso");
        assertThat(registos.getOut()).contains("recusados desde o último aviso: 3").doesNotContain("AAAA");
    }

    @Test
    void semUmSegredoComoDeveSerNaoSeEmparelhaNemSeGastaNada() {
        var codigo = codigoDeEmparelhamento(admin);
        var bom = PostosDeTeste.novoSegredo();
        for (var mau : new String[] {null, "", bom.substring(1), bom + "A", bom.substring(1) + "=", bom.substring(1) + "+"}) {
            assertThat(emparelharCom(mau, codigo, "Balcão").codigo()).as("/postos com %s", mau).isEqualTo(PEDIDO_INVALIDO);
            assertThat(recuperar(mau, codigoDeRecuperacao()).codigo()).as("/recuperacao com %s", mau).isEqualTo(PEDIDO_INVALIDO);
            assertThat(pedirDe(mau, "POST", "/arranque/administrador", null, Map.of("codigoArranque", "x", "nomeUtilizador", "ana", "nome", "Ana", "palavraPasse", PALAVRA_PASSE)).codigo())
                .as("/arranque com %s", mau).isEqualTo(PEDIDO_INVALIDO);
        }
        assertThat(emparelharCom(bom, codigo, "Balcão " + unico()).estado()).isEqualTo(201);
    }

    /** A resposta perdeu-se depois do COMMIT: o Posto repete, ou entra logo com a palavra-passe. */
    @Test
    void repetirOEmparelhamentoDevolveOMesmoPostoENaoGastaOCodigo() throws Exception {
        var segredo = PostosDeTeste.novoSegredo();
        var codigo = codigoDeEmparelhamento(admin);
        var nome = "Repetido " + unico();
        var antes = activos();
        // Também com os pedidos ao mesmo tempo: nenhum pode ouvir que o código já não serve.
        var repetidos = aoMesmoTempo(4, i -> emparelharCom(segredo, codigo, nome));
        assertThat(repetidos).extracting(R::estado).containsOnly(201);
        assertThat(repetidos).extracting(r -> r.texto("id")).containsOnly(repetidos.getFirst().texto("id"));
        var outroCodigo = codigoDeEmparelhamento(admin);
        var devolvido = emparelharCom(segredo, outroCodigo, "Outro nome");
        assertThat(devolvido.texto("nome")).isEqualTo(nome);
        assertThat(devolvido.corpo().get("esteProprio").asBoolean()).isTrue();
        assertThat(activos()).isEqualTo(antes + 1);
        assertThat(emparelharCom(PostosDeTeste.novoSegredo(), outroCodigo, "Novo " + unico()).estado()).as("não o gastou").isEqualTo(201);
        assertThat(pedir("GET", "/sessao", entrar("admin", segredo), null).estado()).isEqualTo(200);
    }

    @Test
    void umaJanelaCujoPostoFoiDesactivadoVoltaAEmparelharComOMesmoSegredo() {
        var segredo = emparelhar();
        var antigo = este(segredo).get("id").asString();
        assertThat(pedir("DELETE", "/postos/" + antigo + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(emparelharCom(segredo, codigoDeEmparelhamento(admin), "De volta " + unico()).estado()).isEqualTo(201);
        assertThat(este(segredo).get("id").asString()).isNotEqualTo(antigo);
        assertThat(postos()).filteredOn(p -> p.get("id").asString().equals(antigo)).singleElement().satisfies(p -> assertThat(p.get("activo").asBoolean()).isFalse());
    }

    @Test
    void deSeisCodigosPedidosAoMesmoTempoSoOUltimoServe() throws Exception {
        for (var volta = 0; volta < 3; volta++) {
            var codigos = aoMesmoTempo(6, i -> codigoDeEmparelhamento(admin));
            assertThat(codigos.stream().filter(c -> emparelharCom(c, "Um de seis " + unico()).estado() == 201)).hasSize(1);
        }
    }

    private R emparelharCom(String codigo, String nome) {
        return emparelharCom(PostosDeTeste.novoSegredo(), codigo, nome);
    }

    private R emparelharCom(String segredo, String codigo, String nome) {
        return pedirDe(segredo, "POST", "/postos", null, Map.of("codigo", codigo, "nome", nome));
    }

    /** O Posto deste segredo, visto da sua própria sessão. */
    private JsonNode este(String segredo) {
        var sessao = segredo.equals(PostosDeTeste.principal(dados)) ? admin : entrar("admin", segredo);
        return pedir("GET", "/postos", sessao, null).corpo().get("itens").valueStream().filter(p -> p.get("esteProprio").asBoolean()).findFirst().orElseThrow();
    }

    private List<JsonNode> postos() {
        return pedir("GET", "/postos", admin, null).corpo().get("itens").valueStream().toList();
    }

    private long activos() {
        return postos().stream().filter(p -> p.get("activo").asBoolean()).count();
    }
}
