package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.FATURA_ALTERADA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static mz.gestpro.contratos.CodigoErro.SERIE_INCOMPLETA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=integridade") // estraga a cadeia
@TestMethodOrder(MethodOrderer.MethodName.class) // o que conta números corre primeiro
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

        asEscondidas("UPDATE serie_documento SET proximo_numero = 1");
        assertThat(falhas()).as("recuar a série não esconde nada").contains("000002 HASH_NAO_BATE", "000001 NUMERO_ACIMA_DO_ULTIMO", "000008 NUMERO_ACIMA_DO_ULTIMO").hasSize(12);
        assertThat(emitir(fatura()).codigo()).as("nem se emite por cima: o Registo externo está à frente").isEqualTo(SERIES_POR_CONFIRMAR);
        asEscondidas("UPDATE serie_documento SET proximo_numero = 2000000000");
        assertThat(falhas()).as("um salto enorme não enche a memória").contains("000002 HASH_NAO_BATE", "000009 NUMERO_EM_FALTA").hasSize(Integridade.MAXIMO);
        asEscondidas("UPDATE serie_documento SET proximo_numero = 9");

        // Aqui os triggers ficam ligados: a base aceita um lançamento novo que bata certo.
        var copia = "INSERT INTO lancamento SELECT (jsonb_populate_record(l, jsonb_build_object('id', '%1$s', 'numero', 900000))).* FROM lancamento l WHERE id = (SELECT lancamento FROM fatura" + numero + "5')";
        var partidas = "INSERT INTO partida SELECT (jsonb_populate_record(p, jsonb_build_object('lancamento', '%1$s'))).* FROM partida p WHERE lancamento = (SELECT lancamento FROM fatura" + numero + "5')";
        var id = UUID.randomUUID();
        bd.transaction(t -> { t.dsl().execute(copia.formatted(id)); t.dsl().execute(partidas.formatted(id)); });
        assertThat(falhas()).as("a mesma fatura lançada duas vezes").contains("000005 LANCAMENTO_NAO_BATE").hasSize(5);
        asEscondidas("DELETE FROM partida WHERE lancamento = '" + id + "'", "DELETE FROM lancamento WHERE id = '" + id + "'");

        asEscondidas("DELETE FROM fatura_linha WHERE fatura = (SELECT id FROM fatura" + numero + "6')", "DELETE FROM fatura" + numero + "6'");
        assertThat(falhas()).as("um buraco a meio, e o lançamento que ficou").contains("000006 NUMERO_EM_FALTA", "000006 FATURA_EM_FALTA", "000007 HASH_NAO_BATE").hasSize(7);
        assertThat(pedir("GET", "/faturas/" + bd.fetchSingle("SELECT id FROM fatura" + numero + "7'").get(0) + "/pdf", admin, null).codigo()).isEqualTo(SERIE_INCOMPLETA);

        asEscondidas("DELETE FROM fatura_linha WHERE fatura = (SELECT id FROM fatura" + numero + "8')", "DELETE FROM fatura" + numero + "8'");
        assertThat(falhas()).as("a última também se dá por falta").contains("000008 NUMERO_EM_FALTA", "000008 FATURA_EM_FALTA").hasSize(9);
        var antes = gravado();
        assertThat(emitir(fatura()).codigo()).as("não se encadeia no vazio").isEqualTo(SERIE_INCOMPLETA);
        assertThat(gravado()).isEqualTo(antes);
        asEscondidas("UPDATE serie_documento SET proximo_numero = 8");
        assertThat(falhas()).as("mesmo que se recue a série").contains("000008 FATURA_EM_FALTA").hasSize(8);

        asEscondidas("UPDATE partida SET valor = valor + 1 WHERE conta = '711' AND lancamento = (SELECT lancamento FROM fatura" + numero + "7')");
        assertThat(falhas()).contains("000007 LANCAMENTO_NAO_BATE").hasSize(9);
        assertThat(integridade.verificar(2)).as("o tamanho do lote não muda nada").isEqualTo(integridade.verificar(Integridade.LOTE));

        // Apagar o último e recuar a série: a base fica coerente, mas o Registo externo lembra-se dele.
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(pedir("POST", "/series/decisao", admin, Map.of("decisao", "CONTINUAR")).estado()).isEqualTo(204);
        assertThat(emitida(fatura()).texto("numero")).as("o 8 não volta a sair").isEqualTo("FAT/2027/000009");
    }

    /** Nem que se apaguem todos de uma vez: a falta do segundo hash é sempre uma alteração. */
    @Test
    void semSegundoHashNenhumaPassa() {
        var fatura = emitida(fatura()).texto("id");
        assertThatThrownBy(() -> asEscondidas("UPDATE fatura SET hash_completo = NULL WHERE id = '" + fatura + "'")).hasMessageContaining("hash_completo");
        var antes = falhas();
        bd.execute("CREATE TABLE hashes_guardados AS SELECT id AS fatura, hash_completo AS completo FROM fatura");
        bd.execute("ALTER TABLE fatura DROP CONSTRAINT IF EXISTS hash_completo_obrigatorio, ALTER hash_completo DROP NOT NULL");
        try {
            asEscondidas("UPDATE fatura SET hash_completo = NULL");
            assertThat(falhas().stream().filter(f -> f.endsWith("HASH_NAO_BATE"))).hasSize(contar("fatura"));
            assertThat(pedir("GET", "/faturas/" + fatura + "/pdf", admin, null).codigo()).isEqualTo(FATURA_ALTERADA);
        } finally {
            asEscondidas("UPDATE fatura SET hash_completo = completo FROM hashes_guardados WHERE fatura.id = hashes_guardados.fatura");
            bd.execute("ALTER TABLE fatura ADD CONSTRAINT hash_completo_obrigatorio CHECK (hash_completo IS NOT NULL)");
            bd.execute("DROP TABLE hashes_guardados");
        }
        assertThat(falhas()).isEqualTo(antes);
    }

    /** O relógio do sistema dá nanossegundos e a base guarda microssegundos: o segundo hash cobre o que ficou guardado. */
    @Test
    void horaDaEmissaoEntraNoHashComoABaseAGuarda() {
        var antes = falhas();
        relogio.agora = INICIO.plusNanos(1_700);
        emitida(fatura());
        assertThat(falhas()).isEqualTo(antes);
    }

    /** Sem isto, uma emissão a meio da verificação dava falhas que não existem. */
    @Test
    void oQueMudaAMeioDaVerificacaoNaoSeVe() throws Exception {
        var antes = falhas();
        var emitida = emitida(fatura()).texto("id");
        assertThat(falhas()).isEqualTo(antes);
        try (var fio = Executors.newSingleThreadExecutor()) {
            var aMeio = new AtomicReference<Future<List<String>>>();
            bd.transaction(t -> {
                t.dsl().execute("SET LOCAL session_replication_role = replica");
                t.dsl().execute("LOCK TABLE fatura_linha"); // a verificação já leu os lançamentos e fica aqui à espera
                aMeio.set(fio.submit(this::falhas));
                for (int i = 0; t.dsl().fetchCount(DSL.table("pg_locks"), DSL.condition("NOT granted AND relation = 'fatura_linha'::regclass")) == 0; i++) {
                    assertThat(i).as("a verificação não chegou às linhas").isLessThan(500);
                    Thread.sleep(20);
                }
                t.dsl().execute("UPDATE fatura_linha SET descricao = 'Outra coisa' WHERE ordem = 0 AND fatura = '" + emitida + "'");
            });
            assertThat(aMeio.get().get()).isEqualTo(antes);
        }
        assertThat(falhas()).hasSize(antes.size() + 1);
        asEscondidas("UPDATE fatura_linha SET descricao = 'Cimento 50 kg' WHERE ordem = 0 AND fatura = '" + emitida + "'");
    }

    /** O que o hash do gespro não cobre, coluna a coluna: só o segundo hash dá por isso. */
    @Test
    void osCamposForaDoPrimeiroHashTambemSeApanham() {
        var id = emitida(fatura("observacoes", "Entrega na obra")).texto("id");
        var antes = falhas();
        for (var mudanca : List.of("data_vencimento = data_vencimento + interval '1 day'", "observacoes = NULL", "observacoes = ''", "cliente_nome = 'Outro'", "cliente_morada = 'Beira'",
            "emitente_nome = 'Outra'", "emitente_morada = 'Beira'", "emitente_contacto = ''", "emitente_regime_iva = 'ISENTO'", "emitida_por = gen_random_uuid()",
            "emitida_em = emitida_em + interval '1 microsecond'", "recebido_na_emissao = 1", "hash_completo = repeat('0', 64)")) {
            var coluna = mudanca.substring(0, mudanca.indexOf(' '));
            var valor = bd.fetchSingle("SELECT " + coluna + "::text FROM fatura WHERE id = '" + id + "'").get(0, String.class);
            asEscondidas("UPDATE fatura SET " + mudanca + " WHERE id = '" + id + "'");
            assertThat(falhas()).as(mudanca).hasSize(antes.size() + 1);
            assertThat(pedir("GET", "/faturas/" + id + "/pdf", admin, null).codigo()).as(mudanca).isEqualTo(FATURA_ALTERADA);
            asEscondidas("UPDATE fatura SET " + coluna + " = " + (valor == null ? "NULL" : "'" + valor + "'") + " WHERE id = '" + id + "'");
            assertThat(falhas()).as("reposto: " + mudanca).isEqualTo(antes);
        }
        asEscondidas("UPDATE fatura_linha SET conta_vendas = '712' WHERE ordem = 0 AND fatura = '" + id + "'");
        assertThat(falhas()).hasSize(antes.size() + 1);
        asEscondidas("UPDATE fatura_linha SET conta_vendas = '711' WHERE ordem = 0 AND fatura = '" + id + "'");
        asEscondidas("UPDATE fatura_linha SET ordem = 7 WHERE ordem = 1 AND fatura = '" + id + "'");
        assertThat(falhas()).hasSize(antes.size() + 1);
        asEscondidas("UPDATE fatura_linha SET ordem = 1 WHERE ordem = 7 AND fatura = '" + id + "'");
        assertThat(falhas()).isEqualTo(antes);
    }
}
