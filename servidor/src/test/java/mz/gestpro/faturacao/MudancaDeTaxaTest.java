package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.faturacao.Vendas.Meio.DINHEIRO;
import static mz.gestpro.faturacao.VendasTest.por;
import static mz.gestpro.nucleo.EmissorDeTaxas.tabela;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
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

/** O que um pacote de taxas faz aos documentos. Um pacote não se desfaz, por isso cada teste tem o seu servidor. */
@Import(TaxasDeTeste.class)
@TestPropertySource(properties = "teste.contexto=mudanca-de-taxa")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MudancaDeTaxaTest extends CenarioComDinheiro {
    @Autowired EmissorDeTaxas emissorDeTaxas;
    @Autowired TaxasDeTeste taxas;
    @Autowired Vendas vendas;
    @Autowired Produtos produtos;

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

    private void importado(int numero, List<Map<String, Object>> iva) {
        var r = importar(numero, iva);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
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
        importado(2, semReduzida);

        assertThat(List.of(lida(vendaAntiga.fatura()))).isEqualTo(antes.subList(1, 2));
        assertThat(lida(antiga.texto("id")).get("linhas")).isEqualTo(antes.get(0).get("linhas"));
        assertThat(lida(antiga.texto("id")).get("hash")).isEqualTo(antes.get(0).get("hash"));
        var integridade = pedir("GET", "/faturas/integridade", admin, null).corpo();
        assertThat(integridade.get("falhas")).isEmpty();
    }

    private tools.jackson.databind.JsonNode lida(Object fatura) {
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

    @Test
    void umPacoteNaoDeixaUmaFacturaForaDaVigencia() {
        passaA("2027-01-15T21:59:59.999Z"); // ainda dia 15 em Maputo
        emitida(facturaDe(produto("NORMAL"), "0.16"));
        recusaOPacote(tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)));
        // A mesma taxa, partida em duas linhas, continua a valer nesse dia.
        importado(1, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.16", "2027-01-15", null)));
        importado(2, tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.16", "2027-01-15", "2027-01-15"), EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-16", null)));
    }

    @Test
    void nemUmaNotaDeDebitoNemUmaVenda() {
        debitada(debito());
        recusaOPacote(tabela("2027-01-14", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-15", null)));
        vender(produto("ISENTA"), "100.00");
        var semIsenta = tabela(null);
        semIsenta.set(0, EmissorDeTaxas.linha("ISENTA", "0", "2023-01-01", "2027-01-14"));
        recusaOPacote(semIsenta);
        importado(1, tabela("2027-01-15", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-16", null)));
    }

    private void recusaOPacote(List<Map<String, Object>> iva) {
        var antes = pedir("GET", "/taxas", admin, null).corpo();
        recusa(TAXAS_CONTRA_DOCUMENTOS, () -> importar(1, iva));
        assertThat(pedir("GET", "/taxas", admin, null).corpo()).isEqualTo(antes);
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
            assertThat(pacote.get().codigo()).isEqualTo(TAXAS_CONTRA_DOCUMENTOS);
        }
        assertThat(taxaDe(queijo)).isEqualTo("0.16");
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
