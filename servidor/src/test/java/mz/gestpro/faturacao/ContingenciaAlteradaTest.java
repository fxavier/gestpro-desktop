package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** O que faria quem tem a palavra-passe da base a uma factura registada do papel. */
@TestPropertySource(properties = "teste.contexto=contingencia-alterada") // estraga a cadeia
class ContingenciaAlteradaTest extends CenarioComDinheiro {
    @Autowired Integridade integridade;

    @Override
    @AfterEach
    void tudoIntacto() {} // aqui é de propósito que não fica

    private void asEscondidas(String... comandos) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            for (var sql : comandos) assertThat(t.dsl().execute(sql)).as(sql).isPositive();
        });
    }

    private List<String> falhas() {
        return pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas").valueStream().map(f -> f.get("numero").asString() + " " + f.get("motivo").asString()).toList();
    }

    private String registada(String numero) {
        var r = pedir("POST", "/faturas/contingencia", admin, Map.of("id", UUID.randomUUID(), "numero", numero, "cliente", cliente, "dataEmissao", "2027-01-10", "dataVencimento", "2027-02-09",
            "total", "116", "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100"))));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    /** Um só teste: cada passo estraga mais um pouco a mesma cadeia. */
    @Test
    void cadaAlteracaoSeDescobre() {
        var nossa = emitida(fatura());
        registada("A 1");
        var segunda = registada("A 2");
        var terceira = registada("A 3");
        var quarta = registada("A 4");
        var r = recebido(segunda, recebimento("16"));
        assertThat(falhas()).isEmpty();

        // Coluna a coluna, e volta tudo ao lugar.
        for (var mudanca : List.of("data_emissao = data_emissao - interval '1 day'", "cliente_nuit = '999999999'", "observacoes = 'x'", "emitida_por = gen_random_uuid()", "hash = repeat('0', 64)", "hash_completo = repeat('0', 64)")) {
            var coluna = mudanca.substring(0, mudanca.indexOf(' '));
            var valor = bd.fetchSingle("SELECT " + coluna + "::text FROM fatura WHERE id = '" + segunda + "'").get(0, String.class);
            asEscondidas("UPDATE fatura SET " + mudanca + " WHERE id = '" + segunda + "'");
            // Um hash mudado também acusa a seguinte, que se encadeou no que lá estava.
            assertThat(falhas()).as(mudanca).contains("A 2 HASH_NAO_BATE").allMatch(f -> f.endsWith("HASH_NAO_BATE"));
            asEscondidas("UPDATE fatura SET " + coluna + " = " + (valor == null ? "NULL" : "'" + valor + "'") + " WHERE id = '" + segunda + "'");
            assertThat(falhas()).as("reposto: " + mudanca).isEmpty();
        }

        // Outro número: não bate com o hash, nem com o recebimento que o cita.
        asEscondidas("UPDATE fatura SET numero = 'A 22' WHERE id = '" + segunda + "'");
        assertThat(falhas()).containsExactlyInAnyOrder("A 22 HASH_NAO_BATE", "A 22 LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE fatura SET numero = '2' WHERE id = '" + segunda + "'");
        assertThat(falhas()).as("«A 2» não cita «2»").containsExactlyInAnyOrder("2 HASH_NAO_BATE", "2 LANCAMENTO_NAO_BATE");
        asEscondidas("UPDATE fatura SET numero = 'A 2' WHERE id = '" + segunda + "'");

        // Dar-lhe uma série nossa fá-la sair desta cadeia e aparecer na outra, onde nunca coube.
        var serie = bd.fetchSingle("SELECT serie FROM fatura WHERE id = '" + nossa.texto("id") + "'").get(0, String.class);
        asEscondidas("UPDATE fatura SET serie = '" + serie + "' WHERE id = '" + terceira + "'");
        assertThat(falhas()).contains("A 3 HASH_NAO_BATE", "A 3 NUMERO_ACIMA_DO_ULTIMO", "CONTINGENCIA/0/000003 NUMERO_EM_FALTA");
        asEscondidas("UPDATE fatura SET serie = NULL WHERE id = '" + terceira + "'");
        assertThat(falhas()).isEmpty();

        // Apagar uma do meio, mesmo com o lançamento dela, deixa um buraco e a seguinte sem onde se encadear.
        var lancamento = bd.fetchSingle("SELECT lancamento FROM fatura WHERE id = '" + terceira + "'").get(0, String.class);
        asEscondidas("DELETE FROM fatura_linha WHERE fatura = '" + terceira + "'", "DELETE FROM fatura WHERE id = '" + terceira + "'");
        assertThat(falhas()).containsExactlyInAnyOrder("CONTINGENCIA/0/000003 NUMERO_EM_FALTA", "A 4 HASH_NAO_BATE", "A 3 FATURA_EM_FALTA");
        asEscondidas("DELETE FROM partida WHERE lancamento = '" + lancamento + "'", "DELETE FROM lancamento WHERE id = '" + lancamento + "'");
        assertThat(falhas()).containsExactlyInAnyOrder("CONTINGENCIA/0/000003 NUMERO_EM_FALTA", "A 4 HASH_NAO_BATE");
        assertThat(integridade.verificar(2)).as("o tamanho do lote não muda nada").isEqualTo(integridade.verificar(Integridade.LOTE));

        // A última só se descobre pelo lançamento: não há série que diga quantas eram.
        asEscondidas("DELETE FROM fatura_linha WHERE fatura = '" + quarta + "'", "DELETE FROM fatura WHERE id = '" + quarta + "'");
        assertThat(falhas()).containsExactly("A 4 FATURA_EM_FALTA");
        assertThat(r.estado()).isEqualTo(201);
    }

    /** Um papel pode acabar na forma de um número nosso: quem falta é ele, e não a nossa, que está sã. */
    @Test
    void umPapelApagadoNaoAcusaANossaFacturaComONumeroParecido() {
        var antes = falhas();
        var nossa = emitida(fatura()).texto("numero");
        var papel = registada("LOJA " + nossa);
        var lancamento = bd.fetchSingle("SELECT lancamento FROM fatura WHERE id = '" + papel + "'").get(0, String.class);
        asEscondidas("DELETE FROM fatura_linha WHERE fatura = '" + papel + "'", "DELETE FROM fatura WHERE id = '" + papel + "'");
        assertThat(falhas()).contains("LOJA " + nossa + " FATURA_EM_FALTA").doesNotContain(nossa + " FATURA_EM_FALTA");
        asEscondidas("DELETE FROM partida WHERE lancamento = '" + lancamento + "'", "DELETE FROM lancamento WHERE id = '" + lancamento + "'");
        assertThat(falhas()).isEqualTo(antes);

        assertThat(Integridade.numero("Devolução da nota de crédito NC/2027/000001 (anulação de FR/2027/000002)")).isEqualTo("NC/2027/000001");
        assertThat(Integridade.numero("Venda FR/2027/000002")).isEqualTo("FR/2027/000002");
    }

    /** Nas nossas, o número citado no histórico continua a ter de ser o do documento. */
    @Test
    void umRecebimentoQueCitaOutroNumeroDescobreSe() {
        var antes = falhas();
        var f = emitida(fatura());
        var lancamento = "'" + bd.fetchSingle("SELECT lancamento FROM recebimento WHERE id = '" + recebido(f.texto("id"), recebimento("1")).texto("id") + "'").get(0, String.class) + "'";
        assertThat(falhas()).isEqualTo(antes);
        for (var historico : List.of("Recebimento da factura FAT/2027/000999", "Recebimento da factura " + f.texto("numero") + "0", "Recebimento da factura 1" + f.texto("numero"), "Recebimento", "Recebimento " + f.texto("numero") + " da factura X")) {
            asEscondidas("UPDATE lancamento SET historico = '" + historico + "' WHERE id = " + lancamento);
            assertThat(falhas()).as(historico).contains(f.texto("numero") + " LANCAMENTO_NAO_BATE").hasSize(antes.size() + 1);
        }
        asEscondidas("UPDATE lancamento SET historico = 'Recebimento da factura " + f.texto("numero") + "' WHERE id = " + lancamento);
        assertThat(falhas()).isEqualTo(antes);
    }
}
