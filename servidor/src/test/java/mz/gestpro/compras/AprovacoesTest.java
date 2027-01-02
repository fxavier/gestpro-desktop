package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Quem decide, em que ordem e até quando. Prova-se com requisições; a peça é a mesma para os pedidos. */
class AprovacoesTest extends CenarioDeCompras {
    @Autowired Circuitos circuitos;

    private Map<String, Object> activo(Object... niveis) {
        var c = circuito(REQUISICAO, niveis);
        criado("/compras/circuitos", c);
        return c;
    }

    private Map<String, Object> rascunho(String valor) {
        var r = requisicao("linhas", List.of(linha("precoEstimado", valor)));
        criado("/compras/requisicoes", r);
        return r;
    }

    private Map<String, Object> submetida(String valor) {
        var r = rascunho(valor);
        mudar(r, "submissao", null);
        return r;
    }

    private R decidir(Pessoa quem, Map<String, Object> requisicao, int nivel, boolean aprovada, Object... mudancas) {
        return pedir("POST", caminho(requisicao) + "/decisao", quem.sessao(), com(aprovada ? Map.of("nivel", nivel, "aprovada", true) : Map.of("nivel", nivel, "aprovada", false, "observacoes", "É caro"), mudancas));
    }

    private JsonNode decidida(Pessoa quem, Map<String, Object> requisicao, int nivel, boolean aprovada) {
        var r = feito(200, decidir(quem, requisicao, nivel, aprovada)).corpo();
        assertThat(r).isEqualTo(ler(requisicao));
        return r;
    }

    /** Os níveis fotografados, com um asterisco no corrente. */
    private static List<String> niveis(JsonNode requisicao) {
        return requisicao.get("niveis").valueStream().map(n -> n.get("nivel").asInt() + (n.get("corrente").asBoolean() ? "*" : "")).toList();
    }

    private static String estado(JsonNode requisicao) {
        return requisicao.get("estado").asString();
    }

    @Test
    void osNiveisDecidemPorOrdemEUmDeCadaVez() {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        var eva = pessoa("ADMIN");
        var ivo = pessoa("GESTOR");
        activo(nivel(1, "0", "1000", "QUALQUER_UM", ana, rui), nivel(2, "1000", "5000", "TODOS", rui), nivel(3, "500", "9999", "TODOS", eva, ivo));
        var pendentes = pendentes();
        var r = rascunho("600");
        assertThat(decidir(ana, r, 1, true).codigo()).as("por submeter").isEqualTo(APROVACAO_ENCERRADA);

        var s = mudar(r, "submissao", null);
        assertThat(estado(s)).isEqualTo("EM_APROVACAO");
        assertThat(niveis(s)).as("o 2 não inclui 600, e não corta o caminho para o 3").containsExactly("1*", "3");
        assertThat(s.get("niveis").get(0).get("aprovadores").valueStream().map(a -> a.get("nome").asString())).containsExactlyInAnyOrder(ana.nome(), rui.nome());
        assertThat(s.get("niveis").get(0).get("decisoes")).isEmpty();
        assertThat(pendentes()).isEqualTo(pendentes + 1);

        assertThat(decidir(eva, r, 3, true).codigo()).as("ainda não é o corrente").isEqualTo(APROVACAO_ENCERRADA);
        assertThat(decidir(eva, r, 1, true).codigo()).as("não é aprovadora do 1").isEqualTo(APROVACAO_ENCERRADA);
        assertThat(niveis(decidida(ana, r, 1, true))).containsExactly("1", "3*");
        assertThat(decidir(rui, r, 1, true).codigo()).as("o 1 já passou").isEqualTo(APROVACAO_ENCERRADA);
        assertThat(decidir(rui, r, 1, false).codigo()).as("nem para rejeitar").isEqualTo(APROVACAO_ENCERRADA);

        var meio = feito(200, decidir(eva, r, 3, true, "observacoes", " Pode ser ")).corpo();
        assertThat(niveis(meio)).as("falta um dos dois").containsExactly("1", "3*");
        var d = meio.get("niveis").get(1).get("decisoes").get(0);
        assertThat(List.of(d.get("por").asString(), d.get("aprovada").asBoolean(), d.get("observacoes").asString(), d.get("em").asString())).containsExactly(eva.id(), true, "Pode ser", INICIO.toString());
        assertThat(decidir(eva, r, 3, true).codigo()).as("uma vez cada pessoa").isEqualTo(APROVACAO_ENCERRADA);

        var fim = decidida(ivo, r, 3, true);
        assertThat(estado(fim)).isEqualTo("APROVADA");
        assertThat(niveis(fim)).containsExactly("1", "3");
        assertThat(fim.has("motivoFim")).isFalse();
        assertThat(decidir(ivo, r, 3, true).codigo()).isEqualTo(APROVACAO_ENCERRADA);
        assertThat(pendentes()).isEqualTo(pendentes);
    }

    private int pendentes() {
        return pedir("GET", "/compras/requisicoes", admin, null).corpo().get("indicadores").get("pendentes").asInt();
    }

    @Test
    void osLimitesDaBandaContamEForaDeTodasDecideONivelMaisAlto() {
        var ana = criarPessoa("GESTOR");
        activo(nivel(1, "100", "200", "TODOS", ana), nivel(2, "200", "300", "TODOS", ana), nivel(4, "300.01", "400", "TODOS", ana));
        var esperado = Map.of("99.99", List.of("4*"), "100", List.of("1*"), "199.99", List.of("1*"), "200", List.of("1*", "2"), "200.01", List.of("2*"), "300", List.of("2*"),
            "300.01", List.of("4*"), "400", List.of("4*"), "400.01", List.of("4*"), "0", List.of("4*"));
        esperado.forEach((valor, niveis) -> assertThat(niveis(ler(submetida(valor)))).as(valor).isEqualTo(niveis));
    }

    @Test
    void aMaioriaDeDoisEUmEADeTresSaoDois() {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        var eva = criarPessoa("GESTOR");
        activo(nivel(1, "0", "100", "MAIORIA", ana, rui), nivel(2, "100.01", "200", "MAIORIA", ana, rui, eva));
        assertThat(estado(decidida(ana, submetida("50"), 1, true))).as("como no gespro").isEqualTo("APROVADA");
        var r = submetida("150");
        assertThat(estado(decidida(ana, r, 2, true))).isEqualTo("EM_APROVACAO");
        assertThat(estado(decidida(rui, r, 2, true))).isEqualTo("APROVADA");
    }

    @Test
    void umaRejeicaoAcabaComARequisicao() {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        activo(nivel(1, "0", "1000", "MAIORIA", ana, rui), nivel(2, "0", "1000", "TODOS", ana));
        var r = submetida("600");
        var antes = gravado();
        for (var mau : List.of(com(Map.of("nivel", 1, "aprovada", false)), com(Map.of("nivel", 1, "aprovada", false, "observacoes", "  ")), com(Map.of("nivel", 1)), com(Map.of("aprovada", true)), com(Map.of("nivel", 0, "aprovada", true)),
                com(Map.of("nivel", 1, "aprovada", true, "observacoes", "x".repeat(2001)))))
            assertThat(pedir("POST", caminho(r) + "/decisao", ana.sessao(), mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(gravado()).isEqualTo(antes);

        var fim = decidida(ana, r, 1, false);
        assertThat(estado(fim)).isEqualTo("REJEITADA");
        assertThat(fim.get("motivoFim").asString()).isEqualTo("É caro");
        assertThat(niveis(fim)).as("já ninguém decide").containsExactly("1", "2");
        assertThat(decidir(rui, r, 1, true).codigo()).isEqualTo(APROVACAO_ENCERRADA);
        recusaPeloEstado(pedir("POST", caminho(r) + "/cancelamento", admin, Map.of("motivo", "x")), r, "REJEITADA");
        recusaPeloEstado(pedir("POST", caminho(r) + "/submissao", admin, null), r, "REJEITADA");
    }

    @Test
    void mudarOuDesactivarOCircuitoNaoMexeNoQueJaCorre() {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        var eva = pessoa("GESTOR");
        var c = activo(nivel(1, "0", "1000", "TODOS", ana, rui), nivel(2, "0", "1000", "QUALQUER_UM", rui));
        var r = submetida("600");
        var foto = ler(r).get("niveis");

        feito(200, pedir("PUT", "/compras/circuitos/" + c.get("id"), admin, dados(c, "niveis", List.of(nivel(1, "0", "1000", "QUALQUER_UM", eva)))));
        assertThat(ler(r).get("niveis")).isEqualTo(foto);
        assertThat(decidir(eva, r, 1, true).codigo()).isEqualTo(APROVACAO_ENCERRADA);
        feito(200, pedir("POST", "/compras/circuitos/" + c.get("id") + "/activacao", admin, Map.of("activo", false)));

        // No gespro, com o circuito desactivado, esta aprovação bastava.
        assertThat(niveis(decidida(ana, r, 1, true))).containsExactly("1*", "2");
        assertThat(niveis(decidida(rui, r, 1, true))).containsExactly("1", "2*");
        assertThat(estado(decidida(rui, r, 2, true))).isEqualTo("APROVADA");
    }

    @Test
    void doisADecidirAoMesmoTempoOUltimoLugar() throws Exception {
        var ana = pessoa("GESTOR");
        var rui = pessoa("GESTOR");
        var dois = List.of(ana, rui);
        activo(nivel(1, "0", "100", "TODOS", ana, rui), nivel(2, "100.01", "200", "QUALQUER_UM", ana, rui));
        for (int vez = 0; vez < 4; vez++) {
            var todos = submetida("50");
            assertThat(aoMesmoTempo(2, i -> decidir(dois.get(i), todos, 1, true))).extracting(R::estado).containsOnly(200);
            assertThat(estado(ler(todos))).as("nenhum deixou de ver o outro").isEqualTo("APROVADA");

            var um = submetida("150");
            assertThat(aoMesmoTempo(2, i -> decidir(dois.get(i), um, 2, true))).extracting(R::codigo).containsExactlyInAnyOrder(null, APROVACAO_ENCERRADA);
            assertThat(ler(um).get("niveis").get(0).get("decisoes")).hasSize(1);

            var contra = submetida("150");
            var r = aoMesmoTempo(2, i -> decidir(dois.get(i), contra, 2, i == 0));
            assertThat(r).extracting(R::codigo).containsExactlyInAnyOrder(null, APROVACAO_ENCERRADA);
            assertThat(estado(ler(contra))).isEqualTo(r.get(0).estado() == 200 ? "APROVADA" : "REJEITADA");

            var cancelar = submetida("150");
            var s = aoMesmoTempo(2, i -> i == 0 ? decidir(ana, cancelar, 2, false) : pedir("POST", caminho(cancelar) + "/cancelamento", admin, Map.of("motivo", "x")));
            assertThat(s).filteredOn(x -> x.estado() == 200).hasSize(1);
        }
    }

    @Test
    void submeterEnquantoSeMudaOCircuito() throws Exception {
        var ana = criarPessoa("GESTOR");
        var rui = criarPessoa("GESTOR");
        var c = activo(nivel(1, "0", "1000", "TODOS", ana));
        var id = UUID.fromString(id(c));
        var autor = UUID.fromString(ana.id());

        // A mudança começou primeiro: a submissão espera e fotografa o circuito já mudado.
        var depois = rascunho("600");
        var novos = new Circuitos.Dados((String) c.get("nome"), true, List.of(new Circuitos.Nivel(7, "Outro", new BigDecimal("0.00"), new BigDecimal("1000.00"), Quorum.TODOS, Set.of(UUID.fromString(rui.id())))));
        assertThat(niveis(feito(200, aMeioDe(() -> circuitos.alterar(id, novos, autor), () -> pedir("POST", caminho(depois) + "/submissao", admin, null))).corpo())).containsExactly("7*");

        // A submissão começou primeiro: a mudança espera por ela.
        var antes = rascunho("600");
        var mudanca = dados(c, "niveis", List.of(nivel(9, "0", "1000", "TODOS", ana)));
        feito(200, aMeioDe(() -> requisicoes.submeter(UUID.fromString(id(antes)), autor), () -> pedir("PUT", "/compras/circuitos/" + id, admin, mudanca)));
        assertThat(niveis(ler(antes))).containsExactly("7*");

        // Desactivado a meio: já não há quem aprove.
        var livre = rascunho("600");
        assertThat(estado(feito(200, aMeioDe(() -> circuitos.activar(id, false, autor), () -> pedir("POST", caminho(livre) + "/submissao", admin, null))).corpo())).isEqualTo("APROVADA");
    }

    @Autowired Requisicoes requisicoes;

    @Test
    void oAprovadorQueDeixouDePoder() {
        var ana = pessoa("GESTOR");
        var rui = criarPessoa("GESTOR");
        var eva = criarPessoa("GESTOR");
        activo(nivel(1, "0", "100", "TODOS", ana, rui), nivel(2, "100.01", "200", "TODOS", ana, eva));
        var presa = submetida("50");
        var rascunho = rascunho("50");
        desactivar(rui);

        // Depois de submeter: o quórum ficou impossível, e por isso cancela-se.
        assertThat(estado(decidida(ana, presa, 1, true))).isEqualTo("EM_APROVACAO");
        assertThat(ler(presa).get("niveis").get(0).get("aprovadores").valueStream().map(a -> a.get("nome").asString())).contains(rui.nome());
        assertThat(estado(mudar(presa, "cancelamento", Map.of("motivo", "O Rui saiu")))).isEqualTo("CANCELADA");
        assertThat(niveis(ler(presa))).containsExactly("1");

        // Antes de submeter: recusa e fica em rascunho.
        var antes = gravado();
        var r = pedir("POST", caminho(rascunho) + "/submissao", admin, null);
        assertThat(r.codigo()).isEqualTo(APROVADOR_SEM_PERMISSAO);
        assertThat(r.corpo().get("detalhes").get("nomes").asString()).isEqualTo(rui.nome());
        assertThat(gravado()).isEqualTo(antes);
        assertThat(estado(ler(rascunho))).isEqualTo("RASCUNHO");
        assertThat(niveis(ler(submetida("150")))).as("só contam os níveis que esta requisição usa").containsExactly("2*");
    }

    @Test
    void soDecideQuemTemAPermissaoEEstaNoNivel() {
        var ana = pessoa("GESTOR");
        activo(nivel(1, "0", "1000", "TODOS", ana));
        var propria = requisicao();
        feito(201, pedir("POST", "/compras/requisicoes", ana.sessao(), propria));
        mudar(propria, "submissao", null);
        assertThat(decidir(pessoa("OPERADOR"), propria, 1, true).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(decidir(pessoa("GESTOR"), propria, 1, true).codigo()).isEqualTo(APROVACAO_ENCERRADA);
        assertThat(decidir(ana, requisicao(), 1, true).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(ler(propria).get("niveis").get(0).get("decisoes")).isEmpty();
        assertThat(estado(decidida(ana, propria, 1, true))).as("também a sua").isEqualTo("APROVADA");
    }
}
