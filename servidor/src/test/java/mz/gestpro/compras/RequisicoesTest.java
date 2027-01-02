package mz.gestpro.compras;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A requisição sem circuito: criar, ler, editar, submeter e cancelar. */
class RequisicoesTest extends CenarioDeCompras {
    @Test
    void oServidorFazAsContasEDaONumero() {
        var produto = criarProduto();
        var operador = pessoa("OPERADOR");
        var pedido = requisicao("prioridade", "ALTA", "entregaDesejada", "2027-02-01", "observacoes", " Para a loja ", "linhas", List.of(
            linha("produto", produto, "quantidade", "0.3333", "precoEstimado", "10.01", "observacoes", "Saco de 5 kg"), linha("descricao", "Transporte", "quantidade", "1", "precoEstimado", "0")));

        var r = feito(201, pedir("POST", "/compras/requisicoes", operador.sessao(), pedido)).corpo();

        assertThat(r.get("numero").asString()).matches("REQ/2027/\\d{6}");
        assertThat(r.get("estado").asString()).isEqualTo("RASCUNHO");
        assertThat(r.get("solicitante").asString()).isEqualTo(operador.id());
        assertThat(r.get("solicitanteNome").asString()).isEqualTo(operador.nome());
        assertThat(r.get("data").asString()).isEqualTo(INICIO.toString());
        assertThat(r.get("entregaDesejada").asString()).isEqualTo("2027-02-01");
        assertThat(r.get("observacoes").asString()).isEqualTo("Para a loja");
        // 0,3333 × 10,01 = 3,336333
        assertThat(r.get("total").asString()).isEqualTo("3.34");
        assertThat(r.get("linhas").valueStream().map(l -> l.get("ordem").asInt() + " " + l.get("quantidade").asString() + " × " + l.get("precoEstimado").asString() + " = " + l.get("subtotal").asString()))
            .containsExactly("1 0.3333 × 10.01 = 3.34", "2 1.0000 × 0.00 = 0.00");
        assertThat(r.get("linhas").get(0).get("produto").asString()).isEqualTo(produto);
        assertThat(r.get("niveis")).isEmpty();
        assertThat(r.has("pedido") || r.has("motivoFim")).isFalse();
        assertThat(r).isEqualTo(ler(pedido));
        assertThat(criado("/compras/requisicoes", requisicao()).corpo().get("prioridade").asString()).isEqualTo("MEDIA");
    }

    /** 0,5 × 0,01 dá 0,005, meio cêntimo certo: cada linha arredonda para cima, e só depois se somam. */
    @Test
    void meioCentimoArredondaParaCimaEmCadaLinha() {
        var meia = linha("quantidade", "0.5", "precoEstimado", "0.01");
        var r = criado("/compras/requisicoes", requisicao("linhas", List.of(meia, meia, meia))).corpo();
        assertThat(r.get("linhas").valueStream().map(l -> l.get("subtotal").asString())).containsExactly("0.01", "0.01", "0.01");
        assertThat(r.get("total").asString()).isEqualTo("0.03");
    }

    /** O Posto pode mandar mais casas do que a base guarda. */
    @Test
    void repetirComNanossegundosNaDataDevolveAMesma() {
        var pedido = requisicao("data", "2027-01-15T09:00:00.123456789Z");
        var primeira = criado("/compras/requisicoes", pedido).corpo();
        assertThat(primeira.get("data").asString()).isEqualTo("2027-01-15T09:00:00.123Z");
        assertThat(criado("/compras/requisicoes", pedido).corpo()).isEqualTo(primeira);
    }

    @Test
    void oAnoDaRequisicaoEODeMaputo() {
        var pedido = requisicao();
        criado("/compras/requisicoes", pedido);
        var r = feito(200, pedir("PUT", caminho(pedido), admin, cabecalho(pedido, "data", "2026-12-31T22:00:00Z"))).corpo();
        assertThat(r.get("data").asString()).as("já é 2027 em Maputo").isEqualTo("2026-12-31T22:00:00Z");
        assertThat(r).isEqualTo(ler(pedido));
    }

    @Test
    void cadaPaginaTemCinquenta() {
        var sector = "Sector " + unico();
        var criadas = new ArrayList<String>();
        for (int i = 0; i < 51; i++) criadas.addFirst(criado("/compras/requisicoes", requisicao("departamento", sector)).texto("id"));
        var primeira = lista("?pesquisa=" + url(sector) + "&pagina=0");
        var segunda = lista("?pesquisa=" + url(sector) + "&pagina=1");
        assertThat(ids(primeira)).isEqualTo(criadas.subList(0, 50));
        assertThat(ids(segunda)).containsExactly(criadas.getLast());
        assertThat(List.of(primeira.get("total").asInt(), segunda.get("total").asInt())).containsOnly(51);
    }

    @Test
    void repetirOPedidoDevolveAMesmaRequisicaoSemGastarNumero() throws Exception {
        var pedido = requisicao();
        var antes = gravado();

        var iguais = aoMesmoTempo(4, i -> pedir("POST", "/compras/requisicoes", admin, pedido));
        assertThat(iguais).extracting(R::estado).containsOnly(201);
        assertThat(iguais).extracting(R::corpo).containsOnly(ler(pedido));
        var depois = gravado();
        assertThat(depois.requisicoes()).isEqualTo(antes.requisicoes() + 1);
        assertThat(depois.numeros()).isEqualTo(antes.numeros() + 1);

        for (var outro : List.of(com(pedido, "departamento", "Outro"), com(pedido, "data", INICIO.minusSeconds(1)), com(pedido, "prioridade", "BAIXA"), com(pedido, "linhas", List.of(linha(), linha())),
                com(pedido, "linhas", List.of(linha("precoEstimado", "99")))))
            assertThat(pedir("POST", "/compras/requisicoes", admin, outro).codigo()).as("%s", outro).isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(pedir("POST", "/compras/requisicoes", entrarComo("GESTOR"), pedido).codigo()).as("quem pede é outro").isEqualTo(OPERACAO_JA_REGISTADA);

        // Submetida, continua a ser a mesma; editada, já tem outros dados.
        mudar(pedido, "submissao", null);
        assertThat(criado("/compras/requisicoes", pedido).texto("estado")).isEqualTo("APROVADA");
        var editada = requisicao();
        criado("/compras/requisicoes", editada);
        feito(200, pedir("PUT", caminho(editada), admin, cabecalho(editada, "departamento", "Armazém")));
        assertThat(pedir("POST", "/compras/requisicoes", admin, editada).codigo()).isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(gravado().numeros()).isEqualTo(antes.numeros() + 2);
    }

    @Test
    void osPedidosInvalidosNaoGastamNumero() {
        var antes = gravado();
        var amanhaEmMaputo = "2027-01-15T22:00:00Z";
        for (var mau : List.of(requisicao("data", amanhaEmMaputo), requisicao("data", null), requisicao("departamento", " "), requisicao("departamento", "x".repeat(101)), requisicao("justificacao", "Faz falta"),
                requisicao("prioridade", "MAXIMA"), requisicao("entregaDesejada", "+999999-01-01"), requisicao("observacoes", "a\0b"), requisicao("linhas", List.of()), requisicao("total", "1"),
                requisicao("linhas", Collections.nCopies(201, linha())), requisicao("linhas", List.of(linha("quantidade", "0"))), requisicao("linhas", List.of(linha("quantidade", "1.00001"))),
                requisicao("linhas", List.of(linha("precoEstimado", "1.001"))), requisicao("linhas", List.of(linha("precoEstimado", "-1"))), requisicao("linhas", List.of(linha("descricao", ""))),
                requisicao("linhas", List.of(linha("unidadeMedida", null)))))
            assertThat(pedir("POST", "/compras/requisicoes", admin, mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("POST", "/compras/requisicoes", admin, requisicao("linhas", List.of(linha("produto", UUID.randomUUID())))).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/compras/requisicoes", admin, requisicao("linhas", List.of(linha("quantidade", "9999999999", "precoEstimado", "999999999999")))).codigo()).isEqualTo(VALOR_DEMASIADO_GRANDE);
        assertThat(pedir("POST", "/compras/requisicoes", admin, requisicao("linhas", List.of(linha("quantidade", "10", "precoEstimado", "999999999999"), linha("quantidade", "1", "precoEstimado", "10")))).codigo())
            .as("10 000 000 000 000 certos").isEqualTo(VALOR_DEMASIADO_GRANDE);
        assertThat(pedir("POST", "/compras/requisicoes", admin, requisicao("data", "2025-12-31T12:00:00Z")).codigo()).isEqualTo(SERIE_NAO_ENCONTRADA);
        assertThat(gravado()).isEqualTo(antes);

        // Hoje até ao fim do dia de Maputo, e uma de Dezembro que só agora se escreve.
        feito(201, pedir("POST", "/compras/requisicoes", admin, requisicao("data", "2027-01-15T21:59:59Z")));
        assertThat(criado("/compras/requisicoes", requisicao("data", "2026-12-31T21:59:59Z")).texto("numero")).startsWith("REQ/2026/");
        assertThat(criado("/compras/requisicoes", requisicao("data", "2026-12-31T22:00:00Z")).texto("numero")).as("já é Janeiro em Maputo").startsWith("REQ/2027/");
    }

    @Test
    void soOCabecalhoDeUmRascunhoSeEdita() {
        var pedido = requisicao("observacoes", "Urgente", "prioridade", "ALTA");
        criado("/compras/requisicoes", pedido);
        var novo = cabecalho(pedido, "departamento", "Armazém", "data", "2027-01-01T00:00:00Z", "entregaDesejada", "2027-03-01");
        novo.remove("observacoes");
        novo.remove("prioridade");

        var r = feito(200, pedir("PUT", caminho(pedido), admin, novo)).corpo();
        assertThat(r).isEqualTo(ler(pedido));
        assertThat(r.get("departamento").asString()).isEqualTo("Armazém");
        assertThat(r.get("data").asString()).isEqualTo("2027-01-01T00:00:00Z");
        assertThat(r.get("prioridade").asString()).isEqualTo("MEDIA");
        assertThat(r.has("observacoes")).isFalse();
        assertThat(r.get("linhas")).hasSize(1);
        feito(200, pedir("PUT", caminho(pedido), admin, novo));
        assertThat(auditoria(id(pedido))).as("gravar o mesmo não é uma mudança").containsExactly("ALTERAR");

        for (var mau : List.of(com(novo, "data", "2026-12-31T21:59:59Z"), com(novo, "data", "2027-01-15T22:00:00Z"), com(novo, "justificacao", "curta"), com(novo, "linhas", List.of(linha()))))
            assertThat(pedir("PUT", caminho(pedido), admin, mau).codigo()).as("%s", mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("PUT", "/compras/requisicoes/" + UUID.randomUUID(), admin, novo).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(ler(pedido)).isEqualTo(r);

        mudar(pedido, "submissao", null);
        recusaPeloEstado(pedir("PUT", caminho(pedido), admin, novo), pedido, "APROVADA");
    }

    @Test
    void semCircuitoActivoSubmeterAprova() {
        var ana = criarPessoa("GESTOR");
        criado("/compras/circuitos", com(circuito(REQUISICAO, nivel(1, "0", "1000", "TODOS", ana)), "activo", false));
        criado("/compras/circuitos", circuito(PEDIDO, nivel(1, "0", "1000", "TODOS", ana)));
        var pedido = requisicao();
        criado("/compras/requisicoes", pedido);

        var r = mudar(pedido, "submissao", null);
        assertThat(r.get("estado").asString()).isEqualTo("APROVADA");
        assertThat(r.get("niveis")).isEmpty();
        recusaPeloEstado(pedir("POST", caminho(pedido) + "/submissao", admin, null), pedido, "APROVADA");
        assertThat(pedir("POST", "/compras/requisicoes/" + UUID.randomUUID() + "/submissao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(auditoria(id(pedido))).containsExactly("SUBMETER");
    }

    @Test
    void cancelaSeAntesEDepoisDeAprovada() {
        var rascunho = requisicao("observacoes", "Para a loja");
        criado("/compras/requisicoes", rascunho);
        for (var motivo : List.of("", "  ", "x".repeat(501))) assertThat(pedir("POST", caminho(rascunho) + "/cancelamento", admin, Map.of("motivo", motivo)).codigo()).isEqualTo(PEDIDO_INVALIDO);
        var r = mudar(rascunho, "cancelamento", Map.of("motivo", "Já há"));
        assertThat(r.get("estado").asString()).isEqualTo("CANCELADA");
        assertThat(r.get("motivoFim").asString()).isEqualTo("Já há");
        assertThat(r.get("observacoes").asString()).as("o motivo não as substitui").isEqualTo("Para a loja");
        recusaPeloEstado(pedir("POST", caminho(rascunho) + "/cancelamento", admin, Map.of("motivo", "Outra vez")), rascunho, "CANCELADA");
        recusaPeloEstado(pedir("POST", caminho(rascunho) + "/submissao", admin, null), rascunho, "CANCELADA");
        assertThat(auditoria(id(rascunho))).containsExactly("CANCELAR");

        var aprovada = requisicao();
        criado("/compras/requisicoes", aprovada);
        mudar(aprovada, "submissao", null);
        assertThat(mudar(aprovada, "cancelamento", Map.of("motivo", "x")).get("estado").asString()).isEqualTo("CANCELADA");
    }

    @Test
    void duasMudancasAoMesmoTempoSoUmaPassa() throws Exception {
        var pedido = requisicao();
        criado("/compras/requisicoes", pedido);
        assertThat(aoMesmoTempo(4, i -> pedir("POST", caminho(pedido) + "/submissao", admin, null))).extracting(R::codigo).containsOnlyOnce((CodigoErro) null).contains(DOCUMENTO_NOUTRO_ESTADO);
        assertThat(auditoria(id(pedido))).containsExactly("SUBMETER");
        assertThat(aoMesmoTempo(4, i -> pedir("POST", caminho(pedido) + "/cancelamento", admin, Map.of("motivo", "Engano " + i)))).extracting(R::codigo).containsOnlyOnce((CodigoErro) null);
        assertThat(auditoria(id(pedido))).containsExactlyInAnyOrder("SUBMETER", "CANCELAR");
    }

    @Test
    void aListaFiltraEOsIndicadoresContamTudo() {
        var antes = feito(200, pedir("GET", "/compras/requisicoes", admin, null)).corpo().get("indicadores");
        var sector = "Sector " + unico();
        var primeira = requisicao("departamento", sector, "prioridade", "URGENTE");
        var segunda = requisicao("departamento", sector, "linhas", List.of(linha("quantidade", "2", "precoEstimado", "100.50")));
        var terceira = requisicao("departamento", sector);
        for (var r : List.of(primeira, segunda, terceira)) criado("/compras/requisicoes", r);
        mudar(segunda, "submissao", null);
        mudar(terceira, "cancelamento", Map.of("motivo", "Engano"));

        var lista = lista("?pesquisa=" + url(sector.toUpperCase()));
        assertThat(lista.get("total").asInt()).isEqualTo(3);
        assertThat(ids(lista)).as("da mais recente para a mais antiga").containsExactly(id(terceira), id(segunda), id(primeira));
        assertThat(lista.get("itens").get(1).propertyNames()).containsExactlyInAnyOrder("id", "numero", "data", "solicitante", "departamento", "prioridade", "estado", "total");
        assertThat(lista.get("itens").get(1).get("solicitante").asString()).isEqualTo("Ana");
        assertThat(ids(lista("?pesquisa=" + url(sector) + "&estado=APROVADA"))).containsExactly(id(segunda));
        assertThat(ids(lista("?pesquisa=" + url(sector) + "&prioridade=URGENTE"))).containsExactly(id(primeira));
        assertThat(ids(lista("?pesquisa=" + url(ler(primeira).get("numero").asString())))).containsExactly(id(primeira));
        assertThat(lista("?pesquisa=" + url(sector) + "&pagina=1").get("itens")).isEmpty();
        assertThat(ids(lista("?pesquisa=" + url("%")))).as("não é um curinga").isEmpty();

        var depois = lista.get("indicadores");
        assertThat(depois.get("total").asInt()).isEqualTo(antes.get("total").asInt() + 3);
        assertThat(depois.get("aprovadas").asInt()).isEqualTo(antes.get("aprovadas").asInt() + 1);
        assertThat(depois.get("pendentes").asInt()).isEqualTo(antes.get("pendentes").asInt());
        assertThat(valor(depois).subtract(valor(antes))).as("em qualquer estado").isEqualByComparingTo("1172.00");

        for (var mau : List.of("?estado=PENDENTE", "?prioridade=x", "?pagina=-1", "?pagina=100001", "?pagina=x", "?pesquisa=" + "a".repeat(101)))
            assertThat(pedir("GET", "/compras/requisicoes" + mau, admin, null).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("GET", "/compras/requisicoes/" + UUID.randomUUID(), admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void cadaOperacaoPedeASuaPermissao() {
        var pedido = requisicao();
        criado("/compras/requisicoes", pedido);
        var leitura = entrarComo("LEITURA");
        var operador = entrarComo("OPERADOR");
        var antes = gravado();

        feito(200, pedir("GET", "/compras/requisicoes", leitura, null));
        feito(200, pedir("GET", caminho(pedido), leitura, null));
        assertThat(Stream.of(pedir("POST", "/compras/requisicoes", leitura, requisicao()), pedir("PUT", caminho(pedido), leitura, cabecalho(pedido)), pedir("POST", caminho(pedido) + "/submissao", leitura, null),
            pedir("POST", caminho(pedido) + "/cancelamento", operador, Map.of("motivo", "x"))).map(R::codigo)).containsOnly(SEM_PERMISSAO);
        assertThat(gravado()).isEqualTo(antes);
        assertThat(ler(pedido).get("estado").asString()).isEqualTo("RASCUNHO");
        feito(200, pedir("PUT", caminho(pedido), operador, cabecalho(pedido, "departamento", "Loja 2")));
        feito(200, pedir("POST", caminho(pedido) + "/submissao", operador, null));
    }

    @Test
    void osNumerosNaoTemFalhas() throws Exception {
        var antes = gravado().numeros();
        var r = aoMesmoTempo(5, i -> i == 2 ? pedir("POST", "/compras/requisicoes", admin, requisicao("linhas", List.of(linha("produto", UUID.randomUUID())))) : pedir("POST", "/compras/requisicoes", admin, requisicao()));
        assertThat(r.stream().filter(x -> x.estado() == 201).map(x -> Integer.parseInt(x.texto("numero").substring(9)))).containsExactlyInAnyOrder(antes + 1, antes + 2, antes + 3, antes + 4);
    }

    private static BigDecimal valor(JsonNode indicadores) {
        return new BigDecimal(indicadores.get("valor").asString());
    }

    private JsonNode lista(String filtros) {
        return feito(200, pedir("GET", "/compras/requisicoes" + filtros, admin, null)).corpo();
    }

    /** É facultativa: lida como vazia, ficava MEDIA sem ninguém a escolher. */
    @Test
    void aPrioridadeVemPeloNome() {
        var antes = gravado();
        assertThat(Stream.of(0, "0", "", " ").map(p -> pedir("POST", "/compras/requisicoes", admin, requisicao("prioridade", p)).codigo())).containsOnly(PEDIDO_INVALIDO);
        assertThat(gravado()).isEqualTo(antes);
    }
}
