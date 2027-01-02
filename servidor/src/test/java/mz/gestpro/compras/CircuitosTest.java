package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Quem aprova o quê: configurar um circuito não mexe em nenhum documento. */
class CircuitosTest extends CenarioDeCompras {
    @Autowired Circuitos circuitos;

    private JsonNode daLista(Object id) {
        return feito(200, pedir("GET", "/compras/circuitos", admin, null)).corpo().valueStream().filter(c -> c.get("id").asString().equals(id)).findFirst().orElse(null);
    }

    private List<Integer> circuitosGravados() {
        return Stream.of("circuito_aprovacao", "circuito_nivel", "circuito_aprovador").map(t -> contar("SELECT count(*) FROM " + t)).toList();
    }

    @Test
    void umCircuitoLeSeComOsNiveisPorOrdem() {
        var ana = criarPessoa("GESTOR");
        var rui = criarPessoa("ADMIN");
        var c = circuito(REQUISICAO, nivel(3, "1000.01", "50000", "TODOS", rui, ana), nivel(1, "0", "1000", "QUALQUER_UM", ana));

        var criado = criado("/compras/circuitos", c).corpo();

        assertThat(criado).isEqualTo(daLista(c.get("id")));
        assertThat(criado.propertyNames()).containsExactlyInAnyOrder("id", "tipo", "nome", "activo", "niveis");
        assertThat(criado.get("tipo").asString()).isEqualTo(REQUISICAO);
        assertThat(criado.get("activo").asBoolean()).isTrue();
        var niveis = criado.get("niveis");
        assertThat(niveis.valueStream().map(n -> n.get("nivel").asInt())).containsExactly(1, 3);
        assertThat(niveis.get(1).get("minimo").asString()).isEqualTo("1000.01");
        assertThat(niveis.get(1).get("maximo").asString()).isEqualTo("50000.00");
        assertThat(niveis.get(1).get("quorum").asString()).isEqualTo("TODOS");
        assertThat(niveis.get(1).get("aprovadores").valueStream().map(a -> a.get("nome").asString() + a.get("podeAprovar").asBoolean())).containsExactly(ana.nome() + true, rui.nome() + true);
        assertThat(auditoria((String) c.get("id"))).containsExactly("CRIAR");
    }

    @Test
    void repetirOPedidoDevolveOQueJaExiste() throws Exception {
        var ana = criarPessoa("GESTOR");
        var rui = criarPessoa("GESTOR");
        var c = circuito(REQUISICAO, nivel(1, "0", "1000", "QUALQUER_UM", ana, rui), nivel(2, "1000", "2000", "TODOS", ana));
        var antes = contar("SELECT count(*) FROM circuito_aprovacao");

        assertThat(aoMesmoTempo(4, i -> pedir("POST", "/compras/circuitos", admin, c))).extracting(R::estado).containsOnly(201);
        assertThat(contar("SELECT count(*) FROM circuito_aprovacao")).isEqualTo(antes + 1);
        var poOutraOrdem = com(c, "niveis", List.of(nivel(2, "1000.00", "2000.0", "TODOS", ana), nivel(1, "0", "1000", "QUALQUER_UM", rui, ana)));
        assertThat(criado("/compras/circuitos", poOutraOrdem).corpo()).isEqualTo(daLista(c.get("id")));

        for (var outro : List.of(com(c, "nome", "Outro"), com(c, "tipo", PEDIDO), com(c, "activo", false), com(c, "niveis", List.of(nivel(1, "0", "1000", "QUALQUER_UM", ana, rui)))))
            assertThat(pedir("POST", "/compras/circuitos", admin, outro).codigo()).as("%s", outro).isEqualTo(OPERACAO_JA_REGISTADA);

        feito(200, pedir("PUT", "/compras/circuitos/" + c.get("id"), admin, dados(c, "nome", "Mudado " + unico())));
        assertThat(pedir("POST", "/compras/circuitos", admin, c).codigo()).as("alterado entretanto").isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(auditoria((String) c.get("id"))).containsExactlyInAnyOrder("CRIAR", "ALTERAR");
    }

    @Test
    void oNomeNaoSeRepeteESoHaUmActivoDeCadaTipo() throws Exception {
        var ana = criarPessoa("GESTOR");
        var activo = circuito(REQUISICAO, nivel(1, "0", "1000", "QUALQUER_UM", ana));
        criado("/compras/circuitos", activo);
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "QUALQUER_UM", ana)));
        var parado = com(circuito(REQUISICAO, nivel(1, "0", "1000", "QUALQUER_UM", ana)), "activo", false);
        criado("/compras/circuitos", parado);
        var antes = circuitosGravados();
        var caminho = "/compras/circuitos/" + parado.get("id");

        assertThat(pedir("POST", "/compras/circuitos", admin, com(activo, "id", UUID.randomUUID(), "activo", false)).codigo()).isEqualTo(CIRCUITO_EM_USO);
        assertThat(pedir("PUT", caminho, admin, dados(parado, "nome", activo.get("nome"))).codigo()).isEqualTo(CIRCUITO_EM_USO);
        assertThat(pedir("POST", "/compras/circuitos", admin, circuito(REQUISICAO, nivel(1, "0", "1", "TODOS", ana))).codigo()).isEqualTo(CIRCUITO_ACTIVO_REPETIDO);
        assertThat(pedir("PUT", caminho, admin, dados(parado, "activo", true)).codigo()).isEqualTo(CIRCUITO_ACTIVO_REPETIDO);
        assertThat(pedir("POST", caminho + "/activacao", admin, Map.of("activo", true)).codigo()).isEqualTo(CIRCUITO_ACTIVO_REPETIDO);
        assertThat(circuitosGravados()).isEqualTo(antes);
        assertThat(daLista(parado.get("id")).get("activo").asBoolean()).isFalse();
        assertThat(auditoria((String) parado.get("id"))).containsExactly("CRIAR");

        // Dois ao mesmo tempo, com o lugar vago: só um fica.
        var outro = com(circuito(REQUISICAO, nivel(1, "0", "1000", "QUALQUER_UM", ana)), "activo", false);
        criado("/compras/circuitos", outro);
        feito(200, pedir("POST", "/compras/circuitos/" + activo.get("id") + "/activacao", admin, Map.of("activo", false)));
        var pares = List.of(parado, outro);
        var r = aoMesmoTempo(2, i -> pedir("POST", "/compras/circuitos/" + pares.get(i).get("id") + "/activacao", admin, Map.of("activo", true)));
        assertThat(r).extracting(R::codigo).containsExactlyInAnyOrder(null, CIRCUITO_ACTIVO_REPETIDO);
    }

    /** O segundo repõe os níveis que lá estavam. Sem esperar pelo primeiro, não via nada para mudar, e dizia que sim. */
    @Test
    void aSegundaMudancaDosNiveisEsperaPelaPrimeira() throws Exception {
        var ana = criarPessoa("GESTOR");
        var autor = UUID.fromString(ana.id());
        var c = circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", ana));
        criado("/compras/circuitos", c);
        var primeiros = new Circuitos.Dados((String) c.get("nome"), true, List.of(new Circuitos.Nivel(2, "Nível 2", new BigDecimal("0.00"), new BigDecimal("1000.00"), Quorum.TODOS, Set.of(autor))));

        var r = feito(200, aMeioDe(() -> circuitos.alterar(UUID.fromString(id(c)), primeiros, autor), () -> pedir("PUT", "/compras/circuitos/" + id(c), admin, dados(c)))).corpo();

        assertThat(r.get("niveis").valueStream().map(n -> n.get("nivel").asInt())).containsExactly(1);
        assertThat(daLista(id(c))).isEqualTo(r);
        assertThat(auditoria(id(c))).containsExactlyInAnyOrder("CRIAR", "ALTERAR", "ALTERAR");
    }

    @Test
    void soAprovaQuemEstaActivoETemAPermissao() {
        var ana = criarPessoa("GESTOR");
        var operador = criarPessoa("OPERADOR");
        var saiu = criarPessoa("GESTOR");
        desactivar(saiu);
        var desconhecido = new Pessoa(UUID.randomUUID().toString(), "", null);
        var antes = circuitosGravados();

        var r = pedir("POST", "/compras/circuitos", admin, circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", ana, operador), nivel(2, "1000", "2000", "TODOS", saiu, operador)));
        assertThat(r.codigo()).isEqualTo(APROVADOR_SEM_PERMISSAO);
        assertThat(r.corpo().get("detalhes").get("nomes").asString().split("; ")).containsExactlyInAnyOrder(operador.nome(), saiu.nome());
        assertThat(pedir("POST", "/compras/circuitos", admin, circuito(REQUISICAO, nivel(1, "0", "1", "TODOS", desconhecido))).codigo()).isEqualTo(APROVADOR_SEM_PERMISSAO);
        assertThat(circuitosGravados()).isEqualTo(antes);

        // Quem deixa de poder aprovar não prende o circuito: desactiva-se, mas não volta a activar-se assim.
        var c = circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", ana));
        criado("/compras/circuitos", c);
        desactivar(ana);
        var caminho = "/compras/circuitos/" + c.get("id");
        assertThat(daLista(c.get("id")).get("niveis").get(0).get("aprovadores").get(0).get("podeAprovar").asBoolean()).isFalse();
        assertThat(pedir("PUT", caminho, admin, dados(c, "activo", false)).codigo()).as("gravar os níveis verifica sempre").isEqualTo(APROVADOR_SEM_PERMISSAO);
        feito(200, pedir("POST", caminho + "/activacao", admin, Map.of("activo", false)));
        assertThat(pedir("POST", caminho + "/activacao", admin, Map.of("activo", true)).codigo()).isEqualTo(APROVADOR_SEM_PERMISSAO);
        assertThat(daLista(c.get("id")).get("activo").asBoolean()).isFalse();
    }

    @Test
    void alterarSubstituiTodosOsNiveis() {
        var ana = criarPessoa("GESTOR");
        var rui = criarPessoa("GESTOR");
        var c = circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", ana), nivel(2, "1000", "2000", "TODOS", ana));
        criado("/compras/circuitos", c);
        var caminho = "/compras/circuitos/" + c.get("id");

        var mudado = feito(200, pedir("PUT", caminho, admin, dados(c, "nome", "Novo " + unico(), "niveis", List.of(nivel(5, "0", "9", "MAIORIA", rui))))).corpo();
        assertThat(mudado).isEqualTo(daLista(c.get("id")));
        assertThat(mudado.get("niveis")).hasSize(1);
        assertThat(mudado.get("niveis").get(0).get("aprovadores").get(0).get("nome").asString()).isEqualTo(rui.nome());

        // Gravar o mesmo, e pôr como já está, não é uma mudança.
        feito(200, pedir("PUT", caminho, admin, dados(c, "nome", mudado.get("nome").asString(), "niveis", List.of(nivel(5, "0.00", "9.0", "MAIORIA", rui)))));
        feito(200, pedir("POST", caminho + "/activacao", admin, Map.of("activo", true)));
        feito(200, pedir("POST", caminho + "/activacao", admin, Map.of("activo", false)));
        assertThat(feito(200, pedir("POST", caminho + "/activacao", admin, Map.of("activo", true))).corpo().get("activo").asBoolean()).isTrue();
        assertThat(auditoria((String) c.get("id"))).containsExactlyInAnyOrder("CRIAR", "ALTERAR", "DESACTIVAR", "ACTIVAR");

        var nenhum = "/compras/circuitos/" + UUID.randomUUID();
        assertThat(pedir("PUT", nenhum, admin, dados(c)).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", nenhum + "/activacao", admin, Map.of("activo", false)).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void osPedidosInvalidosNaoGravamNada() {
        var ana = criarPessoa("GESTOR");
        var bom = nivel(1, "0", "1000", "TODOS", ana);
        var c = circuito(REQUISICAO, bom);
        var antes = circuitosGravados();
        var semId = new java.util.HashMap<>(c);
        semId.remove("id");
        var maus = new ArrayList<Map<String, Object>>(List.of(semId, com(c, "tipo", "OUTRO"), com(c, "nome", "  "), com(c, "nome", "x".repeat(101)), com(c, "activo", null), com(c, "niveis", List.of()), com(c, "a mais", 1),
            com(c, "niveis", List.of(bom, bom))));
        for (var mudanca : List.<Object[]>of(new Object[] {"nivel", 0}, new Object[] {"nome", ""}, new Object[] {"minimo", "-1"}, new Object[] {"minimo", "0.001"}, new Object[] {"maximo", "0"}, new Object[] {"maximo", 5},
            new Object[] {"quorum", "DOIS"}, new Object[] {"quorum", null}, new Object[] {"aprovadores", List.of()}, new Object[] {"aprovadores", List.of(ana.id(), ana.id())}))
            maus.add(com(c, "niveis", List.of(com(bom, mudanca))));
        for (var mau : maus) assertThat(pedir("POST", "/compras/circuitos", admin, mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(circuitosGravados()).isEqualTo(antes);

        criado("/compras/circuitos", c);
        assertThat(pedir("PUT", "/compras/circuitos/" + c.get("id"), admin, com(dados(c), "tipo", PEDIDO)).codigo()).as("o tipo não muda").isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("PUT", "/compras/circuitos/" + c.get("id"), admin, dados(c, "niveis", List.of(bom, bom))).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("POST", "/compras/circuitos/" + c.get("id") + "/activacao", admin, Map.of()).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void osAprovadoresSaoOsActivosQuePodemDecidir() {
        var ana = criarPessoa("GESTOR");
        var operador = criarPessoa("OPERADOR");
        var saiu = criarPessoa("ADMIN");
        desactivar(saiu);

        var lista = feito(200, pedir("GET", "/compras/aprovadores", admin, null)).corpo();

        assertThat(lista.valueStream().map(a -> a.get("id").asString())).contains(ana.id()).doesNotContain(operador.id(), saiu.id());
        assertThat(lista.valueStream().map(a -> a.get("nome").asString())).contains(ana.nome(), "Ana");
        assertThat(lista.get(0).propertyNames()).containsExactlyInAnyOrder("id", "nome");
    }

    @Test
    void semPermissaoDeConfigurarNadaPassa() {
        var c = circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", criarPessoa("GESTOR")));
        criado("/compras/circuitos", c);
        var operador = entrarComo("OPERADOR");
        var caminho = "/compras/circuitos/" + c.get("id");
        assertThat(Stream.of(pedir("GET", "/compras/circuitos", operador, null), pedir("GET", "/compras/aprovadores", operador, null), pedir("POST", "/compras/circuitos", operador, com(c, "id", UUID.randomUUID())),
            pedir("PUT", caminho, operador, dados(c)), pedir("POST", caminho + "/activacao", operador, Map.of("activo", false))).map(R::codigo)).containsOnly(SEM_PERMISSAO);
        assertThat(daLista(c.get("id")).get("activo").asBoolean()).isTrue();
    }

    /** O número escolhia pela ordem no código: 0 era QUALQUER_UM. */
    @Test
    void oQuorumVemPeloNome() {
        var ana = criarPessoa("GESTOR");
        var antes = circuitosGravados();
        assertThat(Stream.of(0, 1, "0", "", " ").map(q -> pedir("POST", "/compras/circuitos", admin, circuito(REQUISICAO, com(nivel(1, "0", "1000", "TODOS", ana), "quorum", q))).codigo()))
            .containsOnly(PEDIDO_INVALIDO);
        assertThat(circuitosGravados()).isEqualTo(antes);
    }
}
