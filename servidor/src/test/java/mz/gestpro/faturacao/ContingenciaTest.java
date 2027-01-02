package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Facturas passadas em papel numa paragem. Provisório até à resposta à questão C7. */
@TestPropertySource(properties = "teste.contexto=contingencia") // muda taxas, relógio e Licença
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ContingenciaTest extends CenarioComDinheiro {
    @Autowired EmissorDeTaxas emissorDeTaxas;

    @Autowired OperacoesDeFaturacao operacoes;

    /** 4855,00 a 16% e 750,00 isentos: 6381,80. */
    private Map<String, Object> papel(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "numero", "A/" + unico(), "cliente", cliente, "dataEmissao", "2027-01-10", "dataVencimento", "2027-02-09",
            "total", "6381.80", "linhas", List.of(linha(), isenta())), mudancas);
    }

    private static List<Object> umaDe(String preco, String taxa) {
        return List.of(taxa.equals("0") ? isentaDe(preco) : linha("quantidade", "1", "precoUnitario", preco, "taxaIva", taxa));
    }

    private static Map<String, Object> isentaDe(String preco) {
        return com(isenta(), "quantidade", "1", "precoUnitario", preco);
    }

    private R registar(Map<String, Object> papel) {
        return pedir("POST", "/faturas/contingencia", admin, papel);
    }

    private R registada(Map<String, Object> papel) {
        var r = registar(papel);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    private JsonNode lida(Object id) {
        return pedir("GET", "/faturas/" + id, admin, null).corpo();
    }

    private JsonNode ler(String caminho) {
        var r = pedir("GET", caminho, admin, null);
        assertThat(r.estado()).as("%s: %s", caminho, r.corpo()).isEqualTo(200);
        return r.corpo();
    }

    private String registo() {
        return new String(ficheiros.ler("series/registo.json").orElseThrow(), StandardCharsets.UTF_8);
    }

    @Test
    void registaComONumeroEADataDoPapelELancaNoMesDele() {
        var papel = papel("numero", "  a/ 12  b ", "dataEmissao", "2026-12-20", "observacoes", "Faltou a luz");
        var r = registada(papel);
        assertThat(campos(r.corpo(), "id", "numero", "tipo", "contingencia", "dataEmissao", "dataVencimento", "subtotal", "ivaTotal", "total", "emAberto", "observacoes"))
            .containsExactly(papel.get("id").toString(), "A/ 12 B", "FATURA", "true", "2026-12-19T22:00:00Z", "2027-02-08T22:00:00Z", "5605.00", "776.80", "6381.80", "6381.80", "Faltou a luz");
        assertThat(lida(papel.get("id"))).isEqualTo(r.corpo());
        assertThat(lancamento(r.texto("lancamento"))).containsExactly("VD VENDA Fatura Fatura A/ 12 B", "411 DEBITO 6381.80", "711 CREDITO 5605.00", "44331 CREDITO 776.80");
        assertThat(bd.fetchSingle("SELECT periodo FROM lancamento WHERE id = '" + r.texto("lancamento") + "'").get(0)).isEqualTo("2026-12");
        assertThat(ler("/faturas?pesquisa=" + url("A/ 12 B")).get("itens")).singleElement().satisfies(f -> assertThat(f.get("contingencia").asBoolean()).isTrue());
        assertThat(emitida(fatura()).corpo().has("contingencia")).isFalse();
        var auditoria = bd.fetchSingle("SELECT entidade, operacao, autor, antes::text, depois ->> 'numero', depois ->> 'data', depois ->> 'total' FROM registo_auditoria WHERE entidade_id = '" + papel.get("id") + "'");
        assertThat(auditoria.intoList()).containsExactly("fatura", "REGISTAR_CONTINGENCIA", autor, null, "A/ 12 B", "2026-12-20", "6381.80");
    }

    @Test
    void repetirOPedidoDevolveAMesmaEComOutrosDadosRecusa() throws Exception {
        var papel = papel("total", "6381.81");
        var primeira = registada(papel);
        var outroCliente = criarCliente();
        var antes = retrato();
        assertThat(registada(papel).corpo()).isEqualTo(primeira.corpo());
        assertThat(registada(com(papel, "numero", " " + papel.get("numero").toString().toLowerCase())).corpo()).isEqualTo(primeira.corpo());
        for (var outro : List.of(com(papel, "observacoes", "x"), com(papel, "numero", "B/1"), com(papel, "total", "6381.80"), com(papel, "cliente", outroCliente),
            com(papel, "dataEmissao", "2027-01-11"), com(papel, "dataVencimento", "2027-02-10"), com(papel, "linhas", List.of(isenta(), linha()))))
            assertThat(registar(outro).codigo()).as("%s", outro).isEqualTo(FATURA_JA_EMITIDA);
        assertThat(retrato()).isEqualTo(antes);

        // O id de uma não serve para a outra, nem com tudo igual.
        var meiaNoite = em("2027-01-09T22:00:00Z");
        var igual = fatura("id", papel.get("id"), "dataEmissao", meiaNoite, "dataVencimento", em("2027-02-08T22:00:00Z"));
        recusa(FATURA_JA_EMITIDA, () -> emitir(igual));
        var certa = papel();
        registada(certa);
        recusa(FATURA_JA_EMITIDA, () -> emitir(com(igual, "id", certa.get("id"))));
        var nossa = emitida(fatura());
        recusa(FATURA_JA_EMITIDA, () -> registar(papel("id", nossa.texto("id"))));

        var novo = papel();
        assertThat(aoMesmoTempo(8, i -> registada(novo).texto("hash"))).containsOnly(registada(novo).texto("hash"));
    }

    @Test
    void oMesmoPapelNaoSeRegistaDuasVezes() throws Exception {
        var primeira = registada(papel("numero", "A 12/3"));
        for (var numero : List.of("A 12/3", "a 12/3", "  A   12/3 ")) {
            recusa(PAPEL_JA_REGISTADO, () -> registar(papel("numero", numero)));
            assertThat(registar(papel("numero", numero)).corpo().get("detalhes").get("fatura").asString()).isEqualTo(primeira.texto("id"));
        }
        var antes = contar("fatura");
        var dois = aoMesmoTempo(8, i -> registar(papel("numero", "A 13")));
        assertThat(dois.stream().filter(r -> r.estado() == 201)).as("dois Postos com o mesmo papel").hasSize(1);
        assertThat(dois.stream().filter(r -> r.estado() != 201)).extracting(R::codigo).hasSize(7).containsOnly(PAPEL_JA_REGISTADO);
        assertThat(contar("fatura")).isEqualTo(antes + 1);
    }

    @Test
    void oNumeroTemDeSerODeUmPapelENuncaONosso() {
        for (var numero : List.of("", "   ", "SEM NUMERO", "/12", "A;12", "Nº 12", "A\t12", "A\n12", "1234567890123456789012345678901", "FAT/2027/000001", " fat/2027/1 ", "FR/2026/000009", "FAT-7F3K/2027/000001",
                "ENS-FAT/2027/000002", "ens-fr/2027/2", "ENS-FAT-7F3K/2027/000001"))
            recusaOCampo("POST", "/faturas/contingencia", papel("numero", numero), "numero");
        for (var numero : List.of("1", "000123", "ENS-12", "FAT 12", "FAT/2027", "NC/2027/000001", "123456789012345678901234567890")) registada(papel("numero", numero));
    }

    @Test
    void osOutrosCamposSaoOsDoContrato() {
        for (var campo : List.of("id", "numero", "cliente", "dataEmissao", "dataVencimento", "total", "linhas")) recusaOCampo("POST", "/faturas/contingencia", papel(campo, null), campo);
        recusaOCampo("POST", "/faturas/contingencia", papel("total", "1.001"), "total");
        recusaOCampo("POST", "/faturas/contingencia", papel("linhas", List.of()), "linhas");
        for (var data : List.of("2027-01-10T09:00:00Z", "2027-02-30", "10/01/2027", "", 20270110, List.of(2027, 1, 10), "1999-12-31"))
            for (var campo : List.of("dataEmissao", "dataVencimento")) assertThat(registar(papel(campo, data)).codigo()).as("%s %s", campo, data).isEqualTo(PEDIDO_INVALIDO);
        assertThat(registar(papel("serie", "X")).codigo()).isEqualTo(PEDIDO_INVALIDO);
        recusa(VENCIMENTO_ANTERIOR_A_EMISSAO, () -> registar(papel("dataVencimento", "2027-01-09")));
        recusa(MOTIVO_ISENCAO_EM_FALTA, () -> registar(papel("linhas", List.of(linha("taxaIva", "0")))));
        recusa(NAO_ENCONTRADO, () -> registar(papel("cliente", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> registar(papel("linhas", List.of(linha("produto", UUID.randomUUID()), isenta()))));
        // O maior total que se pode escrever cabe na base; as linhas é que não chegam a ele.
        recusa(TOTAL_DIFERENTE_DO_PAPEL, () -> registar(papel("total", "999999999999", "linhas", List.of(linha("quantidade", "9999999999", "precoUnitario", "999999999999")))));
    }

    /** Uma venda a dinheiro em papel, de 116,00. */
    private Map<String, Object> venda(Object... recebimentos) {
        return papel("cliente", Clientes.CONSUMIDOR_FINAL, "dataVencimento", "2027-01-10", "total", "116", "linhas", umaDe("100", "0.16"), "recebimentos", List.of(recebimentos));
    }

    private List<String> recebidos(Object fatura) {
        return ler("/faturas/" + fatura + "/recebimentos").get("itens").valueStream().map(r -> r.get("meio").asString() + " " + r.get("valor").asString()).sorted().toList();
    }

    private void nadaDeve() {
        assertThat(campos(ler("/clientes/" + Clientes.CONSUMIDOR_FINAL + "/conta-corrente"), "emAberto", "vencido", "creditoUtilizado")).containsOnly("0.00");
    }

    @Test
    void umaVendaAoConsumidorFinalEntraComOPagamentoTodo() {
        var saldo = saldoDeCaixa(caixa);
        var dinheiro = registada(com(venda(recebimento("116")), "numero", "A 1"));
        assertThat(campos(dinheiro.corpo(), "clienteNome", "tipo", "contingencia", "total", "emAberto", "vencida")).containsExactly("Consumidor Final", "FATURA", "true", "116.00", "0.00", "false");
        assertThat(dinheiro.corpo().has("avisoDeCredito")).isFalse();
        var movel = registada(venda(porBanco("116", "MPESA", carteira)));
        var misto = registada(venda(porBanco("16", "EMOLA", carteira), recebimento("60"), porBanco("40", "TRANSFERENCIA", banco)));
        assertThat(recebidos(movel.texto("id"))).containsExactly("MPESA 116.00");
        assertThat(recebidos(misto.texto("id"))).containsExactly("DINHEIRO 60.00", "EMOLA 16.00", "TRANSFERENCIA 40.00");
        assertThat(saldoDeCaixa(caixa)).as("entra na gaveta de hoje").isEqualByComparingTo(saldo.add(d("176")));
        nadaDeve();

        // A factura leva a data do papel, e o dinheiro a de hoje.
        assertThat(lancamento(dinheiro.texto("lancamento"))).containsExactly("VD VENDA Fatura Fatura A 1", "411 DEBITO 116.00", "711 CREDITO 100.00", "44331 CREDITO 16.00");
        var recebimento = ler("/faturas/" + dinheiro.texto("id") + "/recebimentos").get("itens").get(0);
        assertThat(lancamento(recebimento.get("lancamento").asString())).containsExactly("CX PAGAMENTO Recebimento Recebimento da factura A 1", "111 DEBITO 116.00", "411 CREDITO 116.00");
        assertThat(bd.fetch("SELECT (data AT TIME ZONE 'Africa/Maputo')::date::text FROM lancamento WHERE id IN ('" + dinheiro.texto("lancamento") + "', '" + recebimento.get("lancamento").asString() + "') ORDER BY data").getValues(0, String.class))
            .containsExactly("2027-01-10", "2027-01-15");
    }

    @Test
    void aGavetaAbreSeEntrouNumerario() {
        var misto = venda(porBanco("16", "MPESA", carteira), recebimento("100"));
        var impulso = registada(misto).texto("abrirGaveta");
        assertThat(impulso).isNotEmpty().isEqualTo(recebido(faturaDe116(), recebimento("1")).texto("abrirGaveta"));
        assertThat(registada(misto).texto("abrirGaveta")).as("também ao repetir").isEqualTo(impulso);
        assertThat(lida(misto.get("id")).has("abrirGaveta")).isFalse();
        assertThat(registada(venda(porBanco("116", "MPESA", carteira))).corpo().has("abrirGaveta")).isFalse();
        assertThat(registada(papel()).corpo().has("abrirGaveta")).isFalse();
        fecharCaixa(caixa);
        assertThat(registada(misto).corpo().has("abrirGaveta")).as("repetido depois do fecho").isFalse();
    }

    @Test
    void oConsumidorFinalNuncaFicaADever() {
        for (var recebimentos : List.of(new Object[0], new Object[] {recebimento("115.99")}, new Object[] {recebimento("116.01")}, new Object[] {recebimento("100"), porBanco("15.99", "MPESA", carteira)})) {
            recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> registar(venda(recebimentos)));
            assertThat(registar(venda(recebimentos)).corpo().get("detalhes").get("total").asString()).isEqualTo("116.00");
        }
        recusa(PAGAMENTOS_NAO_BATEM_TOTAL, () -> registar(com(venda(), "recebimentos", null)));
        var metade = recebimento("58");
        recusa(PEDIDO_INVALIDO, () -> registar(venda(metade, metade)));

        var f = registada(venda(recebimento("100"), porBanco("16", "MPESA", carteira))).texto("id");
        for (var r : ler("/faturas/" + f + "/recebimentos").get("itens").valueStream().map(r -> r.get("id").asString()).toList())
            recusa(CLIENTE_TECNICO, () -> pedir("POST", "/recebimentos/" + r + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)));
        // A nota de débito já o recusa, pela regra das facturas do POS; e a outro cliente não se debita uma factura que não é dele.
        recusa(CLIENTE_TECNICO, () -> debitar(debito("cliente", Clientes.CONSUMIDOR_FINAL, "fatura", f)));
        recusa(FATURA_DE_OUTRO_CLIENTE, () -> debitar(debito("fatura", f)));
        nadaDeve();

        // O caminho é a nota de crédito, que devolve o dinheiro.
        var saldo = saldoDeCaixa(caixa);
        var nota = creditada(nota(f)).texto("id");
        nadaDeve();
        assertThat(liquidar(nota, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo(saldo.subtract(d("116")));
        nadaDeve();
        assertThat(emAberto(f)).isEqualTo("0.00");
    }

    @Test
    void comClienteOsRecebimentosSaoOpcionaisEParciaisEUmDelesPodeAnularSe() {
        var base = papel("total", "116", "linhas", umaDe("100", "0.16"));
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> registar(com(base, "recebimentos", List.of(recebimento("116.01")))));
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> registar(com(base, "recebimentos", List.of(recebimento("100"), porBanco("16.01", "MPESA", carteira)))));
        var f = registada(com(base, "recebimentos", List.of(recebimento("50"), porBanco("16", "CHEQUE", banco))));
        assertThat(f.texto("emAberto")).isEqualTo("50.00");
        var r = ler("/faturas/" + f.texto("id") + "/recebimentos").get("itens").valueStream().filter(i -> i.get("meio").asString().equals("DINHEIRO")).findFirst().orElseThrow().get("id").asString();
        assertThat(pedir("POST", "/recebimentos/" + r + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(emAberto(f.texto("id"))).isEqualTo("100.00");
        assertThat(registada(papel("recebimentos", List.of())).texto("emAberto")).isEqualTo("6381.80");
    }

    @Test
    void repetirNaoRecebeOutraVez() throws Exception {
        var pedido = venda(recebimento("100"), porBanco("16", "MPESA", carteira));
        @SuppressWarnings("unchecked") var recebimentos = (List<Object>) pedido.get("recebimentos");
        var primeira = registada(pedido);
        var antes = retrato();
        assertThat(registada(pedido).corpo()).isEqualTo(primeira.corpo());
        assertThat(registada(com(pedido, "recebimentos", recebimentos.reversed())).corpo()).isEqualTo(primeira.corpo());
        for (var outros : List.of(List.of(), List.of(recebimentos.get(0)), List.of(recebimentos.get(0), porBanco("16", "MPESA", carteira)), List.of(recebimento("116"))))
            recusa(FATURA_JA_EMITIDA, () -> registar(com(pedido, "recebimentos", outros)));
        assertThat(retrato()).isEqualTo(antes);
        // Um recebimento que já é de outra factura.
        recusa(OPERACAO_JA_REGISTADA, () -> registar(venda(recebimentos.toArray())));

        // O que se recebe ou anula depois não muda o que foi este pedido.
        var aPrazo = papel("total", "116", "linhas", umaDe("100", "0.16"), "recebimentos", List.of(recebimento("10")));
        var f = registada(aPrazo).texto("id");
        relogio.agora = INICIO.plusSeconds(60);
        var depois = recebimento("20");
        recebido(f, depois);
        assertThat(registada(aPrazo).texto("emAberto")).isEqualTo("86.00");
        @SuppressWarnings("unchecked") var inicial = ((List<Map<String, Object>>) aPrazo.get("recebimentos")).getFirst();
        recusa(FATURA_JA_EMITIDA, () -> registar(com(aPrazo, "recebimentos", List.of(inicial, depois))));
        assertThat(pedir("POST", "/recebimentos/" + inicial.get("id") + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(registada(aPrazo).texto("emAberto")).isEqualTo("96.00");
        relogio.agora = INICIO.plus(Duration.ofDays(1));
        admin = entrar("admin");
        assertThat(registada(aPrazo).texto("id")).as("repetido no dia seguinte").isEqualTo(f);

        relogio.agora = INICIO.plus(Duration.ofDays(1));
        var novo = venda(recebimento("116", "recebidoEm", relogio.agora));
        var movimentos = contar("movimento_caixa");
        assertThat(aoMesmoTempo(8, i -> registada(novo).texto("hash"))).containsOnly(registada(novo).texto("hash"));
        assertThat(contar("movimento_caixa")).isEqualTo(movimentos + 1);
    }

    @Test
    void osRecebimentosTemAsRegrasDosOutrosEFalhandoUmNaoFicaNada() {
        recusa(PEDIDO_INVALIDO, () -> registar(venda(recebimento("116", "meio", "CARTAO"))));
        recusa(PEDIDO_INVALIDO, () -> registar(venda(recebimento("116", "contaBancaria", banco))));
        recusa(PEDIDO_INVALIDO, () -> registar(venda(recebimento("116", "recebidoEm", em("2027-01-10T09:00:00Z")))));
        recusa(PEDIDO_INVALIDO, () -> registar(venda(recebimento("116", "recebidoEm", em("2027-01-16T09:00:00Z")))));
        assertThat(registar(venda(recebimento("0"))).corpo().get("campos").propertyNames()).containsExactly("recebimentos[0].valor");
        recusa(SESSAO_CAIXA_FECHADA, () -> registar(venda(recebimento("116", "sessaoCaixa", null))));
        // O segundo falha depois de a factura e o primeiro estarem gravados.
        recusa(CONTA_BANCARIA_INVALIDA, () -> registar(venda(recebimento("100"), porBanco("16", "MPESA", banco))));
        var antes = retrato();
        gaveta.avariar(true);
        assertThat(registar(venda(recebimento("116"))).codigo()).isEqualTo(ERRO_INTERNO);
        gaveta.avariar(false);
        assertThat(retrato()).isEqualTo(antes);

        var gestor = entrarComo("GESTOR");
        assertThat(pedir("POST", "/faturas/contingencia", gestor, venda(recebimento("116"))).codigo()).isEqualTo(TERMINAL_DE_OUTRO_POSTO);
        fecharCaixa(caixa);
        recusa(SESSAO_CAIXA_FECHADA, () -> registar(venda(recebimento("116"))));
        registada(venda(porBanco("116", "MPESA", carteira)));
    }

    /** Fim da paragem: dois Postos, cada um com o seu caixa, a despachar os papéis enquanto se vende e se recebe. */
    @Test
    void doisPostosRegistamPapeisDiferentesAoMesmoTempo() throws Exception {
        var gestor = entrarComo("GESTOR");
        var terminal = pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão 2")).texto("id");
        assertThat(pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(gestor))).estado()).isEqualTo(204);
        var outroCaixa = pedir("POST", "/caixa/sessoes", gestor, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", "0")).texto("id");
        var aberta = emitida(fatura()).texto("id");
        var feitas = aoMesmoTempo(16, i -> switch (i % 4) {
            case 0 -> registar(venda(porBanco("16", "MPESA", carteira), recebimento("100")));
            case 1 -> pedir("POST", "/faturas/contingencia", gestor, venda(porBanco("16", "TRANSFERENCIA", banco), recebimento("100", "sessaoCaixa", outroCaixa)));
            case 2 -> receber(aberta, recebimento("1"));
            default -> emitir(fatura());
        });
        assertThat(feitas).allSatisfy(r -> assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201));
        assertThat(saldoDeCaixa(UUID.fromString(outroCaixa))).isEqualByComparingTo("400");
        assertThat(bd.fetch("SELECT sequencia FROM fatura WHERE serie IS NULL ORDER BY sequencia").getValues(0, Integer.class)).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        nadaDeve();
    }

    /** Com o BN ocupado, o registo já tem de ter o CX: pela ordem contrária, encravava com uma venda mista do POS. */
    @Test
    void oDiarioDeCaixaTrancaSeAntesDoDeBanco() throws Exception {
        var tranca = "SELECT 1 FROM diario WHERE codigo = '%s' FOR UPDATE %s";
        try (var fio = Executors.newSingleThreadExecutor()) {
            var parado = emTransaccao(() -> {
                bd.fetch(tranca.formatted("BN", ""));
                var r = fio.submit(() -> registar(venda(porBanco("16", "MPESA", carteira), recebimento("100"))));
                for (int i = 0; i < 500 && !r.isDone() && bd.fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid))")) == 0; i++) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                }
                assertThat(r.isDone()).as("o BN está ocupado").isFalse();
                assertThat(bd.fetch(tranca.formatted("CX", "SKIP LOCKED"))).as("o CX já é do registo").isEmpty();
                return r;
            });
            assertThat(parado.get().estado()).isEqualTo(201);
        }
        nadaDeve();
    }

    /** O papel existe: que o produto ou o cliente mudassem depois não o apaga. */
    @Test
    void umProdutoArquivadoAceitaSeEOClienteDesactivadoNao() {
        var produto = pedir("POST", "/produtos", admin, Map.of("sku", unico(), "nome", "Queijo", "unidadeMedida", "UN", "precoVenda", "100", "categoriaIva", "NORMAL")).texto("id");
        assertThat(pedir("DELETE", "/produtos/" + produto + "/activacao", admin, null).estado()).isEqualTo(204);
        var stock = contar("movimento_stock");
        registada(papel("total", "116", "linhas", List.of(linha("produto", produto, "quantidade", "1", "precoUnitario", "100"))));
        assertThat(contar("movimento_stock")).as("o stock acerta-se à parte").isEqualTo(stock);
        assertThat(contar("saldo_stock")).isZero();

        var outro = criarCliente();
        assertThat(pedir("DELETE", "/clientes/" + outro + "/activacao", admin, null).estado()).isEqualTo(204);
        recusa(CLIENTE_NAO_ATIVO, () -> registar(papel("cliente", outro)));
    }

    /** O dia é o de Maputo. O relógio de teste marca 15 de Janeiro, 11h. */
    @Test
    void umaDataFuturaRecusaSeEUmaAntigaNao() {
        recusa(PEDIDO_INVALIDO, () -> registar(papel("dataEmissao", "2027-01-16")));
        registada(papel("dataEmissao", "2027-01-15"));
        relogio.agora = em("2027-01-15T22:00:00Z");
        admin = entrar("admin");
        registada(papel("dataEmissao", "2027-01-16"));
        emitida(fatura("dataEmissao", relogio.agora));
        registada(papel("dataEmissao", "2027-01-02")); // antes da última FAT
        registada(papel("dataEmissao", "2025-03-01")); // ano sem série nossa
        assertThat(emitida(fatura("dataEmissao", relogio.agora)).texto("numero")).isEqualTo("FAT/2027/000002");
    }

    @Test
    void naoGastaNumerosNossosNemTocaNaCadeiaNemNoRegistoExterno() throws Exception {
        var primeira = emitida(fatura());
        var antes = registo();
        var ultimos = gravado().ultimos();
        var papeis = List.of(registada(papel()), registada(papel()));
        assertThat(registo()).isEqualTo(antes);
        assertThat(gravado().ultimos()).isEqualTo(ultimos);
        assertThat(bd.fetch("SELECT sequencia FROM fatura WHERE serie IS NULL ORDER BY sequencia").getValues(0, Integer.class)).containsExactly(1, 2);
        assertThat(papeis).extracting(p -> p.texto("hash")).doesNotHaveDuplicates();

        var segunda = emitida(fatura());
        assertThat(segunda.texto("numero")).isEqualTo("FAT/2027/000002");
        assertThat(pedirBytes("/faturas/" + segunda.texto("id") + "/pdf", admin).estado()).as("encadeia na nossa anterior").isEqualTo(200);
        assertThat(ler("/faturas/integridade").toString()).isEqualTo("{\"verificadas\":4,\"falhas\":[]}");
        assertThat(primeira.estado()).isEqualTo(201);

        // As nossas e as do papel ao mesmo tempo: nenhuma espera por outra em círculo, e as duas cadeias ficam certas.
        var numeros = aoMesmoTempo(12, i -> (i % 2 == 0 ? registada(papel()) : emitida(fatura())).texto("numero"));
        assertThat(new HashSet<>(numeros)).hasSize(12);
        assertThat(bd.fetch("SELECT sequencia FROM fatura WHERE serie IS NULL ORDER BY sequencia").getValues(0, Integer.class)).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
    }

    /** O papel já saiu: as nossas séries por decidir não o impedem de entrar. */
    @Test
    void registaSeComAsNossasSeriesPorDecidir() {
        emitida(fatura());
        ficheiros.apagar("series/registo.json");
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        registada(papel());
        assertThat(pedir("POST", "/series/decisao", admin, Map.of("decisao", "ENCERRAR")).estado()).isEqualTo(204);
        registada(papel());
        assertThat(emitida(fatura()).texto("numero")).startsWith("FAT-");
    }

    @Test
    void aTaxaEADoDiaDoPapel() {
        assertThat(importar(EmissorDeTaxas.tabela("2027-01-12", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-13", null))).estado()).isEqualTo(200);
        var antiga = papel("dataEmissao", "2027-01-12", "total", "116", "linhas", umaDe("100", "0.16"));
        var nova = papel("dataEmissao", "2027-01-13", "total", "117", "linhas", umaDe("100", "0.17"));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> registar(com(antiga, "dataEmissao", "2027-01-13")));
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> registar(com(nova, "dataEmissao", "2027-01-12")));
        assertThat(registada(antiga).texto("ivaTotal")).isEqualTo("16.00");
        assertThat(registada(nova).texto("ivaTotal")).isEqualTo("17.00");
        // Limite conhecido: o papel foi passado com 16%, mas nesse dia a taxa já é 17%.
        recusa(TOTAL_DIFERENTE_DO_PAPEL, () -> registar(papel("dataEmissao", "2027-01-13", "total", "116", "linhas", umaDe("100", "0.17"))));
    }

    /** Registada antes de o pacote chegar: fica como está, e assinalada como as nossas. */
    @Test
    void umPacoteTardioAssinalaAFacturaDeContingencia() {
        registada(papel("dataEmissao", "2027-01-12", "total", "116", "linhas", umaDe("100", "0.16")));
        var afectada = registada(papel("dataEmissao", "2027-01-13", "total", "116", "linhas", umaDe("100", "0.16")));
        assertThat(ler("/taxas/documentos-afectados").get("total").asInt()).isZero();
        var r = importar(EmissorDeTaxas.tabela("2027-01-12", EmissorDeTaxas.linha("NORMAL", "0.17", "2027-01-13", null)));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("documentosAfectados").asInt()).isEqualTo(1);

        var lista = ler("/taxas/documentos-afectados");
        assertThat(lista.get("total").asInt()).isEqualTo(1);
        assertThat(lista.get("itens")).hasSize(1);
        assertThat(campos(lista.get("itens").get(0), "id", "tipo", "numero", "dataEmissao")).containsExactly(afectada.texto("id"), "FATURA", afectada.texto("numero"), afectada.texto("dataEmissao"));
        assertThat(lista.get("itens").get(0).get("taxas").toString()).isEqualTo("[{\"usada\":\"0.16\",\"emVigor\":\"0.17\"}]");
        assertThat(lida(afectada.texto("id")).get("ivaTotal").asString()).isEqualTo("16.00");
    }

    private R importar(List<Map<String, Object>> iva) {
        return pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(1, iva)));
    }

    @Test
    void oTotalEODoPapelEOArredondamentoVaiParaOIva() {
        var duas = List.of(linha("quantidade", "1", "precoUnitario", "10", "taxaIva", "0.05"), linha("quantidade", "1", "precoUnitario", "100")); // 10,50 + 116,00
        assertThat(ivas(registada(papel("linhas", duas, "total", "126.5")))).containsExactly("0.50", "16.00");
        assertThat(ivas(registada(papel("linhas", duas, "total", "126.52")))).as("a linha com mais IVA").containsExactly("0.50", "16.02");
        var menos = registada(papel("linhas", duas, "total", "126.48"));
        assertThat(ivas(menos)).containsExactly("0.50", "15.98");
        assertThat(campos(menos.corpo(), "subtotal", "ivaTotal", "total", "emAberto")).containsExactly("110.00", "16.48", "126.48", "126.48");
        assertThat(lancamento(menos.texto("lancamento"))).contains("411 DEBITO 126.48", "711 CREDITO 110.00", "44331 CREDITO 16.48");
        for (var total : List.of("126.53", "126.47", "12650", "0")) {
            recusa(TOTAL_DIFERENTE_DO_PAPEL, () -> registar(papel("linhas", duas, "total", total)));
            assertThat(registar(papel("linhas", duas, "total", total)).corpo().get("detalhes").get("calculado").asString()).isEqualTo("126.50");
        }
        // Só isentas: não há IVA onde pôr a diferença.
        registada(papel("linhas", umaDe("100", "0"), "total", "100"));
        recusa(TOTAL_DIFERENTE_DO_PAPEL, () -> registar(papel("linhas", umaDe("100", "0"), "total", "100.01")));
        // Nem o IVA fica negativo.
        recusa(TOTAL_DIFERENTE_DO_PAPEL, () -> registar(papel("linhas", umaDe("0.01", "0.16"), "total", "0")));

        // Creditar tudo leva o IVA acertado, e não o das contas.
        var nota = creditada(nota(menos.texto("id"), "linhas", List.of(aCreditar(0, "1"), aCreditar(1, "1"))));
        assertThat(nota.texto("total")).isEqualTo("126.48");
    }

    private static List<String> ivas(R fatura) {
        return fatura.corpo().get("linhas").valueStream().map(l -> l.get("iva").asString()).toList();
    }

    @Test
    void contaParaADividaOCreditoAContaCorrenteOHistoricoEOMes() {
        var dados = Map.<String, Object>of("nome", "Mercearia Central", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30, "limiteCredito", "100");
        cliente = pedir("POST", "/clientes", admin, dados).texto("id");
        var papel = papel("numero", "A 77", "dataEmissao", "2026-12-10", "dataVencimento", "2026-12-31");
        var r = registada(papel);
        assertThat(campos(r.corpo().get("avisoDeCredito"), "utilizado", "limite")).containsExactly("6381.80", "100.00");
        assertThat(r.corpo().get("vencida").asBoolean()).isTrue();

        var conta = ler("/clientes/" + cliente + "/conta-corrente");
        assertThat(campos(conta, "emAberto", "vencido", "creditoUtilizado")).containsExactly("6381.80", "6381.80", "6381.80");
        assertThat(conta.get("itens")).singleElement().satisfies(m -> assertThat(campos(m, "tipo", "numero", "data", "debito")).containsExactly("FATURA", "A 77", "2026-12-09T22:00:00Z", "6381.80"));
        assertThat(ler("/clientes/" + cliente + "/historico").get("itens")).singleElement().satisfies(m -> assertThat(campos(m, "tipo", "numero", "debito")).containsExactly("FATURA", "A 77", "6381.80"));
        assertThat(pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null).codigo()).isEqualTo(CLIENTE_COM_DIVIDA);

        var nossa = emitida(fatura());
        assertThat(ler("/faturas").get("itens").valueStream().map(f -> f.get("numero").asString()).toList()).containsExactly(nossa.texto("numero"), "A 77");
        assertThat(ler("/faturacao/documentos-do-mes?mes=2026-12").get("itens")).singleElement().satisfies(m -> {
            assertThat(campos(m, "tipo", "numero", "contingencia", "ivaTotal", "total")).containsExactly("FATURA", "A 77", "true", "776.80", "6381.80");
            assertThat(m.get("bases")).hasSize(2);
        });
        assertThat(ler("/faturacao/documentos-do-mes?mes=2027-01").get("itens")).singleElement().satisfies(m -> assertThat(m.has("contingencia")).isFalse());
        assertThat(ler("/contabilidade/balancete?de=2026-12-10&ate=2026-12-10").toString()).contains("6381.80");
    }

    @Test
    void recebeSeECorrigeSeComoAsOutras() {
        var f = registada(papel("numero", "A 9", "total", "116", "linhas", umaDe("100", "0.16"))).texto("id");
        assertThat(receber(f, recebimento("50", "recebidoEm", em("2027-01-09T21:59:00Z"))).codigo()).isEqualTo(PAGAMENTO_ANTERIOR_A_EMISSAO);
        var r = recebido(f, recebimento("50")).texto("id");
        assertThat(emAberto(f)).isEqualTo("66.00");
        assertThat(movimentosDeCaixa(caixa)).containsExactly("RECEBIMENTO 50.00 Recebimento da factura A 9 Recebimento");
        assertThat(pedir("POST", "/recebimentos/" + r + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(emAberto(f)).isEqualTo("116.00");
        recebido(f, porBanco("16", "TRANSFERENCIA", banco));

        var debito = debitada(debito("fatura", f));
        assertThat(debito.texto("faturaNumero")).isEqualTo("A 9");
        var nota = creditada(nota(f));
        assertThat(List.of(nota.texto("faturaNumero"), nota.texto("numero"))).containsExactly("A 9", "NC/2027/000001");
        assertThat(liquidar(nota.texto("id"), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(emAberto(f)).isEqualTo("0.00");
        for (var pdf : List.of("/notas-credito/" + nota.texto("id"), "/notas-debito/" + debito.texto("id"))) assertThat(pedirBytes(pdf + "/pdf", admin).estado()).as(pdf).isEqualTo(200);
        assertThat(ler("/clientes/" + cliente + "/historico").get("itens").valueStream().filter(m -> m.get("tipo").asString().equals("COMPENSACAO")).toList())
            .singleElement().satisfies(m -> assertThat(m.get("fatura").asString()).isEqualTo("A 9"));
    }

    @Test
    void naoTemPdfNemSeAltera() {
        var id = registada(papel()).texto("id");
        assertThat(pedir("GET", "/faturas/" + id + "/pdf", admin, null).codigo()).isEqualTo(FATURA_SEM_PDF);
        assertThat(pedir("POST", "/faturas/" + id + "/impressoes", admin, Map.of("id", UUID.randomUUID(), "colunas", 42, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16))).codigo()).isEqualTo(FATURA_SEM_PDF);
        assertThat(contar("fatura_pdf") + contar("impressao")).isZero();
        for (var sql : List.of("UPDATE fatura SET observacoes = 'x' WHERE id = '" + id + "'", "DELETE FROM fatura WHERE id = '" + id + "'", "DELETE FROM fatura_linha WHERE fatura = '" + id + "'"))
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).hasMessageContaining("só aceita acréscimos");
    }

    @Test
    void quemPodeRegistar() {
        for (var papel : List.of("GESTOR", "FINANCEIRO")) assertThat(pedir("POST", "/faturas/contingencia", entrarComo(papel), papel()).estado()).as(papel).isEqualTo(201);
        assertThat(pedir("POST", "/faturas/contingencia", entrarComo("OPERADOR"), papel()).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    /** Quem não pode receber não o faz por aqui. Todos os papéis de fábrica com uma têm a outra: chama-se por baixo do HTTP. */
    @Test
    void receberComOPapelExigeAPermissaoDeReceber() {
        var quem = quem(autor, "faturacao:contingencia:registar", Meio.MPESA.permissao());
        var pago = JsonMapper.shared().convertValue(venda(porBanco("116", "MPESA", carteira)), OperacoesDeFaturacao.PedidoDeContingencia.class);
        var antes = List.of(contar("fatura"), contar("recebimento"), contar("lancamento"));
        assertThatThrownBy(() -> operacoes.registarFaturaDeContingencia(quem, pago)).hasMessage(SEM_PERMISSAO.name());
        assertThat(List.of(contar("fatura"), contar("recebimento"), contar("lancamento"))).isEqualTo(antes);
        assertThat(operacoes.registarFaturaDeContingencia(quem, JsonMapper.shared().convertValue(papel(), OperacoesDeFaturacao.PedidoDeContingencia.class)).resumo().contingencia()).as("sem recebimentos basta a da contingência").isTrue();
    }

    /** O papel já foi passado: um relógio recuado não muda isso, mas «hoje» é o dele. Em Leitura nada se regista. */
    @Test
    void comORelogioRecuadoRegistaSeEEmLeituraNao() {
        emitida(fatura());
        var papel = papel("dataEmissao", "2027-01-12");
        relogio.agora = INICIO.minus(Duration.ofDays(2));
        assertThat(emitir(fatura()).codigo()).isEqualTo(RELOGIO_RECUADO);
        registada(papel);
        assertThat(registar(papel("dataEmissao", "2027-01-15")).codigo()).as("é futura para este relógio").isEqualTo(PEDIDO_INVALIDO);
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        assertThat(registar(papel()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(lida(papel.get("id")).get("contingencia").asBoolean()).isTrue();
    }
}
