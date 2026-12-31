package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.faturacao.Vendas.Meio.DINHEIRO;
import static mz.gestpro.faturacao.VendasTest.por;
import static mz.gestpro.nucleo.EmissorDeTaxas.tabela;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.faturacao.Vendas.Emitida;
import mz.gestpro.nucleo.EmissorDeTaxas;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.cadastros.TaxasDeTeste;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O que um pacote de taxas faz aos documentos. Um pacote não se desfaz, por isso cada teste tem o seu servidor. */
@Import(TaxasDeTeste.class)
@TestPropertySource(properties = "teste.contexto=mudanca-de-taxa")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MudancaDeTaxaTest extends CenarioComDinheiro {
    @Autowired EmissorDeTaxas emissorDeTaxas;
    @Autowired TaxasDeTeste taxas;
    @Autowired Vendas vendas;
    @Autowired Produtos produtos;
    private String pacote;

    private UUID produto(String categoria) {
        var r = pedir("POST", "/produtos", admin, Map.of("sku", unico(), "nome", "Queijo", "unidadeMedida", "UN", "precoVenda", "100", "categoriaIva", categoria));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return UUID.fromString(r.texto("id"));
    }

    private String taxaDe(UUID produto) {
        return pedir("GET", "/produtos/" + produto, admin, null).texto("taxaIva");
    }

    private Map<String, Object> facturaDe(UUID produto, String taxa) {
        return fatura("dataEmissao", relogio.agora, "dataVencimento", relogio.agora, "linhas", List.of(linha("produto", produto, "quantidade", "1", "precoUnitario", "100", "taxaIva", taxa)));
    }

    private Emitida vender(UUID produto, String total) {
        return emTransaccao(() -> vendas.emitir(vendas.preparar(UUID.randomUUID(), null, List.of(VendasTest.linha(produto, "1", null)), List.of(por(DINHEIRO, total)), quem(autor)), "VND/2027/000007", caixa));
    }

    private void vendaRecusada(CodigoErro codigo, UUID produto, String total) {
        assertThatThrownBy(() -> vender(produto, total)).hasMessage(codigo.name());
    }

    private R importar(int numero, List<Map<String, Object>> iva) {
        return pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(numero, iva)));
    }

    /** Quantos documentos ficaram assinalados. Sem tabela, repete o ficheiro anterior. */
    private int importado(int numero, List<Map<String, Object>> iva) {
        if (iva != null) pacote = emissorDeTaxas.pacote(numero, iva);
        var r = pedir("PUT", "/taxas", admin, Map.of("ficheiro", pacote));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("numero").asInt()).isEqualTo(numero);
        return r.corpo().get("documentosAfectados").asInt();
    }

    private void passaA(String instante) {
        relogio.agora = Instant.parse(instante);
        admin = entrar("admin");
    }

    /** Aqui porque cada teste recebe uma base nova, onde ainda ninguém importou. */
    @Test
    void comOProgramaVemOPacoteZero() {
        var lidas = pedir("GET", "/taxas", admin, null).corpo();
        assertThat(lidas.get("numero").asInt()).isZero();
        assertThat(lidas.get("iva").toString()).isEqualTo("[{\"categoria\":\"ISENTA\",\"taxa\":\"0\",\"desde\":\"2023-01-01\"},"
            + "{\"categoria\":\"NORMAL\",\"taxa\":\"0.16\",\"desde\":\"2023-01-01\"},{\"categoria\":\"REDUZIDA\",\"taxa\":\"0.05\",\"desde\":\"2023-01-01\"}]");
    }

    @Test
    void aMeiaNoiteDeMaputoATaxaMudaSemEditarOProdutoEOsDocumentosAntigosFicam() {
        var queijo = produto("NORMAL");
        importado(1, tabela("2027-01-31", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-02-01", null)));

        passaA("2027-01-31T21:59:59.999Z");
        assertThat(taxaDe(queijo)).isEqualTo("0.16");
        assertThat(produtos.obter(Set.of(queijo)).get(queijo).taxaIva()).isEqualByComparingTo("0.16");
        assertThat(emTransaccao(() -> produtos.trancar(Set.of(queijo)).get(queijo).taxaIva())).isEqualByComparingTo("0.16");
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> emitir(facturaDe(queijo, "0.17")));
        var antiga = emitida(facturaDe(queijo, "0.16"));
        var vendaAntiga = vender(queijo, "116.00");
        vendaRecusada(PAGAMENTOS_NAO_BATEM_TOTAL, queijo, "117.00");
        var antes = List.of(lida(antiga.texto("id")), lida(vendaAntiga.fatura()));

        passaA("2027-01-31T22:00:00Z");
        assertThat(taxaDe(queijo)).isEqualTo("0.17");
        assertThat(produtos.pesquisar("Queijo", 10)).allSatisfy(p -> assertThat(p.taxaIva()).isEqualByComparingTo("0.17"));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> emitir(facturaDe(queijo, "0.16")));
        assertThat(emitida(facturaDe(queijo, "0.17")).texto("total")).isEqualTo("117.00");
        vendaRecusada(PAGAMENTOS_NAO_BATEM_TOTAL, queijo, "116.00");
        var nova = lida(vender(queijo, "117.00").fatura());
        assertThat(nova.get("linhas").get(0).get("taxaIva").asString()).isEqualTo("0.17");

        // A nota corrige a factura com a taxa dela, já fora de vigor, e não impede os pacotes seguintes.
        var nota = creditada(nota(antiga.texto("id"), "dataEmissao", relogio.agora));
        assertThat(nota.texto("ivaTotal")).isEqualTo("16.00");
        var semReduzida = tabela("2027-01-31", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-02-01", null));
        semReduzida.set(1, EmissorDeTaxas.linha("REDUZIDA", "0.05", "2023-01-01", "2027-01-20"));
        assertThat(importado(2, semReduzida)).isZero();

        assertThat(List.of(lida(vendaAntiga.fatura()))).isEqualTo(antes.subList(1, 2));
        assertThat(lida(antiga.texto("id")).get("linhas")).isEqualTo(antes.get(0).get("linhas"));
        assertThat(lida(antiga.texto("id")).get("hash")).isEqualTo(antes.get(0).get("hash"));
        var integridade = pedir("GET", "/faturas/integridade", admin, null).corpo();
        assertThat(integridade.get("falhas")).isEmpty();
    }

    private JsonNode lida(Object fatura) {
        return pedir("GET", "/faturas/" + fatura, admin, null).corpo();
    }

    @Test
    void semTaxaNesseDiaOProdutoApareceMasNaoSeVende() {
        var tabela = tabela(null);
        tabela.set(1, EmissorDeTaxas.linha("REDUZIDA", "0.05", "2023-01-01", "2027-01-14"));
        importado(1, tabela);
        var consulta = produto("REDUZIDA");
        var lido = pedir("GET", "/produtos/" + consulta, admin, null);
        assertThat(lido.corpo().has("taxaIva")).isFalse();
        assertThat(lido.texto("categoriaIva")).isEqualTo("REDUZIDA");
        assertThat(pedir("GET", "/produtos?pesquisa=Queijo", admin, null).corpo().get("itens")).containsExactly(lido.corpo());
        assertThat(produtos.pesquisar("Queijo", 10)).singleElement().satisfies(p -> assertThat(p.taxaIva()).isNull());
        vendaRecusada(TAXA_IVA_SEM_VIGENCIA, consulta, "105.00");
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> emitir(facturaDe(consulta, "0.05")));
    }

    /** A mesma situação em que a versão anterior recusava qualquer pacote: já se facturou no primeiro dia da taxa nova. */
    @Test
    void umPacoteTardioEntraEOsDocumentosFicamAssinaladosSemMudarem() {
        var queijo = produto("NORMAL");
        emitida(facturaEm("2027-01-14T21:59:59.999Z", "0.16")); // ainda dia 14 em Maputo
        var factura = emitida(facturaEm("2027-01-14T22:00:00Z", "0.16"));
        assertThat(afectados().get("total").asInt()).isZero();
        assertThat(pedirBytes("/faturas/" + factura.texto("id") + "/pdf", admin).estado()).isEqualTo(200);
        var antes = tudoOQueSeEmitiu();

        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)))).isEqualTo(1);

        assertThat(afectados()).isEqualTo(JsonMapper.shared().valueToTree(Map.of("total", 1, "itens", List.of(Map.of("id", factura.texto("id"), "tipo", "FATURA",
            "numero", factura.texto("numero"), "dataEmissao", "2027-01-14T22:00:00Z", "taxas", List.of(Map.of("usada", "0.16", "emVigor", "0.17")))))));
        assertThat(tudoOQueSeEmitiu()).isEqualTo(antes);
        // A segunda entrega leva «2.ª via», e só sai se o ficheiro guardado ainda bater com o SHA-256, que é o de antes.
        assertThat(pedirBytes("/faturas/" + factura.texto("id") + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(taxaDe(queijo)).isEqualTo("0.17");
        assertThat(bd.fetchSingle("SELECT depois::text FROM registo_auditoria WHERE entidade = 'pacote_taxas' AND entidade_id = '1'").get(0, String.class))
            .contains("\"documentosAfectados\": 1").contains("\"numero\": 1");
        // Também conta ao repetir o mesmo pacote e nos seguintes, e o que se emite depois já vai certo.
        emitida(facturaDe(queijo, "0.17"));
        assertThat(importado(1, null)).isEqualTo(1);
        assertThat(importado(2, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", "2027-12-31")))).isEqualTo(1);
    }

    @Test
    void oSinalDesapareceSeOutroPacoteCorrigirAVigencia() {
        emitida(facturaDe(produto("NORMAL"), "0.16"));
        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-02-01", null)))).isEqualTo(1);
        assertThat(afectados().get("itens").get(0).get("taxas").toString()).as("nesse dia não vigora nenhuma").isEqualTo("[{\"usada\":\"0.16\"}]");
        assertThat(importado(2, tabela("2027-01-31", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-02-01", null)))).isZero();
        assertThat(afectados().toString()).isEqualTo("{\"itens\":[],\"total\":0}");
    }

    /** A mesma taxa, partida em duas linhas, continua a valer nesse dia. */
    @Test
    void umaTaxaQueContinuaNoutraLinhaNaoAssinalaNada() {
        emitida(facturaDe(produto("NORMAL"), "0.16"));
        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.16", "2027-01-15", null)))).isZero();
    }

    @Test
    void contamFacturasVendasENotasDeDebitoMasNaoAsNotasDeCredito() {
        var antiga = emitida(facturaEm("2027-01-14T10:00:00Z", "0.16"));
        creditada(nota(antiga.texto("id")));
        var mista = emitida(fatura("linhas", List.of(linha(), linha("taxaIva", "0.05"), isenta(), linha())));
        var debito = debitada(debito());
        var venda = vender(produto("ISENTA"), "100.00");
        var iva = tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null));
        iva.set(0, EmissorDeTaxas.linha("ISENTA", "0", "2023-01-01", "2027-01-14"));
        // Os 5% já foram de duas categorias: não se adivinha qual delas era.
        iva.set(1, EmissorDeTaxas.linha("REDUZIDA", "0.05", "2023-01-01", "2027-01-14"));
        iva.add(EmissorDeTaxas.linha("REDUZIDA", "0.06", "2027-01-15", null));
        iva.add(EmissorDeTaxas.linha("NORMAL", "0.05", "2000-01-01", "2000-12-31"));

        assertThat(importado(1, iva)).isEqualTo(3);

        var linhas = afectados().get("itens").valueStream().collect(Collectors.toMap(d -> d.get("id").asString(), d -> d.get("tipo").asString() + " " + d.get("numero").asString() + " " + d.get("taxas")));
        assertThat(linhas).isEqualTo(Map.of(
            mista.texto("id"), "FATURA " + mista.texto("numero") + " [{\"usada\":\"0.16\",\"emVigor\":\"0.17\"},{\"usada\":\"0.05\"},{\"usada\":\"0\"}]",
            debito.texto("id"), "NOTA_DEBITO " + debito.texto("numero") + " [{\"usada\":\"0.16\",\"emVigor\":\"0.17\"}]",
            venda.fatura().toString(), "FATURA_RECIBO " + lida(venda.fatura()).get("numero").asString() + " [{\"usada\":\"0\"}]"));
    }

    @Test
    void aListaTemPaginasEContaTudo() {
        for (int i = 0; i < 51; i++) emitida(facturaEm(INICIO.plusSeconds(i).toString(), "0.16"));
        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)))).isEqualTo(51);
        var primeira = afectados();
        var segunda = pedir("GET", "/taxas/documentos-afectados?pagina=1", admin, null).corpo();
        assertThat(primeira.get("itens").size()).isEqualTo(50);
        assertThat(primeira.get("itens").get(0).get("dataEmissao").asString()).isEqualTo(INICIO.toString());
        assertThat(segunda.get("itens").size()).isEqualTo(1);
        assertThat(segunda.get("itens").get(0).get("dataEmissao").asString()).isEqualTo(INICIO.plusSeconds(50).toString());
        assertThat(segunda.get("total").asInt()).isEqualTo(51);
        assertThat(pedir("GET", "/taxas/documentos-afectados?pagina=-1", admin, null).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    @Test
    void emLeituraImportaSeEConsultaSe() {
        emitida(facturaDe(produto("NORMAL"), "0.16"));
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)))).isEqualTo(1);
        assertThat(afectados().get("total").asInt()).isEqualTo(1);
        assertThat(pedir("GET", "/taxas/documentos-afectados", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
    }

    /** Os documentos ficam, e as permissões da Faturação não: por isso a consulta não depende delas. */
    @Test
    void comAFaturacaoDesligadaAindaSeVeemOsAfectados() {
        emitida(facturaDe(produto("NORMAL"), "0.16"));
        var ligacoes = List.of("/modulos/VENDAS_POS/ligacao", "/modulos/FATURACAO/ligacao");
        for (var m : ligacoes) assertThat(pedir("DELETE", m, admin, null).estado()).as(m).isEqualTo(204);
        assertThat(pedir("GET", "/faturas", admin, null).codigo()).isEqualTo(MODULO_DESLIGADO);
        assertThat(importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)))).isEqualTo(1);
        assertThat(pedir("GET", "/taxas/documentos-afectados", entrarComo("OPERADOR"), null).corpo().get("total").asInt()).isEqualTo(1);
        for (var m : ligacoes.reversed()) assertThat(pedir("PUT", m, admin, null).estado()).as(m).isEqualTo(204);
    }

    private Map<String, Object> facturaEm(String data, String taxa) {
        return fatura("dataEmissao", data, "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100", "taxaIva", taxa)));
    }

    private JsonNode afectados() {
        var r = pedir("GET", "/taxas/documentos-afectados", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r.corpo();
    }

    /** As linhas da base, com todas as colunas. */
    private List<String> tudoOQueSeEmitiu() {
        return Stream.of("fatura", "fatura_linha", "fatura_pdf", "lancamento", "partida", "serie_documento")
            .flatMap(t -> bd.fetch("SELECT t::text FROM " + t + " t ORDER BY 1").getValues(0, String.class).stream()).toList();
    }

    /** A venda já leu a taxa e ainda não acabou: o pacote espera por ela, e depois vê-a. */
    @Test
    void umPacoteEsperaPelaEmissaoEmCurso() throws Exception {
        var queijo = produto("NORMAL");
        try (var fio = Executors.newSingleThreadExecutor()) {
            var pacote = emTransaccao(() -> {
                vendas.emitir(vendas.preparar(UUID.randomUUID(), null, List.of(VendasTest.linha(queijo, "1", null)), List.of(por(DINHEIRO, "116.00")), quem(autor)), "VND", caixa);
                return aEspera(fio.submit(() -> importar(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)))), 1);
            });
            assertThat(pacote.get().estado()).isEqualTo(200);
            assertThat(pacote.get().corpo().get("documentosAfectados").asInt()).isEqualTo(1);
        }
        assertThat(taxaDe(queijo)).isEqualTo("0.17");
        assertThat(afectados().get("total").asInt()).isEqualTo(1);
    }

    /** Ao contrário: a factura e a venda esperam pelo pacote, e já usam a taxa dele. */
    @Test
    void asEmissoesEsperamPeloPacoteEmCurso() throws Exception {
        var queijo = produto("NORMAL");
        try (var fios = Executors.newFixedThreadPool(2)) {
            var feitas = emTransaccao(() -> {
                taxas.importar(emissorDeTaxas.pacote(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null))));
                var factura = fios.submit(() -> (Object) emitir(facturaDe(queijo, "0.16")).codigo());
                var venda = fios.submit(() -> (Object) vender(queijo, "117.00").total().intValueExact());
                aEspera(factura, 2);
                aEspera(venda, 2);
                return List.of(factura, venda);
            });
            assertThat(feitas.get(0).get()).isEqualTo(TAXA_IVA_SEM_VIGENCIA);
            assertThat(feitas.get(1).get()).isEqualTo(117);
        }
        assertThat(contar("fatura")).isEqualTo(1);
        assertThat(afectados().get("total").asInt()).as("o que se emitiu durante a importação leva a taxa nova").isZero();
    }

    /** Espera que {@code quantos} pedidos estejam parados por esta transacção. */
    private <T> Future<T> aEspera(Future<T> pedido, int quantos) {
        Supplier<Integer> parados = () -> bd.fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid))"));
        for (int i = 0; i < 500 && !pedido.isDone() && parados.get() < quantos; i++) {
            try { Thread.sleep(20); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
        assertThat(pedido.isDone()).as("não esperou").isFalse();
        return pedido;
    }
}
