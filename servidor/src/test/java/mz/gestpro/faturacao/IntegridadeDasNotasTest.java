package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.FATURA_ALTERADA;
import static mz.gestpro.contratos.CodigoErro.SERIE_INCOMPLETA;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=integridade-das-notas") // estraga as cadeias
@TestMethodOrder(MethodOrderer.MethodName.class)
class IntegridadeDasNotasTest extends CenarioComDinheiro {
    private void asEscondidas(String... comandos) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            for (var sql : comandos) assertThat(t.dsl().execute(sql)).as(sql).isPositive();
        });
    }

    private List<String> falhas() {
        return pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas").valueStream().map(f -> f.get("numero").asString() + " " + f.get("motivo").asString()).toList();
    }

    @Override
    @AfterEach
    void tudoIntacto() {} // aqui é de propósito que não fica

    @Test
    void apanhaCadaColunaAlteradaNumaNota() {
        var fatura = emitida(fatura());
        var credito = creditada(nota(fatura.texto("id")));
        var debito = debitada(debito("fatura", fatura.texto("id")));
        assertThat(falhas()).isEmpty();
        var comuns = List.of("motivo = 'x'", "fatura_numero = 'FAT/2027/000099'", "fatura = gen_random_uuid()", "cliente_nome = 'Outro'", "cliente_nuit = '123456789'", "cliente_morada = 'Beira'", "emitente_nome = 'Outra'",
            "emitente_nuit = '123456789'", "emitente_contacto = ''", "emitida_por = gen_random_uuid()", "emitida_em = emitida_em + interval '1 second'", "data_emissao = data_emissao + interval '1 second'",
            "hash = repeat('0', 64)", "hash_completo = repeat('0', 64)");
        alterar("nota_credito", "/notas-credito/", credito, comuns);
        alterar("nota_debito", "/notas-debito/", debito, comuns);
        alterar("nota_debito", "/notas-debito/", debito, List.of("natureza = 'OUTRO'", "conta_credito = '782'"));
        for (var mudanca : List.of("descricao = 'x'", "fatura_ordem = 1", "conta_vendas = '712'", "produto = gen_random_uuid()", "ordem = 5")) alterarLinha("nota_credito_linha", credito, mudanca);
        for (var mudanca : List.of("descricao = 'x'", "ordem = 5")) alterarLinha("nota_debito_linha", debito, mudanca);
    }

    private void alterar(String tabela, String caminho, R nota, List<String> mudancas) {
        for (var mudanca : mudancas) mudarERepor(tabela, "id", nota, mudanca, () ->
            assertThat(pedir("GET", caminho + nota.texto("id") + "/pdf", admin, null).codigo()).as(mudanca).isEqualTo(FATURA_ALTERADA));
    }

    private void alterarLinha(String tabela, R nota, String mudanca) {
        mudarERepor(tabela, "nota", nota, mudanca, () -> {});
    }

    private void mudarERepor(String tabela, String chave, R nota, String mudanca, Runnable enquanto) {
        var coluna = mudanca.substring(0, mudanca.indexOf(' '));
        var qual = " WHERE " + chave + " = '" + nota.texto("id") + "'";
        var valor = bd.fetchSingle("SELECT " + coluna + "::text FROM " + tabela + qual).get(0, String.class);
        asEscondidas("UPDATE " + tabela + " SET " + mudanca + qual);
        assertThat(falhas()).as(tabela + ": " + mudanca).containsExactly(nota.texto("numero") + " HASH_NAO_BATE");
        enquanto.run();
        asEscondidas("UPDATE " + tabela + " SET " + coluna + " = " + (valor == null ? "NULL" : "'" + valor + "'") + qual);
        assertThat(falhas()).isEmpty();
    }

    /** Não têm hash, mas têm lançamento: confere-se nos dois sentidos. */
    @Test
    void apanhaORecebimentoAAnulacaoEOCancelamentoApagados() {
        var fatura = emitida(fatura("linhas", List.of(linha("quantidade", "3", "precoUnitario", "100"))));
        var outra = emitida(fatura());
        var r = recebido(fatura.texto("id"), recebimento("100")).texto("id");
        var anulado = recebido(fatura.texto("id"), recebimento("10")).texto("id");
        assertThat(pedir("POST", "/recebimentos/" + anulado + "/anulacao", admin, Map.of("motivo", "Engano no valor", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        var debito = debitada(debito());
        var credito = creditada(nota(fatura.texto("id")));
        for (var c : List.of("credito/" + credito.texto("id"), "debito/" + debito.texto("id")))
            assertThat(pedir("POST", "/notas-" + c + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")).estado()).isEqualTo(200);
        var recebidoDebito = debitada(debito());
        var rd = pedir("POST", "/notas-debito/" + recebidoDebito.texto("id") + "/recebimentos", admin, recebimento("116")).texto("id");
        var partida = creditada(nota(fatura.texto("id")));
        recebido(fatura.texto("id"), recebimento("132")); // 348 - 100 - 116 por liquidar
        assertThat(falhas()).isEmpty();

        apagarERepor("recebimento", "id", r, fatura.texto("numero"));
        apagarERepor("recebimento", "id", rd, recebidoDebito.texto("numero"));
        apagarERepor("recebimento_anulacao", "recebimento", anulado, fatura.texto("numero"));
        apagarERepor("nota_credito_cancelamento", "nota", credito.texto("id"), credito.texto("numero"));
        apagarERepor("nota_debito_cancelamento", "nota", debito.texto("id"), debito.texto("numero"));
        // Ao contrário: o recebimento ficou e o lançamento não bate com ele.
        var qual = " WHERE id = '" + r + "'";
        asEscondidas("UPDATE recebimento SET valor = 99" + qual);
        assertThat(falhas()).containsExactly(fatura.texto("numero") + " LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE recebimento SET valor = 100, fatura = '" + outra.texto("id") + "'" + qual);
        assertThat(falhas()).as("passado para outra factura").containsExactly(outra.texto("numero") + " LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE recebimento SET fatura = '" + fatura.texto("id") + "', lancamento = gen_random_uuid()" + qual);
        assertThat(falhas()).as("sem o seu lançamento").containsExactly(fatura.texto("numero") + " LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE recebimento SET lancamento = (SELECT id FROM lancamento WHERE documento_id = '" + r + "')" + qual);
        assertThat(falhas()).isEmpty();

        // De uma nota abatida em parte e devolvida em parte, a falta de uma das duas vê-se na soma.
        var mista = faturaDe116();
        recebido(mista, recebimento("66"));
        var n = creditada(nota(mista));
        assertThat(liquidar(n.texto("id"), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(falhas()).isEmpty();
        var abatida = bd.fetchSingle("SELECT id::text FROM nota_credito_liquidacao WHERE forma = 'COMPENSACAO' AND nota = '" + n.texto("id") + "'").get(0, String.class);
        apagarERepor("nota_credito_liquidacao", "id", abatida, n.texto("numero"));
        assertThat(partida.estado()).isEqualTo(201);
    }

    private void apagarERepor(String tabela, String chave, String id, String acusado) {
        bd.execute("CREATE TABLE guardada AS SELECT * FROM " + tabela + " WHERE " + chave + " = '" + id + "'");
        asEscondidas("DELETE FROM " + tabela + " WHERE " + chave + " = '" + id + "'");
        assertThat(falhas()).as(tabela).containsExactly(acusado + " LANCAMENTO_NAO_BATE");
        asEscondidas("INSERT INTO " + tabela + " SELECT * FROM guardada");
        bd.execute("DROP TABLE guardada");
        assertThat(falhas()).isEmpty();
    }

    @Test
    void osOutrosLancamentosDeUmaNotaSoPassamSeBateremCerto() {
        var fatura = faturaDe116();
        recebido(fatura, recebimento("116"));
        var nota = creditada(nota(fatura));
        assertThat(liquidar(nota.texto("id"), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(falhas()).as("recebimento e devolução não são segundas emissões").isEmpty();
        var qual = " WHERE nota = '" + nota.texto("id") + "'";
        asEscondidas("UPDATE nota_credito_liquidacao SET valor = 115" + qual);
        assertThat(falhas()).containsExactly(nota.texto("numero") + " LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE nota_credito_liquidacao SET valor = 116" + qual);

        var numero = nota.texto("numero");
        asEscondidas("UPDATE nota_credito SET total = 117, subtotal = 101" + " WHERE id = '" + nota.texto("id") + "'");
        assertThat(falhas()).containsExactlyInAnyOrder(numero + " TOTAIS_NAO_BATEM", numero + " LANCAMENTO_NAO_BATE", numero + " HASH_NAO_BATE");
        asEscondidas("UPDATE nota_credito SET total = 116, subtotal = 100" + " WHERE id = '" + nota.texto("id") + "'");
        assertThat(falhas()).isEmpty();

        asEscondidas("DELETE FROM nota_credito_linha" + qual, "DELETE FROM nota_credito WHERE id = '" + nota.texto("id") + "'");
        assertThat(falhas()).contains(numero + " NUMERO_EM_FALTA", numero + " FATURA_EM_FALTA");
        assertThat(creditar(nota(faturaDe116())).codigo()).as("não se encadeia no vazio").isEqualTo(SERIE_INCOMPLETA);
    }
}
