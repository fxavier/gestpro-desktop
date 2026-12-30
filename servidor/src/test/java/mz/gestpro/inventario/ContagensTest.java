package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ContagensTest extends CenarioDeInventario {
    private String abrir(Object... mudancas) {
        return criado("/contagens", com(Map.of("armazem", armazem, "cega", false), mudancas)).texto("id");
    }

    private R contar(String contagem, String produto, String quantidade) {
        return contar(contagem, UUID.randomUUID(), produto, quantidade);
    }

    private R contar(String contagem, UUID pedido, String produto, String quantidade) {
        return pedir("PUT", "/contagens/" + contagem + "/itens/" + produto, admin, Map.of("id", pedido, "quantidade", quantidade));
    }

    private void contado(String contagem, String produto, String quantidade) {
        assertThat(contar(contagem, produto, quantidade).estado()).isEqualTo(200);
    }

    private R justificar(String contagem, String produto) {
        return pedir("PUT", "/contagens/" + contagem + "/itens/" + produto + "/justificacao", admin, Map.of("justificacao", "Está emprestado"));
    }

    private R reconciliar(String contagem, String testemunho) {
        return pedir("POST", "/contagens/" + contagem + "/reconciliacao", testemunho, null);
    }

    private R cancelar(String contagem) {
        return pedir("POST", "/contagens/" + contagem + "/cancelamento", admin, Map.of("motivo", "Engano no armazém"));
    }

    private JsonNode item(String contagem, String produto) {
        return pedir("GET", "/contagens/" + contagem, admin, null).corpo().get("itens").valueStream().filter(i -> i.get("produto").asString().equals(produto)).findFirst().orElseThrow();
    }

    @Test
    void doPrincipioAoFim() {
        var falta = comStock("100");
        var sobra = comStock("100");
        var certo = comStock("7");
        var contagem = criado("/contagens", Map.of("armazem", armazem, "cega", false, "observacoes", " Mensal "));
        assertThat(contagem.texto("numero")).matches("CTG/2027/[0-9]{6}");
        assertThat(contagem.texto("observacoes")).isEqualTo("Mensal");
        var id = contagem.texto("id");
        assertThat(contagem.corpo().get("itens")).hasSize(3).allSatisfy(i -> assertThat(i.get("estado").asString()).isEqualTo("PENDENTE"));
        assertThat(item(id, falta).toString()).contains("\"saldoSistema\":\"100.0000\"").doesNotContain("contada", "diferenca", "justificacao");
        assertThat(reconciliar(id, admin).codigo()).isEqualTo(ITENS_PENDENTES);
        assertThat(pedir("POST", "/contagens/" + id + "/conclusao", admin, null).codigo()).isEqualTo(CONTAGEM_POR_RECONCILIAR);

        assertThat(contar(id, falta, "97.0005").texto("diferenca")).isEqualTo("-2.9995");
        assertThat(contar(id, sobra, "101").texto("diferenca")).isEqualTo("1.0000");
        assertThat(contar(id, certo, "7").texto("diferenca")).isEqualTo("0.0000");
        var r = reconciliar(id, admin);
        assertThat(r.texto("estado")).as("%s", r.corpo()).isEqualTo("RECONCILIADA");
        assertThat(r.corpo().has("reconciliadaPor") && r.corpo().has("reconciliadaEm")).isTrue();
        assertThat(saldo(falta)).isEqualTo("97.0005");
        assertThat(saldo(sobra)).isEqualTo("101.0000");
        assertThat(movimentos(falta)).startsWith("SAIDA 2.9995 AjusteInventario");
        assertThat(movimentos(sobra)).startsWith("ENTRADA 1.0000 AjusteInventario");
        assertThat(movimentos(certo)).as("sem diferença não há ajuste").hasSize(1);
        var movimento = pedir("GET", "/stock/movimentos?produto=" + falta, admin, null).corpo().get("itens").get(0);
        assertThat(movimento.get("documento").asString()).isEqualTo(id);
        assertThat(movimento.get("motivo").asString()).isEqualTo("Ajuste de contagem " + contagem.texto("numero"));
        assertThat(item(id, falta).get("estado").asString()).isEqualTo("AJUSTADO");
        assertThat(item(id, certo).get("estado").asString()).isEqualTo("CONTADO");

        for (var recusado : List.of(contar(id, falta, "1"), justificar(id, falta), reconciliar(id, admin), cancelar(id))) assertThat(recusado.codigo()).isEqualTo(CONTAGEM_NAO_ABERTA);
        assertThat(saldo(falta)).isEqualTo("97.0005");
        var concluida = pedir("POST", "/contagens/" + id + "/conclusao", admin, null);
        assertThat(concluida.texto("estado")).isEqualTo("CONCLUIDA");
        assertThat(concluida.corpo().has("terminadaEm")).isTrue();
        assertThat(pedir("POST", "/contagens/" + id + "/conclusao", admin, null).codigo()).isEqualTo(CONTAGEM_NAO_ABERTA);
    }

    /** O gespro mede contra o saldo da abertura e, com este caso, deixava 90 em vez de 95. */
    @Test
    void venderEntreAbrirEContarNaoEntraNaDiferenca() {
        var produto = comStock("100");
        var id = abrir();
        vender(produto, "5");
        assertThat(contar(id, produto, "95").texto("diferenca")).isEqualTo("0.0000");
        assertThat(reconciliar(id, admin).estado()).isEqualTo(200);
        assertThat(saldo(produto)).isEqualTo("95.0000");
    }

    @Test
    void venderEntreContarEReconciliarNaoSePerde() {
        var produto = comStock("100");
        var id = abrir();
        contado(id, produto, "98");
        vender(produto, "5");
        assertThat(reconciliar(id, admin).estado()).isEqualTo(200);
        assertThat(saldo(produto)).isEqualTo("93.0000");
    }

    /** A resposta perdeu-se e o Posto repete: fixar o saldo outra vez dava uma sobra de 4 que ninguém contou. */
    @Test
    void repetirOPedidoDeContarNaoContaOutraVez() {
        var produto = comStock("100");
        var outro = comStock("100");
        var id = abrir();
        var pedido = UUID.randomUUID();
        assertThat(contar(id, pedido, produto, "100").texto("diferenca")).isEqualTo("0.0000");
        vender(produto, "4");
        assertThat(contar(id, pedido, produto, "100.0").texto("diferenca")).isEqualTo("0.0000");
        assertThat(contar(id, pedido, produto, "99").codigo()).isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(contar(id, pedido, outro, "100").codigo()).isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(item(id, outro).get("estado").asString()).isEqualTo("PENDENTE");
        justificar(id, produto);
        assertThat(contar(id, pedido, produto, "100").texto("estado")).as("como está").isEqualTo("JUSTIFICADO");

        contado(id, produto, "96");
        contado(id, outro, "99");
        var ultimo = UUID.randomUUID();
        assertThat(contar(id, ultimo, outro, "100").texto("diferenca")).isEqualTo("0.0000");
        assertThat(reconciliar(id, admin).estado()).isEqualTo(200);
        assertThat(saldo(produto)).isEqualTo("96.0000");
        assertThat(contar(id, ultimo, outro, "100").estado()).as("mesmo depois de fechada").isEqualTo(200);
        assertThat(contar(id, outro, "100").codigo()).isEqualTo(CONTAGEM_NAO_ABERTA);
    }

    @Test
    void contarEsperaPelaVendaQueEstaAMeio() throws Exception {
        var produto = comStock("100");
        var id = abrir();
        var contado = aMeioDe(() -> stock.baixarDaVenda(UUID.randomUUID(), id(armazem), linhas(produto, "5"), AUTOR), () -> contar(id, produto, "95"));
        assertThat(contado.texto("diferenca")).isEqualTo("0.0000");
    }

    @Test
    void seOSaldoJaNaoChegaParaADiferencaNadaSeAjusta() {
        var a = comStock("10");
        var b = comStock("10");
        var id = abrir();
        contado(id, a, "9");
        contado(id, b, "2");
        vender(b, "9");
        assertThat(reconciliar(id, admin).codigo()).isEqualTo(STOCK_INSUFICIENTE);
        assertThat(saldo(a)).isEqualTo("10.0000");
        assertThat(pedir("GET", "/contagens/" + id, admin, null).texto("estado")).isEqualTo("EM_CONTAGEM");
        contado(id, b, "1");
        assertThat(reconciliar(id, admin).estado()).as("recontado").isEqualTo(200);
        assertThat(saldo(a)).isEqualTo("9.0000");
        assertThat(saldo(b)).isEqualTo("1.0000");
    }

    /** O OPERADOR reconcilia, mas não aprova diferenças grandes. */
    @Test
    void cincoPorCentoPassaEAcimaDissoPrecisaDeAprovacao() {
        var operador = entrarComo("OPERADOR");
        for (var caso : List.of(new String[] {"20", "19", "sim"}, new String[] {"20", "21", "sim"}, new String[] {"20", "18.9999", "não"}, new String[] {"20", "21.0001", "não"})) {
            armazem = criarArmazem();
            var produto = comStock(caso[0]);
            var id = abrir();
            contado(id, produto, caso[1]);
            var r = reconciliar(id, operador);
            if (caso[2].equals("sim")) assertThat(r.estado()).as(caso[1]).isEqualTo(200);
            else {
                assertThat(r.codigo()).as(caso[1]).isEqualTo(DISCREPANCIA_SEM_APROVACAO);
                assertThat(saldo(produto)).isEqualTo("20.0000");
                assertThat(reconciliar(id, admin).estado()).isEqualTo(200);
            }
            assertThat(new java.math.BigDecimal(saldo(produto))).isEqualByComparingTo(caso[1]);
        }
    }

    @Test
    void sobreSaldoZeroQualquerDiferencaPrecisaDeAprovacao() {
        var operador = entrarComo("OPERADOR");
        var produto = comStock("3");
        criado("/stock/saidas", saida(produto, "3"));
        var id = abrir();
        contado(id, produto, "0.0001");
        assertThat(reconciliar(id, operador).codigo()).isEqualTo(DISCREPANCIA_SEM_APROVACAO);
        contado(id, produto, "0");
        assertThat(reconciliar(id, operador).estado()).isEqualTo(200);
        assertThat(movimentos(produto)).hasSize(2);
    }

    /** No gespro bastava justificar para uma falta grande passar sem ninguém a aprovar, e até sem contar. */
    @Test
    void justificarExigeContarEAcimaDoLimiteTambemPrecisaDeAprovacao() {
        var operador = entrarComo("OPERADOR");
        var produto = comStock("20");
        var id = abrir();
        assertThat(justificar(id, produto).codigo()).isEqualTo(ITEM_POR_CONTAR);
        assertThat(justificar(id, criarProduto()).codigo()).isEqualTo(NAO_ENCONTRADO);
        contado(id, produto, "10");
        assertThat(justificar(id, produto).texto("estado")).isEqualTo("JUSTIFICADO");
        assertThat(reconciliar(id, operador).codigo()).isEqualTo(DISCREPANCIA_SEM_APROVACAO);

        assertThat(contar(id, produto, "11").corpo().toString()).as("recontar apaga a justificação").contains("CONTADO").doesNotContain("justificacao");
        assertThat(item(id, produto).has("justificacao")).isFalse();
        assertThat(justificar(id, produto).texto("justificacao")).isEqualTo("Está emprestado");
        assertThat(reconciliar(id, admin).estado()).isEqualTo(200);
        assertThat(saldo(produto)).as("justificada: a diferença aceita-se, o stock não muda").isEqualTo("20.0000");
        assertThat(movimentos(produto)).hasSize(1);
        assertThat(item(id, produto).get("estado").asString()).isEqualTo("JUSTIFICADO");
    }

    @Test
    void reconciliarAoMesmoTempoAjustaUmaSoVez() throws Exception {
        var produto = comStock("100");
        var id = abrir();
        contado(id, produto, "98");
        var r = aoMesmoTempo(8, i -> reconciliar(id, admin));
        assertThat(r).filteredOn(x -> x.estado() == 200).hasSize(1);
        assertThat(r).filteredOn(x -> x.estado() != 200).extracting(R::codigo).containsOnly(CONTAGEM_NAO_ABERTA);
        assertThat(saldo(produto)).isEqualTo("98.0000");
        assertThat(movimentos(produto)).hasSize(2);
    }

    /** Quem conta e quem vende ao mesmo tempo: a diferença é sempre a verdadeira, que aqui é nenhuma. */
    @Test
    void contarEVenderEReconciliarAoMesmoTempoNaoDaoImpasse() throws Exception {
        var a = comStock("100");
        var b = comStock("100");
        var id = abrir();
        contado(id, a, "100");
        contado(id, b, "99");
        aoMesmoTempo(20, i -> i == 10 ? reconciliar(id, admin).estado() : vender(i % 2 == 0 ? new Object[] {a, "1", b, "1"} : new Object[] {b, "1", a, "1"}));
        assertThat(saldo(a)).isEqualTo("81.0000");
        assertThat(saldo(b)).isEqualTo("80.0000");
    }

    @Test
    void soUmaAbertaPorArmazemTambemAoMesmoTempo() throws Exception {
        comStock("1");
        var pedido = Map.of("armazem", armazem, "cega", false);
        var r = aoMesmoTempo(8, i -> pedir("POST", "/contagens", admin, pedido));
        assertThat(r).filteredOn(x -> x.estado() == 201).hasSize(1);
        assertThat(r).filteredOn(x -> x.estado() != 201).extracting(R::codigo).containsOnly(CONTAGEM_EM_ABERTO);
        var primeira = r.stream().filter(x -> x.estado() == 201).findFirst().orElseThrow();
        var cancelada = cancelar(primeira.texto("id"));
        assertThat(cancelada.texto("estado")).isEqualTo("CANCELADA");
        assertThat(cancelada.texto("motivoCancelamento")).isEqualTo("Engano no armazém");
        assertThat(cancelar(primeira.texto("id")).codigo()).isEqualTo(CONTAGEM_NAO_ABERTA);
        assertThat(pedir("POST", "/contagens/" + primeira.texto("id") + "/conclusao", admin, null).codigo()).isEqualTo(CONTAGEM_NAO_ABERTA);
        var segunda = criado("/contagens", pedido);
        assertThat(sequencia(segunda)).as("as recusas não gastaram números").isEqualTo(sequencia(primeira) + 1);
        armazem = criarArmazem();
        abrir();
    }

    private static int sequencia(R contagem) {
        return Integer.parseInt(contagem.texto("numero").substring(9));
    }

    @Test
    void oAmbitoEOQueJaTeveStockNesseArmazemEContarAcrescentaOResto() {
        var categoria = criado("/categorias", Map.of("nome", "K" + unico())).texto("id");
        var dentro = criarProduto("categoria", categoria);
        criado("/stock/entradas", entrada(dentro, "1"));
        criado("/stock/saidas", saida(dentro, "1"));
        var foraDaCategoria = comStock("2");
        var id = abrir("categoria", categoria);
        assertThat(pedir("GET", "/contagens/" + id, admin, null).corpo().get("itens").valueStream().map(i -> i.get("produto").asString())).as("também a zero").containsExactly(dentro);

        var nunca = criarProduto();
        var acrescentado = contar(id, nunca, "3");
        assertThat(acrescentado.texto("saldoSistema")).isEqualTo("0.0000");
        assertThat(acrescentado.texto("diferenca")).isEqualTo("3.0000");
        contado(id, dentro, "0");
        assertThat(reconciliar(id, admin).corpo().get("itens")).hasSize(2);
        assertThat(saldo(nunca)).isEqualTo("3.0000");
        assertThat(saldo(foraDaCategoria)).isEqualTo("2.0000");
    }

    @Test
    void aContagemCegaSoMostraOSistemaDepoisDeReconciliada() {
        var produto = comStock("100");
        var id = abrir("cega", true);
        for (var r : List.of(contar(id, produto, "99"), justificar(id, produto), contar(id, produto, "99")))
            assertThat(r.corpo().toString()).contains("\"contada\":\"99.0000\"").doesNotContain("saldoSistema", "diferenca");
        assertThat(item(id, produto).toString()).doesNotContain("saldoSistema", "diferenca");
        reconciliar(id, admin);
        assertThat(item(id, produto).toString()).contains("\"saldoSistema\":\"100.0000\"", "\"diferenca\":\"-1.0000\"");
    }

    @Test
    void validaEncontraEListaDaMaisRecente() {
        var produto = comStock("1");
        assertThat(pedir("POST", "/contagens", admin, Map.of("armazem", UUID.randomUUID(), "cega", false)).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false, "categoria", UUID.randomUUID())).codigo()).isEqualTo(NAO_ENCONTRADO);
        recusaOCampo("POST", "/contagens", Map.of("armazem", armazem), "cega");
        recusaOCampo("POST", "/contagens", Map.of("cega", true), "armazem");
        recusaOCampo("POST", "/contagens", Map.of("armazem", armazem, "cega", true, "observacoes", "x".repeat(2001)), "observacoes");
        var id = abrir();
        for (var q : new String[] {null, "-1", "1.00001", "10000000000"}) recusaOCampo("PUT", "/contagens/" + id + "/itens/" + produto, com(Map.of("id", UUID.randomUUID()), "quantidade", q), "quantidade");
        recusaOCampo("PUT", "/contagens/" + id + "/itens/" + produto, Map.of("quantidade", "1"), "id");
        for (var t : new String[] {null, "abcd", " abcd ", "x".repeat(2001)})
            recusaOCampo("PUT", "/contagens/" + id + "/itens/" + produto + "/justificacao", com(Map.of(), "justificacao", t), "justificacao");
        for (var t : new String[] {null, "abcd", "x".repeat(501)}) recusaOCampo("POST", "/contagens/" + id + "/cancelamento", com(Map.of(), "motivo", t), "motivo");
        assertThat(contar(id, criarProduto("controlaStock", false), "1").codigo()).isEqualTo(PRODUTO_SEM_STOCK);
        assertThat(contar(id, UUID.randomUUID().toString(), "1").codigo()).isEqualTo(NAO_ENCONTRADO);

        var nenhuma = UUID.randomUUID().toString();
        for (var r : List.of(pedir("GET", "/contagens/" + nenhuma, admin, null), contar(nenhuma, produto, "1"), justificar(nenhuma, produto), reconciliar(nenhuma, admin),
                pedir("POST", "/contagens/" + nenhuma + "/conclusao", admin, null), cancelar(nenhuma))) assertThat(r.codigo()).isEqualTo(NAO_ENCONTRADO);

        cancelar(id);
        var ultima = abrir();
        var lista = pedir("GET", "/contagens", admin, null).corpo().get("itens");
        assertThat(lista.get(0).get("id").asString()).isEqualTo(ultima);
        assertThat(lista.get(1).get("id").asString()).isEqualTo(id);
        assertThat(lista.get(1).propertyNames()).containsExactlyInAnyOrder("id", "numero", "armazem", "cega", "estado", "abertaPor", "abertaEm", "terminadaEm");
        recusaOCampo("GET", "/contagens?pagina=x", null, "pagina");
    }

    @Test
    void cadaOperacaoExigeASuaPermissao() {
        var produto = comStock("1");
        var id = abrir();
        var leitura = entrarComo("LEITURA");
        assertThat(pedir("GET", "/contagens/" + id, leitura, null).estado()).isEqualTo(200);
        var caminho = "/contagens/" + id;
        for (var r : List.of(pedir("POST", "/contagens", leitura, Map.of("armazem", armazem, "cega", false)),
                pedir("PUT", caminho + "/itens/" + produto, leitura, Map.of("id", UUID.randomUUID(), "quantidade", "1")),
                pedir("PUT", caminho + "/itens/" + produto + "/justificacao", leitura, Map.of("justificacao", "Porque sim")),
                reconciliar(id, leitura), pedir("POST", caminho + "/conclusao", leitura, null),
                pedir("POST", caminho + "/cancelamento", leitura, Map.of("motivo", "Porque sim")))) assertThat(r.codigo()).isEqualTo(CodigoErro.SEM_PERMISSAO);
    }
}
