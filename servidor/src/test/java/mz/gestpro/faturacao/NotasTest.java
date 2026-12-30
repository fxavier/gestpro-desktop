package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class NotasTest extends CenarioComDinheiro {
    @Test
    void creditaUmaLinhaComOPrecoATaxaEAContaDaFactura() throws Exception {
        var fatura = emitida(fatura());
        var pedido = nota(fatura.texto("id"), "linhas", List.of(aCreditar(1, "2"), aCreditar(0, "2.5")));
        var n = creditada(pedido).corpo();
        assertThat(n.get("numero").asString()).matches("NC/2027/[0-9]{6}");
        assertThat(campos(n, "estado", "fatura", "faturaNumero", "clienteNome", "motivo", "subtotal", "ivaTotal", "total"))
            .containsExactly("EMITIDA", fatura.texto("id"), fatura.texto("numero"), "Mercearia Central", "Artigo com defeito", "1713.75", "194.20", "1907.95");
        assertThat(n.get("linhas").valueStream().map(l -> String.join(" ", campos(l, "descricao", "quantidade", "precoUnitario", "taxaIva", "subtotal", "iva"))).toList())
            .containsExactly("Livro escolar 2.0000 250.00 0 500.00 0.00", "Cimento 50 kg 2.5000 485.50 0.16 1213.75 194.20");
        assertThat(lancamento(n.get("lancamento").asString())).containsExactly("VD VENDA NotaCredito Nota de crédito " + n.get("numero").asString(), "711 DEBITO 1713.75", "411 CREDITO 1907.95", "44331 DEBITO 194.20");
        assertThat(emAberto(fatura.texto("id"))).as("só a liquidação abate").isEqualTo("6381.80");
        assertThat(pedir("GET", "/notas-credito/" + pedido.get("id"), admin, null).corpo()).isEqualTo(n);
        var lista = pedir("GET", "/notas-credito?fatura=" + fatura.texto("id") + "&pesquisa=" + url("mercearia"), admin, null).corpo();
        assertThat(lista.get("total").asInt()).isEqualTo(1);
        assertThat(campos(lista.get("itens").get(0), "id", "estado")).containsExactly(n.get("id").asString(), "EMITIDA");
        assertThat(pedir("GET", "/notas-credito?pesquisa=" + url("não há"), admin, null).corpo().get("itens")).isEmpty();
        try (var pdf = Loader.loadPDF(pedirBytes("/notas-credito/" + pedido.get("id") + "/pdf", admin).corpo())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Nota de crédito", n.get("numero").asString(), "Refere-se à factura " + fatura.texto("numero"), "Artigo com defeito").doesNotContain("Vencimento");
        }
    }

    /** 3 × 33,33 menos 0,10 a 16%: 99,89 e 15,98, que não se dividem por três. */
    @Test
    void linhaALinhaAteNaoSobrarNadaEAUltimaLevaOResto() {
        var fatura = emitida(fatura("linhas", List.of(linha("quantidade", "3", "precoUnitario", "33.33", "desconto", "0.10")))).texto("id");
        var feitas = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            var l = creditada(nota(fatura)).corpo().get("linhas").get(0);
            feitas.add(String.join(" ", campos(l, "desconto", "subtotal", "iva")));
        }
        assertThat(feitas).containsExactly("0.03 33.30 5.33", "0.03 33.30 5.33", "0.04 33.29 5.32");
        recusa(NC_EXCEDE_FATURA, () -> creditar(nota(fatura, "linhas", List.of(aCreditar(0, "0.0001")))));
    }

    @Test
    void aSomaDasNotasNuncaPassaDaLinhaMesmoComParcelasMinusculas() {
        // Cada uma arredonda 0,0051 para um cêntimo: sem travão, a terceira já passava dos 0,02 da linha.
        var fatura = emitida(fatura("linhas", List.of(linha("quantidade", "4", "precoUnitario", "0.01", "desconto", "0.02")))).texto("id");
        var total = BigDecimal.ZERO;
        for (int i = 0; i < 4; i++) {
            var r = creditar(nota(fatura));
            if (r.estado() == 201) total = total.add(d(r.texto("total")));
            else assertThat(r.codigo()).isEqualTo(NC_EXCEDE_FATURA);
        }
        assertThat(total).isLessThanOrEqualTo(d(pedir("GET", "/faturas/" + fatura, admin, null).texto("total")));
    }

    @Test
    void cadaRecusaTemOSeuCodigoENaoDeixaRasto() {
        var fatura = emitida(fatura()).texto("id");
        recusa(NC_EXCEDE_FATURA, () -> creditar(nota(fatura, "linhas", List.of(aCreditar(0, "10.0001")))));
        recusa(NOTA_ANTERIOR_A_FATURA, () -> creditar(nota(fatura, "dataEmissao", em("2027-01-14T21:59:59Z"))));
        recusa(NAO_ENCONTRADO, () -> creditar(nota(UUID.randomUUID().toString())));
        recusa(NAO_ENCONTRADO, () -> creditar(nota(fatura, "linhas", List.of(aCreditar(2, "1")))));
        recusa(PEDIDO_INVALIDO, () -> creditar(nota(fatura, "linhas", List.of(aCreditar(0, "1"), aCreditar(0, "2")))));
        for (var errado : List.<Map<String, Object>>of(nota(fatura, "motivo", "   "), nota(fatura, "motivo", ""), nota(fatura, "motivo", "x".repeat(501)), nota(fatura, "motivo", "a\0b"), nota(fatura, "linhas", List.of()),
            nota(fatura, "linhas", List.of(aCreditar(0, "0"))), nota(fatura, "linhas", List.of(aCreditar(-1, "1"))), nota(fatura, "linhas", Collections.nCopies(201, aCreditar(0, "1"))), nota(fatura, "moeda", "USD"),
            nota(fatura, "dataEmissao", "1999-01-01T00:00:00Z")))
            recusa(PEDIDO_INVALIDO, () -> creditar(errado));
        recusa(PEDIDO_INVALIDO, () -> creditar(nota(fatura, "dataEmissao", em("2027-01-15T22:00:00Z")))); // já é amanhã em Maputo
        // O mesmo dia de Maputo, a uma hora anterior à da fatura, passa: comparam-se dias.
        creditada(nota(fatura, "dataEmissao", em("2027-01-14T22:00:00Z")));
    }

    @Test
    void duasAoMesmoTempoSobreAMesmaLinhaNaoCreditamDuasVezes() throws Exception {
        var fatura = faturaDe116();
        var estados = aoMesmoTempo(6, i -> creditar(nota(fatura)));
        assertThat(estados.stream().filter(r -> r.estado() == 201)).hasSize(1);
        assertThat(estados.stream().filter(r -> r.estado() != 201)).allSatisfy(r -> assertThat(r.codigo()).isEqualTo(NC_EXCEDE_FATURA));
    }

    @Test
    void repetirDevolveAMesmaEComOutrosDadosRecusa() throws Exception {
        var fatura = emitida(fatura()).texto("id");
        var credito = nota(fatura);
        var primeira = creditada(credito).corpo();
        assertThat(creditada(credito).corpo()).isEqualTo(primeira);
        assertThat(creditada(com(credito, "linhas", List.of(aCreditar(0, "1.0000")))).corpo()).as("a mesma quantidade").isEqualTo(primeira);
        for (var outro : List.<Map<String, Object>>of(com(credito, "motivo", "Outro motivo"), com(credito, "linhas", List.of(aCreditar(0, "2"))), com(credito, "linhas", List.of(aCreditar(1, "1"))),
            com(credito, "dataEmissao", INICIO.plusMillis(1)), com(credito, "fatura", faturaDe116())))
            recusa(OPERACAO_JA_REGISTADA, () -> creditar(outro));
        var simultaneo = nota(fatura);
        assertThat(aoMesmoTempo(8, i -> creditada(simultaneo).texto("numero"))).containsOnly(creditada(simultaneo).texto("numero"));

        var debito = debito();
        var nd = debitada(debito).corpo();
        assertThat(debitada(debito).corpo()).isEqualTo(nd);
        for (var outro : List.<Map<String, Object>>of(com(debito, "motivo", "Outro motivo"), com(debito, "natureza", "PENALIZACAO"), com(debito, "contaCredito", "782"), com(debito, "cliente", criarCliente())))
            recusa(OPERACAO_JA_REGISTADA, () -> debitar(outro));
        var dois = debito();
        assertThat(aoMesmoTempo(8, i -> debitada(dois).texto("numero"))).containsOnly(debitada(dois).texto("numero"));
    }

    @Test
    void cancelarUmaNotaDeCreditoDesfazOLancamentoEDevolveAQuantidade() {
        var fatura = faturaDe116();
        var n = creditada(nota(fatura));
        recusa(NC_EXCEDE_FATURA, () -> creditar(nota(fatura)));
        relogio.agora = INICIO.plusSeconds(240);
        assertThat(campos(cancelar("credito", n.texto("id")).corpo(), "estado", "total")).containsExactly("CANCELADA", "116.00");
        var contrario = lancamentosDe(n.texto("lancamento"));
        assertThat(lancamento(contrario.getFirst())).containsExactly("VD VENDA Lancamento ESTORNO: Nota de crédito " + n.texto("numero"), "711 CREDITO 100.00", "411 DEBITO 116.00", "44331 CREDITO 16.00");
        assertThat(bd.fetchSingle("SELECT estorna::text || ' ' || (data = '2027-01-15T09:04:00Z') FROM lancamento WHERE id = '" + contrario.getFirst() + "'").get(0)).isEqualTo(n.texto("lancamento") + " true");
        assertThat(bd.fetchSingle("SELECT operacao || ' ' || (depois ->> 'motivo') FROM registo_auditoria WHERE entidade = 'nota_credito' AND entidade_id = '" + n.texto("id") + "'").get(0)).isEqualTo("CANCELAR Emitida por engano");
        recusa(NOTA_JA_TERMINADA, () -> cancelar("credito", n.texto("id")));
        recusa(NOTA_JA_TERMINADA, () -> liquidar(n.texto("id"), Map.of()));
        recusa(NAO_ENCONTRADO, () -> cancelar("credito", UUID.randomUUID().toString()));
        recusa(PEDIDO_INVALIDO, () -> pedir("POST", "/notas-credito/" + n.texto("id") + "/cancelamento", admin, Map.of("motivo", "abcd")));
        assertThat(creditada(nota(fatura)).texto("total")).as("pode creditar-se outra vez").isEqualTo("116.00");
    }

    R cancelar(String qual, String id) {
        return pedir("POST", "/notas-" + qual + "/" + id + "/cancelamento", admin, Map.of("motivo", "Emitida por engano"));
    }

    @Test
    void aNotaDeDebitoCreditaAContaDaNatureza() throws Exception {
        var fatura = emitida(fatura());
        var n = debitada(debito("fatura", fatura.texto("id"))).corpo();
        assertThat(n.get("numero").asString()).matches("ND/2027/[0-9]{6}");
        assertThat(campos(n, "estado", "natureza", "contaCredito", "faturaNumero", "subtotal", "ivaTotal", "total", "cliente"))
            .containsExactly("EMITIDA", "JUROS_MORA", "781", fatura.texto("numero"), "100.00", "16.00", "116.00", cliente);
        assertThat(lancamento(n.get("lancamento").asString())).containsExactly("VD VENDA NotaDebito Nota de débito " + n.get("numero").asString(), "411 DEBITO 116.00", "781 CREDITO 100.00", "44331 CREDITO 16.00");
        try (var pdf = Loader.loadPDF(pedirBytes("/notas-debito/" + n.get("id").asString() + "/pdf", admin).corpo())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Nota de débito", "Refere-se à factura " + fatura.texto("numero"), "Atraso de 30 dias");
        }

        var solta = debitada(debito("natureza", "PENALIZACAO", "linhas", List.of(Map.of("descricao", "Multa", "quantidade", "1", "precoUnitario", "50", "desconto", "0", "taxaIva", "0", "motivoIsencao", "Fora do âmbito")))).corpo();
        assertThat(campos(solta, "contaCredito", "fatura", "faturaNumero", "total")).containsExactly("769", null, null, "50.00");
        assertThat(lancamento(solta.get("lancamento").asString()).subList(1, 3)).containsExactly("411 DEBITO 50.00", "769 CREDITO 50.00");
        assertThat(pedirBytes("/notas-debito/" + solta.get("id").asString() + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(debitada(debito("natureza", "ACERTO_PRECO")).texto("contaCredito")).isEqualTo("711");
        assertThat(debitada(debito("natureza", "OUTRO", "contaCredito", "782")).texto("contaCredito")).isEqualTo("782");
        var lista = pedir("GET", "/notas-debito?cliente=" + cliente, admin, null).corpo();
        assertThat(lista.get("total").asInt()).isEqualTo(4);
        assertThat(pedir("GET", "/notas-debito?cliente=" + criarCliente(), admin, null).corpo().get("total").asInt()).isZero();
    }

    @Test
    void cadaRecusaDaNotaDeDebitoTemOSeuCodigo() {
        recusa(CONTA_CREDITO_INVALIDA, () -> debitar(debito("natureza", "OUTRO")));
        recusa(CONTA_CREDITO_INVALIDA, () -> debitar(debito("natureza", "DESPESAS_REPERCUTIDAS", "contaCredito", "711")));
        recusa(CONTA_CREDITO_INVALIDA, () -> debitar(debito("contaCredito", "78")));
        recusa(CONTA_CREDITO_INVALIDA, () -> debitar(debito("contaCredito", "7999")));
        recusa(PEDIDO_INVALIDO, () -> debitar(debito("contaCredito", "411")));
        recusa(PEDIDO_INVALIDO, () -> debitar(debito("natureza", "BRINDE")));
        recusa(NAO_ENCONTRADO, () -> debitar(debito("cliente", UUID.randomUUID())));
        recusa(NAO_ENCONTRADO, () -> debitar(debito("fatura", UUID.randomUUID())));
        recusa(CLIENTE_TECNICO, () -> debitar(debito("cliente", mz.gestpro.nucleo.Clientes.CONSUMIDOR_FINAL)));
        var deOutro = faturaDe116();
        recusa(NOTA_ANTERIOR_A_FATURA, () -> debitar(debito("fatura", deOutro, "dataEmissao", em("2027-01-14T21:59:59Z"))));
        recusa(PEDIDO_INVALIDO, () -> debitar(debito("dataEmissao", em("2027-01-15T22:00:00Z"))));
        var outro = criarCliente();
        recusa(FATURA_DE_OUTRO_CLIENTE, () -> debitar(debito("fatura", deOutro, "cliente", outro)));
        Map<String, Object> linha = Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16");
        recusa(TAXA_IVA_SEM_VIGENCIA, () -> debitar(debito("linhas", List.of(com(linha, "taxaIva", "0.17")))));
        recusa(MOTIVO_ISENCAO_EM_FALTA, () -> debitar(debito("linhas", List.of(com(linha, "taxaIva", "0")))));
        recusa(DESCONTO_EXCEDE_A_LINHA, () -> debitar(debito("linhas", List.of(com(linha, "desconto", "100.01")))));
        recusa(PEDIDO_INVALIDO, () -> debitar(debito("linhas", List.of(com(linha, "desconto", "100")))));
        recusa(PEDIDO_INVALIDO, () -> debitar(debito("linhas", List.of(com(linha, "produto", UUID.randomUUID())))));
        assertThat(pedir("DELETE", "/clientes/" + outro + "/activacao", admin, null).estado()).isEqualTo(204);
        debitada(debito("cliente", outro));
        debitada(debito("dataEmissao", em("2027-01-15T21:59:59Z"))); // mais tarde, mas ainda hoje
    }

    @Test
    void aMaiorNotaQueOContratoDeixaPassa() {
        var fatura = emitida(fatura("linhas", Collections.nCopies(200, linha("quantidade", "2")))).texto("id");
        var linhas = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 200; i++) linhas.add(aCreditar(i, "1"));
        assertThat(creditada(nota(fatura, "motivo", "語".repeat(500), "linhas", linhas)).corpo().get("linhas")).hasSize(200);
        var maior = Map.of("descricao", "語".repeat(500), "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0", "motivoIsencao", "語".repeat(500));
        assertThat(debitada(debito("linhas", Collections.nCopies(200, maior))).corpo().get("linhas")).hasSize(200);
    }

    @Test
    void aBaseNaoDeixaAlterarApagarNemAcrescentar() {
        var fatura = emitida(fatura()).texto("id");
        var credito = creditada(nota(fatura)).texto("id");
        var debito = debitada(debito()).texto("id");
        liquidar(credito, Map.of());
        var cancelada = creditada(nota(fatura)).texto("id");
        cancelar("credito", cancelada);
        cancelar("debito", debitada(debito()).texto("id"));
        var r = recebido(fatura, recebimento("1")).texto("id");
        pedir("POST", "/recebimentos/" + r + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa));
        for (var d : List.of("credito/" + credito, "debito/" + debito)) assertThat(pedirBytes("/notas-" + d + "/pdf", admin).estado()).isEqualTo(200);
        for (var t : List.of("nota_credito", "nota_credito_linha", "nota_credito_liquidacao", "nota_credito_cancelamento", "nota_credito_pdf", "nota_debito", "nota_debito_linha", "nota_debito_cancelamento",
            "nota_debito_pdf", "recebimento", "recebimento_anulacao")) {
            var coluna = bd.fetchSingle("SELECT column_name FROM information_schema.columns WHERE table_name = '" + t + "' ORDER BY ordinal_position LIMIT 1").get(0);
            assertThat(contar(t)).as(t).isPositive();
            for (var sql : List.of("UPDATE %1$s SET %2$s = %2$s", "DELETE FROM %1$s", "TRUNCATE %1$s CASCADE"))
                assertThatThrownBy(() -> bd.execute(sql.formatted(t, coluna))).as(sql + " " + t).hasMessageContaining("só aceita acréscimos");
        }
        // exigir_linhas_da_nota: uma linha a mais não passa do COMMIT.
        assertThatThrownBy(() -> bd.execute("INSERT INTO nota_credito_linha SELECT nota, 9, fatura, 1, produto, descricao, quantidade, preco_unitario, desconto, taxa_iva, motivo_isencao, subtotal, iva, total, conta_vendas FROM nota_credito_linha WHERE nota = '" + credito + "'"))
            .hasMessageContaining("As linhas da nota " + credito + " não batem");
        assertThatThrownBy(() -> bd.execute("INSERT INTO nota_debito_linha SELECT nota, 9, descricao, quantidade, preco_unitario, desconto, taxa_iva, motivo_isencao, subtotal, iva, total FROM nota_debito_linha WHERE nota = '" + debito + "'"))
            .hasMessageContaining("As linhas da nota " + debito + " não batem");
        // E uma nota sem as suas linhas também não.
        for (var t : List.of("nota_credito", "nota_debito"))
            assertThatThrownBy(() -> bd.execute(("INSERT INTO %1$s SELECT (jsonb_populate_record(n, jsonb_build_object('id', gen_random_uuid(), 'sequencia', 900000, 'numero', 'X', 'lancamento', "
                + "(SELECT id FROM lancamento WHERE id NOT IN (SELECT lancamento FROM %1$s) LIMIT 1)))).* FROM %1$s n LIMIT 1").formatted(t))).as(t).hasMessageContaining("As linhas da nota");
    }
}
