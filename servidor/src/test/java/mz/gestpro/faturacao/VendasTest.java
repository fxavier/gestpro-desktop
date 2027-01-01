package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.faturacao.Vendas.Meio.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.faturacao.Vendas.Emitida;
import mz.gestpro.faturacao.Vendas.Linha;
import mz.gestpro.faturacao.Vendas.LinhaACreditar;
import mz.gestpro.faturacao.Vendas.Pagamento;
import mz.gestpro.nucleo.Clientes;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;

/** O que o POS vai pedir. As vendas são as da bancada do gespro, com os mesmos preços. */
class VendasTest extends CenarioComDinheiro {
    @Autowired Vendas vendas;

    UUID produto(String preco, String taxa) {
        var r = pedir("POST", "/produtos", admin, Map.of("sku", unico(), "nome", "Queijo", "unidadeMedida", "UN", "precoVenda", preco, "categoriaIva", categoriaIva(taxa)));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return UUID.fromString(r.texto("id"));
    }

    static Linha linha(UUID produto, String quantidade, String desconto) {
        return new Linha(produto, d(quantidade), desconto == null ? null : d(desconto));
    }

    static Pagamento por(Vendas.Meio meio, String valor) {
        return new Pagamento(meio, d(valor));
    }

    Emitida vender(UUID id, UUID cliente, List<Linha> linhas, UUID sessao, Pagamento... pagamentos) {
        return emTransaccao(() -> vendas.emitir(vendas.preparar(id, cliente, linhas, List.of(pagamentos), quem(autor)), "VND/2027/000007", sessao));
    }

    Emitida vender(List<Linha> linhas, Pagamento... pagamentos) {
        return vender(UUID.randomUUID(), null, linhas, caixa, pagamentos);
    }

    @Test
    void facturaReciboPagaPorDoisMeiosComDescontoELinhaIsenta() throws Exception {
        var queijo = produto("33.33", "0.16");
        var e = vender(List.of(linha(queijo, "3", "10"), linha(produto("250", "0"), "1", null)), por(CARTAO, "200.00"), por(DINHEIRO, "154.39"));
        assertThat(e.numero()).matches("FR/2027/[0-9]{6}");
        assertThat(e.total()).isEqualByComparingTo("354.39");
        var f = pedir("GET", "/faturas/" + e.fatura(), admin, null).corpo();
        assertThat(campos(f, "tipo", "emAberto", "vencida", "total", "clienteNome", "clienteNuit", "dataVencimento")).containsExactly("FATURA_RECIBO", "0.00", "false", "354.39", "Consumidor Final", "999999999", INICIO.toString());
        assertThat(f.get("linhas").valueStream().map(l -> String.join(" ", campos(l, "descricao", "quantidade", "precoUnitario", "desconto", "subtotal", "iva", "total")) + " " + campos(l, "motivoIsencao")).toList())
            .containsExactly("Queijo 3.0000 33.33 10.00 89.99 14.40 104.39 [null]", "Queijo 1.0000 250.00 0.00 250.00 0.00 250.00 [Isento de IVA nos termos do Código do IVA.]");
        assertThat(lancamento(f.get("lancamento").asString())).containsExactly("VD VENDA Fatura Venda POS " + e.numero(), "121 DEBITO 200.00", "111 DEBITO 154.39", "711 CREDITO 339.99", "44331 CREDITO 14.40");
        assertThat(movimentosDeCaixa(caixa)).containsExactly("VENDA 154.39 Venda VND/2027/000007 Fatura");
        try (var pdf = Loader.loadPDF(pedirBytes("/faturas/" + e.fatura() + "/pdf", admin).corpo())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Factura-Recibo", e.numero(), "Consumidor Final", "Recebido");
        }
    }

    @Test
    void comParteACreditoSaiUmaFacturaComPrazoEOEmAberto() {
        var e = vender(UUID.randomUUID(), UUID.fromString(cliente), List.of(linha(produto("500", "0.16"), "2", null)), caixa, por(CREDITO, "1000.00"), por(DINHEIRO, "160.00"));
        assertThat(e.numero()).startsWith("FAT/2027/");
        var f = pedir("GET", "/faturas/" + e.fatura(), admin, null).corpo();
        assertThat(campos(f, "tipo", "emAberto", "dataVencimento", "cliente")).containsExactly("FATURA", "1000.00", INICIO.plusSeconds(30 * 86_400).toString(), cliente);
        assertThat(lancamento(f.get("lancamento").asString())).containsExactly("VD VENDA Fatura Venda POS " + e.numero(), "411 DEBITO 1000.00", "111 DEBITO 160.00", "711 CREDITO 1000.00", "44331 CREDITO 160.00");
        recebido(e.fatura().toString(), recebimento("1000"));
        assertThat(emAberto(e.fatura())).isEqualTo("0.00");
    }

    /** Meio cêntimo para cima, e o IVA sobre o subtotal já arredondado. */
    @Test
    void arredondaComoOGespro() {
        assertThat(vender(List.of(linha(produto("10.01", "0.16"), "1.5", null)), por(DINHEIRO, "17.42")).total()).isEqualByComparingTo("17.42");
        assertThat(vender(List.of(linha(produto("500", "0.16"), "1", "0.01")), por(MPESA, "579.94")).total()).isEqualByComparingTo("579.94");
        // 0,155 sobe para 0,16: sobre ele o IVA é 0,03, e sobre o valor por arredondar seria 0,02.
        assertThat(vender(List.of(linha(produto("0.31", "0.16"), "0.5", null)), por(DINHEIRO, "0.19")).total()).isEqualByComparingTo("0.19");
    }

    private void recusada(CodigoErro codigo, Runnable venda) {
        var antes = retrato();
        assertThatThrownBy(venda::run).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(codigo));
        assertThat(retrato()).as("%s", codigo).isEqualTo(antes);
    }

    @Test
    void cadaRecusaTemOSeuCodigoENaoDeixaRasto() {
        var p = produto("100", "0.16");
        var uma = List.of(linha(p, "1", null));
        var certo = por(DINHEIRO, "116.00");
        var feita = vender(uma, certo);
        recusada(FATURA_JA_EMITIDA, () -> vender(feita.fatura(), null, uma, caixa, certo));
        recusada(PAGAMENTOS_NAO_BATEM_TOTAL, () -> vender(uma, por(DINHEIRO, "115.99")));
        recusada(PAGAMENTOS_NAO_BATEM_TOTAL, () -> vender(uma, por(DINHEIRO, "116.01")));
        recusada(CLIENTE_OBRIGATORIO, () -> vender(uma, por(CREDITO, "116.00")));
        recusada(CLIENTE_TECNICO, () -> vender(UUID.randomUUID(), Clientes.CONSUMIDOR_FINAL, uma, caixa, por(CREDITO, "116.00")));
        recusada(NAO_ENCONTRADO, () -> vender(UUID.randomUUID(), UUID.randomUUID(), uma, caixa, certo));
        recusada(NAO_ENCONTRADO, () -> vender(List.of(linha(UUID.randomUUID(), "1", null)), certo));
        recusada(SESSAO_CAIXA_FECHADA, () -> vender(UUID.randomUUID(), null, uma, null, certo));
        var fechada = abrirCaixa("0");
        fecharCaixa(fechada);
        recusada(SESSAO_CAIXA_FECHADA, () -> vender(UUID.randomUUID(), null, uma, fechada, certo));
        for (var linhas : List.of(List.<Linha>of(), List.of(linha(p, "0", null)), List.of(linha(p, "-1", null)), List.of(linha(p, "1.00001", null)), List.of(linha(p, "1", "-1")), List.of(linha(p, "1", "100.01")),
            List.of(linha(p, "1", "100"))))
            recusada(PEDIDO_INVALIDO, () -> vender(linhas, certo));
        recusada(PEDIDO_INVALIDO, () -> vender(uma));
        recusada(PEDIDO_INVALIDO, () -> vender(uma, por(DINHEIRO, "116.00"), por(CARTAO, "0")));
        recusada(PEDIDO_INVALIDO, () -> vender(uma, por(DINHEIRO, "116.001")));
        var caro = produto("999999999999.99", "0.16"); // antes: criá-lo fica na auditoria
        recusada(VALOR_DEMASIADO_GRANDE, () -> vender(List.of(linha(caro, "9", null)), certo));

        assertThat(pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null).estado()).isEqualTo(204);
        recusada(CLIENTE_NAO_ATIVO, () -> vender(UUID.randomUUID(), UUID.fromString(cliente), uma, caixa, por(CREDITO, "116.00")));
        assertThat(pedir("DELETE", "/produtos/" + p + "/activacao", admin, null).estado()).isEqualTo(204);
        recusada(PRODUTO_INACTIVO, () -> vender(uma, certo));
        assertThatThrownBy(() -> vendas.preparar(UUID.randomUUID(), null, uma, List.of(certo), quem(autor))).as("sem transacção não há tranca").isInstanceOf(IllegalTransactionStateException.class);
    }

    /** A venda a crédito já leu o cliente activo e ainda não terminou: desactivá-lo espera, e depois já vê a dívida. */
    @Test
    void desactivarOClienteEsperaPelaVendaACreditoEmCurso() throws Exception {
        var linhas = List.of(linha(produto("100", "0.16"), "1", null));
        try (var fio = Executors.newSingleThreadExecutor()) {
            var aMeio = new AtomicReference<Future<R>>();
            emTransaccao(() -> {
                vendas.emitir(vendas.preparar(UUID.randomUUID(), UUID.fromString(cliente), linhas, List.of(por(CREDITO, "116.00")), quem(autor)), "VND", null);
                aMeio.set(fio.submit(() -> pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null)));
                for (int i = 0; i < 500 && !aMeio.get().isDone() && bd.fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid))")) == 0; i++) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                }
                assertThat(aMeio.get().isDone()).as("desactivou a meio da venda").isFalse();
                return null;
            });
            assertThat(aMeio.get().get().codigo()).isEqualTo(CLIENTE_COM_DIVIDA);
        }
        for (int i = 0; i < 10; i++) {
            var outro = criarCliente();
            var r = aoMesmoTempo(2, n -> n == 0 ? emitir(fatura("cliente", outro)) : pedir("DELETE", "/clientes/" + outro + "/activacao", admin, null));
            assertThat(r.get(0).estado() == 201 && r.get(1).estado() == 204).as("facturado e desactivado").isFalse();
            assertThat(r.stream().map(R::codigo).filter(c -> c != null)).hasSize(1).containsAnyOf(CLIENTE_NAO_ATIVO, CLIENTE_COM_DIVIDA);
        }
    }

    @Test
    void umaFalhaNaGavetaDesfazODocumentoONumeroEOLancamento() {
        var linhas = List.of(linha(produto("100", "0.16"), "1", null));
        vender(linhas, por(DINHEIRO, "116.00"));
        var antes = retrato();
        gaveta.avariar(true);
        assertThatThrownBy(() -> vender(linhas, por(DINHEIRO, "116.00"))).hasMessage("A gaveta avariou");
        assertThat(retrato()).isEqualTo(antes);
        gaveta.avariar(false);
        int ultimo = Integer.parseInt(vender(linhas, por(DINHEIRO, "116.00")).numero().substring(8));
        assertThat(Integer.parseInt(vender(linhas, por(CARTAO, "116.00")).numero().substring(8))).isEqualTo(ultimo + 1);
    }

    @Test
    void vendasENotasAoMesmoTempoComFalhasNaoDeixamBuracosEmNenhumaSerie() throws Exception {
        var linhas = List.of(linha(produto("100", "0.16"), "1", null));
        var ultimaVenda = vender(linhas, por(DINHEIRO, "116.00"));
        var ultimaNota = creditada(nota(faturaDe116())).texto("numero");
        var ultimoDebito = debitada(debito()).texto("numero");
        // Seis de cada: uma em três avaria já com número e lançamento.
        var numeros = aoMesmoTempo(24, i -> {
            var falha = i % 3 == 2;
            return switch (i % 4) {
                case 0, 1 -> tentar(falha, () -> vender(linhas, por(DINHEIRO, "116.00")).numero());
                case 2 -> tentar(falha, () -> creditada(nota(faturaDe116())).texto("numero"));
                default -> tentar(falha, () -> debitada(debito()).texto("numero"));
            };
        });
        for (var ultimo : List.of(ultimaVenda.numero(), ultimaNota, ultimoDebito)) {
            var serie = numeros.stream().filter(Objects::nonNull).filter(n -> n.startsWith(ultimo.substring(0, 3))).sorted().toList();
            int primeiro = Integer.parseInt(ultimo.substring(8)) + 1;
            assertThat(serie).isNotEmpty().isEqualTo(IntStream.range(primeiro, primeiro + serie.size()).mapToObj(n -> ultimo.substring(0, 8) + "%06d".formatted(n)).toList());
        }
    }

    /** As que falham emitem dentro de uma transacção que se desfaz no fim: gastaram o número e têm de o devolver. */
    private String tentar(boolean falha, java.util.function.Supplier<String> emissao) {
        if (!falha) return emissao.get();
        var produto = produto("100", "0.16");
        assertThatThrownBy(() -> emTransaccao(() -> {
            vendas.emitir(vendas.preparar(UUID.randomUUID(), null, List.of(linha(produto, "1", null)), List.of(por(DINHEIRO, "116.00")), quem(autor)), "VND/2027/000009", caixa);
            throw new IllegalStateException("avaria");
        })).hasMessage("avaria");
        return null;
    }

    private Emitida anular(UUID nota, UUID fatura, List<LinhaACreditar> linhas, UUID sessao, Pagamento... devolucao) {
        return emTransaccao(() -> vendas.creditar(vendas.prepararCredito(nota, fatura, linhas, "Artigo com defeito", quem(autor)), "VND/2027/000007", List.of(devolucao), sessao));
    }

    @Test
    void anularUmaVendaPagaDevolveTudoPelosMeiosIndicados() {
        var artigo = produto("1000", "0.16");
        var e = vender(List.of(linha(artigo, "1", null)), por(DINHEIRO, "300.00"), por(MPESA, "860.00"));
        var preparado = emTransaccao(() -> vendas.prepararCredito(UUID.randomUUID(), e.fatura(), List.of(), "Artigo com defeito", quem(autor)));
        assertThat(List.of(preparado.total(), preparado.aDevolver())).allSatisfy(v -> assertThat(v).isEqualByComparingTo("1160"));
        assertThat(preparado.linhas()).containsExactly(new Linha(artigo, d("1.0000"), null));

        var nota = anular(UUID.randomUUID(), e.fatura(), List.of(), caixa, por(DINHEIRO, "300.00"), por(MPESA, "860.00"));
        var n = pedir("GET", "/notas-credito/" + nota.fatura(), admin, null).corpo();
        assertThat(campos(n, "estado", "total", "faturaNumero", "numero")).containsExactly("LIQUIDADA", "1160.00", e.numero(), nota.numero());
        assertThat(n.get("liquidacoes").valueStream().map(l -> String.join(" ", campos(l, "forma", "valor", "meio"))).toList()).containsExactlyInAnyOrder("DEVOLUCAO 300.00 DINHEIRO", "DEVOLUCAO 860.00 MPESA");
        assertThat(lancamentosDe(nota.fatura()).stream().map(this::lancamento).toList()).containsExactly(
            List.of("VD VENDA NotaCredito Nota de crédito " + nota.numero(), "711 DEBITO 1000.00", "411 CREDITO 1160.00", "44331 DEBITO 160.00"),
            List.of("CX PAGAMENTO NotaCredito Devolução da nota de crédito " + nota.numero() + " (anulação de " + e.numero() + ")", "411 DEBITO 1160.00", "111 CREDITO 300.00", "121 CREDITO 860.00"));
        assertThat(movimentosDeCaixa(caixa)).containsExactly("VENDA 300.00 Venda VND/2027/000007 Fatura", "DEVOLUCAO 300.00 Anulação da venda VND/2027/000007 (NC " + nota.numero() + ") NotaCredito");
        recusada(NC_EXCEDE_FATURA, () -> anular(UUID.randomUUID(), e.fatura(), List.of(), caixa));
    }

    @Test
    void anularUmaVendaPartidaAbateADividaESoDevolveOQueSeRecebeu() {
        var e = vender(UUID.randomUUID(), UUID.fromString(cliente), List.of(linha(produto("500", "0.16"), "2", null)), caixa, por(CREDITO, "1000.00"), por(DINHEIRO, "160.00"));
        var nota = UUID.randomUUID();
        recusada(PAGAMENTOS_NAO_BATEM_TOTAL, () -> anular(nota, e.fatura(), List.of(), caixa, por(DINHEIRO, "1160.00")));
        recusada(PAGAMENTOS_NAO_BATEM_TOTAL, () -> anular(nota, e.fatura(), List.of(), caixa));
        recusada(PEDIDO_INVALIDO, () -> anular(nota, e.fatura(), List.of(), caixa, por(CREDITO, "160.00")));
        recusada(SESSAO_CAIXA_FECHADA, () -> anular(nota, e.fatura(), List.of(), null, por(DINHEIRO, "160.00")));
        var pobre = abrirCaixa("159.99");
        recusada(SALDO_DE_CAIXA_INSUFICIENTE, () -> anular(nota, e.fatura(), List.of(), pobre, por(DINHEIRO, "160.00")));
        voltarAoCaixa(caixa);
        anular(nota, e.fatura(), List.of(), caixa, por(DINHEIRO, "160.00"));
        assertThat(emAberto(e.fatura())).isEqualTo("0.00");
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("1000.00");
        recusada(OPERACAO_JA_REGISTADA, () -> anular(nota, e.fatura(), List.of(), caixa));
    }

    @Test
    void anularUmaVendaTodaACreditoNaoMexeEmDinheiroEUmaDevolucaoParcialDizQueOE() {
        var artigo = produto("500", "0.16");
        var aCredito = vender(UUID.randomUUID(), UUID.fromString(cliente), List.of(linha(artigo, "2", null)), null, por(CREDITO, "1160.00"));
        var nota = anular(UUID.randomUUID(), aCredito.fatura(), List.of(), null);
        assertThat(lancamentosDe(nota.fatura())).hasSize(1);
        assertThat(emAberto(aCredito.fatura())).isEqualTo("0.00");

        var paga = vender(List.of(linha(artigo, "2", null)), por(CARTAO, "1160.00"));
        var parte = anular(UUID.randomUUID(), paga.fatura(), List.of(new LinhaACreditar(0, d("0.5"))), null, por(CARTAO, "290.00"));
        assertThat(parte.total()).isEqualByComparingTo("290");
        assertThat(lancamento(lancamentosDe(parte.fatura()).getLast())).containsExactly("BN PAGAMENTO NotaCredito Devolução da nota de crédito " + parte.numero(), "411 DEBITO 290.00", "121 CREDITO 290.00");
        var resto = anular(UUID.randomUUID(), paga.fatura(), List.of(), null, por(CARTAO, "870.00"));
        assertThat(resto.total()).isEqualByComparingTo("870");
        recusada(NC_EXCEDE_FATURA, () -> anular(UUID.randomUUID(), paga.fatura(), List.of(new LinhaACreditar(0, d("0.0001"))), null));
    }

    /** Escritos à mão a partir da referência gravada: os documentos do POS e as notas têm o mesmo primeiro hash que no gespro. */
    @Test
    void oPrimeiroHashDaFacturaReciboEDaNotaEODoGespro() {
        var queijo = new LinhaDeFatura(null, "Queijo", d("3.0000"), d("33.33"), d("10.00"), d("0.160000"), null, d("89.99"), d("14.40"), d("104.39"));
        var livro = new LinhaDeFatura(null, "Livro «escolar»", d("1.0000"), d("250.00"), d("0.00"), d("0.000000"), "Isento de IVA nos termos do Código do IVA.", d("250.00"), d("0.00"), d("250.00"));
        var linhas = List.of(queijo, livro);
        BigDecimal subtotal = d("339.99"), iva = d("14.40"), total = d("354.39");
        assertThat(HashDaFatura.calcular(HashDaFatura.serializar("FATURA_RECIBO", "FR/2026/000002", em("2026-04-01T07:25:00Z"), "400123456", "999999999", subtotal, iva, total, linhas),
            "e0e459bdff51e6d891da62fcd68a49a1e257892efa06d8066cd83b84b12af5f1")).isEqualTo("9a0cef51c1e7a19785c20272786fe7855ac1e5b54f9b51c7865d9b33f77ffff5");

        var nota = mz.gestprobd.Tables.NOTA_CREDITO.newRecord();
        nota.setNumero("NC/2026/000005");
        nota.setDataEmissao(em("2026-04-03T06:50:00Z"));
        nota.setEmitenteNuit("400123456");
        nota.setClienteNuit("999999999");
        nota.setSubtotal(subtotal);
        nota.setIvaTotal(iva);
        nota.setTotal(total);
        nota.setFaturaNumero("FR/2026/000002");
        nota.setMotivo("Artigo com defeito");
        var registos = IntStream.range(0, 2).mapToObj(i -> linhas.get(i).em(mz.gestprobd.Tables.NOTA_CREDITO_LINHA.newRecord(), i)).toList();
        assertThat(HashDaFatura.calcular(new Documento<>(nota, registos).serializacao(), "e6d02cdd2df6a6785f87e7f15ce5fc5b5f85bec94981024256a2d53a21a71fb4"))
            .isEqualTo("2856077918112611deb808427d66eb3d1e33434419a01665ee5c4c3c3d840e1b");
    }
}
