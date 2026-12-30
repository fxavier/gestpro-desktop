package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=integridade") // estraga a cadeia
class IntegridadeTest extends CenarioDeFaturacao {
    @Autowired Integridade integridade;

    /** O que faria quem tem a palavra-passe da base: desliga os triggers e mexe. */
    private void asEscondidas(String... comandos) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            for (var sql : comandos) assertThat(t.dsl().execute(sql)).as(sql).isPositive();
        });
    }

    private List<String> falhas() {
        var r = pedir("GET", "/faturas/integridade", admin, null).corpo();
        return r.get("falhas").valueStream().map(f -> f.get("numero").asString().substring(9) + " " + f.get("motivo").asString()).toList();
    }

    @Test
    void apanhaCadaAlteracaoFeitaComOsTriggersDesligados() {
        for (int i = 0; i < 8; i++) emitida(fatura());
        assertThat(falhas()).isEmpty();
        var numero = " WHERE numero = 'FAT/2027/00000";

        asEscondidas("UPDATE fatura SET cliente_nuit = '999999999'" + numero + "2'");
        assertThat(falhas()).as("as seguintes não são acusadas").containsExactly("000002 HASH_NAO_BATE");

        asEscondidas("UPDATE fatura_linha SET descricao = 'Outra coisa' WHERE ordem = 0 AND fatura = (SELECT id FROM fatura" + numero + "3')");
        assertThat(falhas()).containsExactly("000002 HASH_NAO_BATE", "000003 HASH_NAO_BATE");

        asEscondidas("DELETE FROM fatura_linha WHERE ordem = 1 AND fatura = (SELECT id FROM fatura" + numero + "4')");
        assertThat(falhas()).contains("000004 TOTAIS_NAO_BATEM", "000004 HASH_NAO_BATE").hasSize(4);

        asEscondidas("DELETE FROM fatura_linha WHERE fatura = (SELECT id FROM fatura" + numero + "6')", "DELETE FROM fatura" + numero + "6'");
        assertThat(falhas()).as("um buraco a meio, e o lançamento que ficou").contains("000006 NUMERO_EM_FALTA", "000006 FATURA_EM_FALTA", "000007 HASH_NAO_BATE").hasSize(7);

        asEscondidas("DELETE FROM fatura_linha WHERE fatura = (SELECT id FROM fatura" + numero + "8')", "DELETE FROM fatura" + numero + "8'");
        assertThat(falhas()).as("a última também se dá por falta").contains("000008 NUMERO_EM_FALTA", "000008 FATURA_EM_FALTA").hasSize(9);
        asEscondidas("UPDATE serie_documento SET proximo_numero = 8");
        assertThat(falhas()).as("mesmo que se recue a série").contains("000008 FATURA_EM_FALTA").hasSize(8);

        asEscondidas("UPDATE partida SET valor = valor + 1 WHERE conta = '711' AND lancamento = (SELECT lancamento FROM fatura" + numero + "7')");
        assertThat(falhas()).contains("000007 LANCAMENTO_NAO_BATE").hasSize(9);
        assertThat(integridade.verificar(2)).as("o tamanho do lote não muda nada").isEqualTo(integridade.verificar(Integridade.LOTE));
    }
}
