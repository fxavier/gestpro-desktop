package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Da V23, com dados, para a última: o que lá estava fica igual, e as barreiras novas da base recusam o que têm de recusar. Os dados
 * escrevem-se em SQL, porque ainda não há operações que os escrevam. Cada caso corre numa transacção que se desfaz.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MigracoesDasFases3E4Test {
    private static final List<String> COM_DADOS = List.of("serie_documento", "lancamento", "partida", "produto", "armazem", "movimento_stock", "fornecedor", "fatura", "papel_permissao");
    private static final UUID NINGUEM = UUID.randomUUID(), PRODUTO = UUID.randomUUID(), ARMAZEM = UUID.randomUUID(), FORNECEDOR = UUID.randomUUID();
    private static final String MES = "2027-01";

    private final String nome = "teste_" + UUID.randomUUID().toString().replace("-", ""), vazia = nome + "_vazia";
    private DSLContext bd;
    private List<List<String>> antes;

    @BeforeAll
    void daV23ParaAUltima() {
        BaseDadosTeste.executar("CREATE DATABASE " + nome);
        migrar(nome, MigrationVersion.fromVersion("23"));
        bd = ligar(nome);
        inserirOQueHavia();
        antes = fotografia();
        migrar(nome, MigrationVersion.LATEST);
    }

    @AfterAll
    void apagar() {
        for (var b : List.of(nome, vazia)) BaseDadosTeste.executar("DROP DATABASE IF EXISTS " + b + " WITH (FORCE)");
    }

    @Test
    void oQueHaviaFicaIgual() {
        var depois = fotografia();
        for (int i = 0; i < COM_DADOS.size() - 1; i++) assertThat(depois.get(i)).as(COM_DADOS.get(i)).isNotEmpty().isEqualTo(antes.get(i));
        assertThat(depois.getLast()).as("só se tiram as folhas salariais a quem opera e a quem consulta")
            .containsExactlyElementsOf(antes.getLast().stream().filter(p -> !p.contains("rh:payroll:read") || !p.contains("OPERADOR") && !p.contains("LEITURA")).toList())
            .hasSize(antes.getLast().size() - 2);
    }

    @Test
    void aRenovacaoNasceLigadaESemTentativas() {
        assertThat(bd.fetchOne("SELECT ligada, mudada_por, mudada_em IS NOT NULL, tentada_em, resultado, contacto_em FROM renovacao").intoList()).containsExactly(true, null, true, null, null, null);
        recusa("INSERT INTO renovacao (ligada, mudada_em) VALUES (false, now())", "renovacao_pkey");
        recusa("INSERT INTO renovacao (unica, ligada, mudada_em) VALUES (false, false, now())", "renovacao_unica_check");
        recusa("UPDATE renovacao SET tentada_em = now()", "renovacao_check");
        recusa("UPDATE renovacao SET tentada_em = now(), resultado = 'OUTRO'", "renovacao_resultado_check");
        desfeita(d -> assertThat(d.execute("UPDATE renovacao SET tentada_em = now(), resultado = 'SEM_LIGACAO'")).isEqualTo(1));
    }

    /** Nulo quer dizer o próprio Servidor, na renovação automática. */
    @Test
    void soAImportacaoDaLicencaEDasTaxasPodeNaoTerAutor() {
        var facto = "INSERT INTO registo_auditoria (id, entidade, entidade_id, operacao, registado_em) VALUES (gen_random_uuid(), '%s', '1', '%s', now())";
        for (var entidade : List.of("licenca_revisao", "pacote_taxas")) {
            desfeita(d -> assertThat(d.execute(facto.formatted(entidade, "IMPORTAR"))).isEqualTo(1));
            recusa(facto.formatted(entidade, "ALTERAR"), "registo_auditoria_autor_check");
        }
        for (var entidade : List.of("cliente", "periodo_provisorio", "relogio", "renovacao", "importacao")) recusa(facto.formatted(entidade, "IMPORTAR"), "registo_auditoria_autor_check");
        desfeita(d -> assertThat(d.execute("INSERT INTO pacote_taxas (numero, emitido_em, ficheiro, aplicado_em) VALUES (1, now(), 'a.b.c', now())")).isEqualTo(1));
    }

    @Test
    void umaBaseComSeriesNaoEDeEnsaioEUmaVaziaAindaNaoSeSabe() {
        assertThat(bd.fetchValue("SELECT ensaio FROM natureza")).isEqualTo(false);
        recusa("INSERT INTO natureza (ensaio) VALUES (true)", "natureza_pkey");
        recusa("UPDATE natureza SET ensaio = true", "só aceita acréscimos");

        BaseDadosTeste.executar("CREATE DATABASE " + vazia);
        migrar(vazia, MigrationVersion.LATEST);
        assertThat(ligar(vazia).fetch("SELECT * FROM natureza").size()).isZero();
    }

    /** Da V26 à V32 abriam-se séries sem linha em natureza; e a V26 não olhou às bases só com papéis. */
    @ParameterizedTest
    @CsvSource(nullValues = "nenhuma", value = {"com séries, nenhuma, false", "só com papéis, nenhuma, false", "vazia, nenhuma, nenhuma", "com séries, true, true", "com séries, false, false", "vazia, true, true"})
    void umaBaseDaV32ComSeriesOuPapeisENormalEAQueJaODiziaNaoMuda(String qual, Boolean havia, Boolean fica) {
        var antiga = nome + "_v32";
        BaseDadosTeste.executar("CREATE DATABASE " + antiga);
        try {
            migrar(antiga, MigrationVersion.fromVersion("32"));
            ligar(antiga).transaction(t -> {
                if (qual.equals("com séries")) serie(t.dsl(), "FATURA", "FAT");
                if (qual.equals("só com papéis")) papel(t.dsl(), "A/123", 1);
                if (havia != null) t.dsl().execute("INSERT INTO natureza (ensaio) VALUES (?)", havia);
            });
            migrar(antiga, MigrationVersion.LATEST);
            assertThat(ligar(antiga).fetch("SELECT ensaio FROM natureza").getValues(0, Boolean.class)).isEqualTo(fica == null ? List.of() : List.of(fica));
        } finally {
            BaseDadosTeste.executar("DROP DATABASE IF EXISTS " + antiga + " WITH (FORCE)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENS-FAT/2027/000002", "ENS-FR/2027/000002", "ENS-FAT-7F3K/2027/000002", "FAT/2027/000002", "FR-7F3K/2027/000002"})
    void umPapelNaoTemAFormaDosNossosNemDosDeEnsaio(String numero) {
        assertThatThrownBy(() -> bd.transaction(t -> papel(t.dsl(), numero, 9))).hasMessageContaining("contingencia");
    }

    /** Antes da V26 aceitava-se: a regra nova não pode impedir uma base de se actualizar. */
    @Test
    void umPapelAntigoComAFormaDosDeEnsaioNaoImpedeAMigracao() {
        assertThat(bd.fetchValue("SELECT count(*) FROM fatura WHERE numero = 'ENS-FAT/2027/000001'")).isEqualTo(1L);
    }

    @Test
    void umPapelQueSoComecaPorEnsAceitaSe() {
        desfeita(d -> papel(d, "ENS-12", 9));
    }

    @Test
    void oEstornoDoApuramentoEntraNumMesPorFechar() {
        desfeita(d -> {
            var apuramento = apurar(d, MES, lancar(d, MES));
            d.execute("INSERT INTO apuramento_iva_estorno VALUES (?, ?, 'motivo certo', ?, now())", apuramento, lancar(d, MES), NINGUEM);
        });
    }

    @ParameterizedTest
    @CsvSource({"2027-01, true", "2026-12, true", "2025-03, true", "2027-02, false", "2028-01, false"})
    void numMesFechadoOuAnteriorAUmFechadoNadaSeLanca(String mes, boolean fechado) {
        desfeita(d -> {
            fechar(d, MES, 1);
            if (fechado) recusa(d, () -> lancar(d, mes), "está fechado");
            else lancar(d, mes);
        });
    }

    @Test
    void reabertoVoltaAAceitarAteSeFecharOutraVez() {
        desfeita(d -> {
            d.execute("INSERT INTO reabertura_periodo VALUES (?, 'motivo certo', ?, now())", fechar(d, MES, 1), NINGUEM);
            lancar(d, MES);
            fechar(d, MES, 2);
            recusa(d, () -> lancar(d, MES), "está fechado");
        });
    }

    @Test
    void osPeriodosSoAceitamAcrescimosEContasCertas() {
        desfeita(d -> {
            var apuramento = apurar(d, MES, null);
            for (var t : List.of("apuramento_iva", "apuramento_iva_linha", "apuramento_iva_estorno", "apuramento_iva_declaracao", "fecho_periodo", "reabertura_periodo"))
                recusa(d, "TRUNCATE " + t + " CASCADE", "só aceita acréscimos");
            recusa(d, "UPDATE apuramento_iva SET saldo = 1", "só aceita acréscimos");
            recusa(d, "INSERT INTO apuramento_iva VALUES (gen_random_uuid(), '2027-02', 1, NULL, 16, 0, 0, 0, 15, true, gen_random_uuid(), now())", "apuramento_iva_check");
            recusa(d, "INSERT INTO apuramento_iva VALUES (gen_random_uuid(), '2027-13', 1, NULL, 0, 0, 0, 0, 0, true, gen_random_uuid(), now())", "periodo_check");
            recusa(d, "INSERT INTO apuramento_iva VALUES (gen_random_uuid(), '2027-01', 1, NULL, 0, 0, 0, 0, 0, true, gen_random_uuid(), now())", "apuramento_iva_periodo_versao_key");
            recusa(d, "INSERT INTO fecho_periodo VALUES (gen_random_uuid(), '2027-01', 1, gen_random_uuid(), '{}', true, NULL, gen_random_uuid(), now())", "apuramento_fkey");
            d.execute("INSERT INTO apuramento_iva_declaracao VALUES (?, '2027-02-10', 'M/1', ?, now())", apuramento, NINGUEM);
        });
    }

    @Test
    void umaDividaNaoSePagaAMaisNemDepoisDeCancelada() {
        desfeita(d -> {
            var serie = serie(d, "PAGAMENTO", "PAG");
            var conta = dever(d, "100.00");
            pagar(d, serie, 1, conta, "60.00");
            recusa(d, () -> pagar(d, serie, 2, conta, "40.01"), "Pagou-se mais do que se devia");
            recusa(d, () -> cancelar(d, conta), "Uma conta com pagamentos não se cancela");
            pagar(d, serie, 2, conta, "40.00");

            var outra = dever(d, "100.00");
            cancelar(d, outra);
            recusa(d, () -> pagar(d, serie, 3, outra, "1.00"), "Uma conta cancelada não se paga");
            recusa(d, "UPDATE conta_pagar SET valor = 1", "só aceita acréscimos");
        });
    }

    @Test
    void umaDividaTemValoresEOrigemCertos() {
        desfeita(d -> {
            var certa = conta("100.00", "86.21", "13.79", "NULL", "NULL", "'F 1'", "now()", "'INVENTARIOS'");
            dever(d, certa);
            recusa(d, () -> dever(d, conta("100.00", "86.21", "13.78", "NULL", "NULL", "NULL", "NULL", "NULL")), "conta_pagar_check");
            recusa(d, () -> dever(d, conta("100.00", "100.00", "NULL", "NULL", "NULL", "NULL", "NULL", "NULL")), "conta_pagar_check");
            recusa(d, () -> dever(d, conta("0.00", "NULL", "NULL", "NULL", "NULL", "NULL", "NULL", "NULL")), "valor_check");
            recusa(d, () -> dever(d, conta("1.00", "NULL", "NULL", "'RecebimentoCompra'", "NULL", "NULL", "NULL", "NULL")), "conta_pagar_check");
            recusa(d, () -> dever(d, conta("1.00", "NULL", "NULL", "NULL", "NULL", "'f 1'", "now()", "NULL")), "documento_numero_check");
            recusa(d, () -> dever(d, conta("1.00", "NULL", "NULL", "NULL", "NULL", "'F 1'", "NULL", "NULL")), "conta_pagar_check");
            recusa(d, () -> dever(d, conta("1.00", "NULL", "NULL", "NULL", "NULL", "NULL", "NULL", "'INVENTARIOS'")), "conta_pagar_check");
            var origem = "'" + UUID.randomUUID() + "'";
            dever(d, conta("1.00", "NULL", "NULL", "'RecebimentoCompra'", origem, "NULL", "NULL", "NULL"));
            recusa(d, () -> dever(d, conta("1.00", "NULL", "NULL", "'RecebimentoCompra'", origem, "NULL", "NULL", "NULL")), "origem_tipo_origem_id_key");
        });
    }

    @Test
    void oStockDeUmaRecepcaoEUmaEntradaComCusto() {
        desfeita(d -> {
            movimento(d, "ENTRADA", "RecebimentoCompra", "gen_random_uuid()", "12.345678");
            recusa(d, () -> movimento(d, "ENTRADA", "RecebimentoCompra", "gen_random_uuid()", "NULL"), "movimento_stock_recepcao_check");
            recusa(d, () -> movimento(d, "SAIDA", "RecebimentoCompra", "gen_random_uuid()", "1"), "movimento_stock_recepcao_check");
            recusa(d, () -> movimento(d, "ENTRADA", "RecebimentoCompra", "NULL", "1"), "movimento_stock_documento_check");
            recusa(d, () -> movimento(d, "ENTRADA", "Venda", "gen_random_uuid()", "1"), "movimento_stock_custo_check");
            movimento(d, "ENTRADA", "StockInicial", "NULL", "1");
            movimento(d, "SAIDA", "Venda", "gen_random_uuid()", "NULL");
        });
    }

    @Test
    void umaRecepcaoCabeNoSeuPedido() {
        desfeita(d -> {
            var serie = serie(d, "PEDIDO_COMPRA", "PC");
            var pedido = encomendar(d, serie, 1);
            var outro = encomendar(d, serie, 2);
            var recepcao = receber(d, pedido);
            linha(d, recepcao, 1, pedido, "6", "6", "0");
            recusa(d, () -> linha(d, recepcao, 2, pedido, "5", "5", "0"), "A recepção não cabe no pedido");
            recusa(d, () -> linha(d, recepcao, 2, outro, "1", "1", "0"), "A recepção não cabe no pedido");
            recusa(d, () -> linha(d, recepcao, 2, pedido, "5", "4", "0"), "recepcao_compra_linha_check");
            linha(d, recepcao, 2, pedido, "9", "4", "5"); // o rejeitado não conta
            recusa(d, "UPDATE recepcao_compra SET guia = 'x'", "só aceita acréscimos");
            recusa(d, "DELETE FROM pedido_compra_linha", "só aceita acréscimos");
            recusa(d, "UPDATE pedido_compra SET estado = 'CANCELADO'", "pedido_compra_check");
            recusa(d, "UPDATE pedido_compra SET total = 12", "pedido_compra_check");
            recusa(d, "UPDATE pedido_compra SET requisicao = gen_random_uuid()", "pedido_compra_check");
        });
    }

    @Test
    void aMesmaCotacaoNaoDaDoisPedidosNemComRequisicoesDiferentes() {
        desfeita(d -> {
            var cotacao = UUID.randomUUID();
            d.execute("INSERT INTO cotacao_compra (id, serie, sequencia, numero, data, valida_ate, estado, criada_por, criada_em) VALUES (?, ?, 1, 'RFQ/2027/000001', now(), now(), 'RASCUNHO', ?, now())",
                cotacao, serie(d, "COTACAO_RFQ", "RFQ"), NINGUEM);
            var requisicoes = serie(d, "REQUISICAO_COMPRA", "REQ");
            var serie = serie(d, "PEDIDO_COMPRA", "PC");
            var um = encomendar(d, serie, 1);
            var outro = encomendar(d, serie, 2);
            recusa(d, () -> d.execute("UPDATE pedido_compra SET cotacao = ? WHERE id = ?", cotacao, um), "pedido_compra_check");
            d.execute("UPDATE pedido_compra SET cotacao = ?, requisicao = ? WHERE id = ?", cotacao, requisitar(d, requisicoes, 1), um);
            var segunda = requisitar(d, requisicoes, 2);
            recusa(d, () -> d.execute("UPDATE pedido_compra SET cotacao = ?, requisicao = ? WHERE id = ?", cotacao, segunda, outro), "pedido_compra_cotacao_key");
        });
    }

    @Test
    void umCircuitoActivoPorTipoEUmaDecisaoPorAprovador() {
        desfeita(d -> {
            var circuito = "INSERT INTO circuito_aprovacao VALUES (gen_random_uuid(), 'PEDIDO_COMPRA', '%s', %s, now())";
            d.execute(circuito.formatted("um", "true"));
            d.execute(circuito.formatted("parado", "false"));
            recusa(d, circuito.formatted("dois", "true"), "um_circuito_activo");
            recusa(d, "INSERT INTO circuito_nivel SELECT id, 1, 'x', 10, 10, 'TODOS' FROM circuito_aprovacao WHERE activo", "circuito_nivel_check");

            var pedido = encomendar(d, serie(d, "PEDIDO_COMPRA", "PC"), 1);
            UUID nivel = UUID.randomUUID(), pessoa = UUID.randomUUID();
            recusa(d, "INSERT INTO aprovacao_nivel VALUES (gen_random_uuid(), NULL, NULL, 1, 'x', 'TODOS')", "aprovacao_nivel_check");
            d.execute("INSERT INTO aprovacao_nivel VALUES (?, NULL, ?, 1, 'x', 'TODOS')", nivel, pedido);
            d.execute("INSERT INTO aprovacao_aprovador VALUES (?, ?, 'x')", nivel, pessoa);
            var decisao = "INSERT INTO aprovacao_decisao VALUES ('" + nivel + "', '%s', %s, NULL, now())";
            recusa(d, decisao.formatted(UUID.randomUUID(), "true"), "aprovacao_decisao_nivel_utilizador_fkey");
            recusa(d, decisao.formatted(pessoa, "false"), "aprovacao_decisao_check");
            d.execute(decisao.formatted(pessoa, "true"));
            recusa(d, decisao.formatted(pessoa, "true"), "aprovacao_decisao_pkey");
        });
    }

    // — dados

    private void inserirOQueHavia() {
        bd.transaction(t -> {
            var d = t.dsl();
            serie(d, "FATURA", "FAT");
            lancar(d, MES);
            lancar(d, "2026-12");
            d.execute("INSERT INTO produto (id, sku, nome, unidade_medida, preco_venda, criado_em, categoria_iva) VALUES (?, 'P', 'P', 'UN', 100, now(), 'NORMAL')", PRODUTO);
            d.execute("INSERT INTO armazem (id, codigo, nome, criado_em) VALUES (?, 'A', 'A', now())", ARMAZEM);
            d.execute("INSERT INTO fornecedor (id, codigo, nome, tipo, nuit, criado_em) VALUES (?, 'F', 'F', 'JURIDICA', '400000001', now())", FORNECEDOR);
            movimento(d, "ENTRADA", "StockInicial", "NULL", "12.5");
            movimento(d, "SAIDA", "Venda", "gen_random_uuid()", "NULL");
            papel(d, "A/123", 1);
            papel(d, "ENS-FAT/2027/000001", 2);
        });
    }

    private List<List<String>> fotografia() {
        return COM_DADOS.stream().map(t -> bd.fetch("SELECT to_jsonb(t)::text FROM " + t + " t ORDER BY 1").getValues(0, String.class)).toList();
    }

    private static void papel(DSLContext d, String numero, int sequencia) {
        d.execute("SET LOCAL session_replication_role = replica"); // sem lançamento nem linhas
        d.execute("INSERT INTO fatura (id, tipo, sequencia, numero, recebido_na_emissao, cliente, data_emissao, data_vencimento, subtotal, iva_total, total, numero_de_linhas, emitente_nome,"
            + " emitente_nuit, emitente_morada, emitente_regime_iva, cliente_nome, cliente_nuit, hash, hash_completo, lancamento, emitida_por, emitida_em) VALUES (gen_random_uuid(),"
            + " 'FATURA', ?, ?, 0, gen_random_uuid(), now(), now(), 100, 16, 116, 1, 'x', 'x', 'x', 'NORMAL', 'x', 'x', repeat('0', 64), repeat('0', 64), gen_random_uuid(), gen_random_uuid(), now())",
            sequencia, numero);
        d.execute("SET LOCAL session_replication_role = origin");
    }

    private static UUID serie(DSLContext d, String tipo, String prefixo) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO serie_documento (id, tipo, prefixo, ano) VALUES (?, ?, ?, 2027)", id, tipo, prefixo);
        return id;
    }

    private static UUID lancar(DSLContext d, String mes) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO lancamento (id, diario, periodo, numero, data, origem, documento_tipo, documento_id, historico, valor_total, criado_por, criado_em)"
            + " SELECT ?, 'OP', ?, count(*) + 1, now(), 'X', 'X', ?, 'x', 5, ?, now() FROM lancamento", id, mes, id, NINGUEM);
        d.execute("INSERT INTO partida VALUES (?, 1, '121', 'DEBITO', 5, 'x'), (?, 2, '711', 'CREDITO', 5, 'x')", id, id);
        return id;
    }

    private static UUID apurar(DSLContext d, String mes, UUID lancamento) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO apuramento_iva SELECT ?, ?, count(*) + 1, ?::uuid, 16, 0, -2, 4, 10, true, ?, now() FROM apuramento_iva WHERE periodo = ?", id, mes, lancamento, NINGUEM, mes);
        return id;
    }

    private static UUID fechar(DSLContext d, String mes, int versao) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO fecho_periodo VALUES (?, ?, ?, ?, '{}', true, NULL, ?, now())", id, mes, versao, apurar(d, mes, null), NINGUEM);
        return id;
    }

    /** Os valores de uma conta a pagar que se querem experimentar, em SQL. */
    private static String conta(String valor, String base, String iva, String origemTipo, String origem, String documento, String documentoData, String aquisicao) {
        return String.join(", ", valor, base, iva, origemTipo, origem, documento, documentoData, aquisicao);
    }

    private static UUID dever(DSLContext d, String valores) {
        if (!valores.contains(",")) valores = conta(valores, "NULL", "NULL", "NULL", "NULL", "NULL", "NULL", "NULL");
        var id = UUID.randomUUID();
        d.execute("INSERT INTO serie_documento (id, tipo, prefixo, ano) VALUES (gen_random_uuid(), 'CONTA_PAGAR', 'CP', 2027) ON CONFLICT DO NOTHING");
        d.execute("INSERT INTO conta_pagar (id, serie, sequencia, numero, fornecedor, fornecedor_nome, fornecedor_nuit, descricao, conta_debito, data_emissao, data_vencimento, lancamento, criada_por, criada_em,"
            + " valor, base, iva, origem_tipo, origem_id, documento_numero, documento_data, tipo_aquisicao) SELECT ?, s.id, n, 'CP/2027/' || n, ?, 'F', '400000001', 'x', '211', now(), now(), ?, ?, now(), "
            + valores + " FROM serie_documento s, (SELECT count(*) + 1 AS n FROM conta_pagar) c WHERE s.tipo = 'CONTA_PAGAR'", id, FORNECEDOR, lancar(d, MES), NINGUEM);
        return id;
    }

    private static void cancelar(DSLContext d, UUID conta) {
        d.execute("INSERT INTO conta_pagar_cancelamento VALUES (?, 'x', ?, ?, now())", conta, lancar(d, MES), NINGUEM);
    }

    private static void pagar(DSLContext d, UUID serie, int numero, UUID conta, String valor) {
        d.execute("INSERT INTO pagamento_fornecedor (id, serie, sequencia, numero, conta, valor, pago_em, meio, sessao_caixa, lancamento, autor, registado_em) VALUES (gen_random_uuid(), ?, ?, 'PAG/2027/' || ?, ?, ?::numeric,"
            + " now(), 'DINHEIRO', gen_random_uuid(), ?, ?, now())", serie, numero, numero, conta, valor, lancar(d, MES), NINGUEM);
    }

    private static void movimento(DSLContext d, String tipo, String documento, String documentoId, String custo) {
        d.execute("INSERT INTO movimento_stock (id, pedido, produto, armazem, tipo, quantidade, documento_tipo, documento_id, custo_unitario, criado_por, criado_em) VALUES (gen_random_uuid(), gen_random_uuid(), ?, ?, ?, 1, ?, "
            + documentoId + ", " + custo + ", ?, now())", PRODUTO, ARMAZEM, tipo, documento, NINGUEM);
    }

    /** Dez unidades a 1,00, sem IVA. */
    private static UUID requisitar(DSLContext d, UUID serie, int numero) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO requisicao_compra (id, serie, sequencia, numero, data, solicitante, solicitante_nome, departamento, prioridade, justificacao, total, estado, criada_em)"
            + " VALUES (?, ?, ?, 'REQ/2027/' || ?, now(), ?, 'x', 'x', 'MEDIA', 'para a prova', 10, 'APROVADA', now())", id, serie, numero, numero, NINGUEM);
        return id;
    }

    private static UUID encomendar(DSLContext d, UUID serie, int numero) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO pedido_compra (id, serie, sequencia, numero, data, fornecedor, subtotal, desconto, iva, total, condicoes_pagamento, prazo_entrega_dias, entrega_prevista, endereco_entrega, estado, criado_por, criado_em)"
            + " VALUES (?, ?, ?, 'PC/2027/' || ?, now(), ?, 10, 0, 0, 10, 'x', 1, now(), 'x', 'EM_TRANSITO', ?, now())", id, serie, numero, numero, FORNECEDOR, NINGUEM);
        d.execute("INSERT INTO pedido_compra_linha VALUES (?, 1, ?, 'x', 'UN', 10, 1, 0, 0, 10, NULL)", id, PRODUTO);
        return id;
    }

    private static UUID receber(DSLContext d, UUID pedido) {
        var id = UUID.randomUUID();
        d.execute("INSERT INTO recepcao_compra VALUES (?, ?, now(), ?, NULL, NULL, ?, 'x', now())", id, pedido, ARMAZEM, NINGUEM);
        return id;
    }

    private static void linha(DSLContext d, UUID recepcao, int ordem, UUID pedido, String recebida, String aceite, String rejeitada) {
        d.execute("INSERT INTO recepcao_compra_linha VALUES (?, ?, ?, 1, ?::numeric, ?::numeric, ?::numeric, NULL, NULL)", recepcao, ordem, pedido, recebida, aceite, rejeitada);
    }

    // — ferramentas

    private static class Desfazer extends RuntimeException {}

    /** Verifica no fim o que a base só verifica ao gravar, e desfaz. */
    private void desfeita(java.util.function.Consumer<DSLContext> caso) {
        try {
            bd.transaction(t -> {
                caso.accept(t.dsl());
                t.dsl().execute("SET CONSTRAINTS ALL IMMEDIATE");
                throw new Desfazer();
            });
        } catch (Desfazer e) {
            // era o que se queria
        }
    }

    private void recusa(String sql, String porque) {
        desfeita(d -> recusa(d, sql, porque));
    }

    private static void recusa(DSLContext d, String sql, String porque) {
        recusa(d, () -> d.execute(sql), porque);
    }

    /** Num ponto de retorno, para a transacção continuar. */
    private static void recusa(DSLContext d, Runnable pedido, String porque) {
        d.execute("SAVEPOINT antes");
        assertThatThrownBy(pedido::run).hasMessageContaining(porque);
        d.execute("ROLLBACK TO SAVEPOINT antes");
    }

    private static DSLContext ligar(String base) {
        return DSL.using(BaseDadosTeste.url(base), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"));
    }

    private static void migrar(String base, MigrationVersion ate) {
        Flyway.configure().dataSource(BaseDadosTeste.url(base), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE")).target(ate).load().migrate();
    }
}
