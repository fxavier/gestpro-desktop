package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Da V17, com uma factura emitida, para a V20. Insere à mão, sem triggers: a V17 já não tem quem emita. */
class MigracaoDaContingenciaTest {
    private final String nome = "teste_" + UUID.randomUUID().toString().replace("-", "");
    private DSLContext bd;

    @BeforeEach
    void umaFacturaNaV17() {
        BaseDadosTeste.executar("CREATE DATABASE " + nome);
        migrar("17");
        bd = DSL.using(BaseDadosTeste.url(nome), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"));
        inserir("FAT/2027/000001", "gen_random_uuid()", "FATURA", 1, 0);
    }

    @AfterEach
    void apagar() {
        BaseDadosTeste.executar("DROP DATABASE IF EXISTS " + nome + " WITH (FORCE)");
    }

    @Test
    void asQueHaFicamComoEstavamESoAsDePapelPodemFicarSemSerie() {
        var antes = bd.fetch("SELECT to_jsonb(f)::text FROM fatura f").getValues(0, String.class);
        migrar("20");
        assertThat(bd.fetch("SELECT to_jsonb(f)::text FROM fatura f").getValues(0, String.class)).isEqualTo(antes).hasSize(1);

        inserir("A/123", "NULL", "FATURA", 1, 0);
        for (var numero : new String[] {"FAT/2027/000002", "FAT-7F3K/2027/000002", "FR/2027/2", "a/124", " A/124", "SEM NUMERO", "", "A;124", "1234567890123456789012345678901"})
            assertThatThrownBy(() -> inserir(numero, "NULL", "FATURA", 2, 0)).as(numero).hasMessageContaining("contingencia");
        assertThatThrownBy(() -> inserir("A/124", "NULL", "FATURA_RECIBO", 2, 0)).hasMessageContaining("contingencia");
        assertThatThrownBy(() -> inserir("A/124", "NULL", "FATURA", 2, 1)).hasMessageContaining("contingencia");
        assertThatThrownBy(() -> inserir("A/124", "NULL", "FATURA", 1, 0)).as("dois no mesmo lugar da cadeia").hasMessageContaining("fatura_contingencia");
        assertThatThrownBy(() -> inserir("A/123", "NULL", "FATURA", 2, 0)).as("o mesmo papel").hasMessageContaining("fatura_numero_key");
        inserir("A/124", "NULL", "FATURA", 2, 0);
    }

    private void inserir(String numero, String serie, String tipo, int sequencia, int recebido) {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica");
            t.dsl().execute("INSERT INTO fatura (id, serie, tipo, sequencia, numero, recebido_na_emissao, cliente, data_emissao, data_vencimento, subtotal, iva_total, total, numero_de_linhas, emitente_nome,"
                + " emitente_nuit, emitente_morada, emitente_regime_iva, cliente_nome, cliente_nuit, hash, hash_completo, lancamento, emitida_por, emitida_em) VALUES (gen_random_uuid(), " + serie
                + ", ?, ?, ?, ?, gen_random_uuid(), now(), now(), 100, 16, 116, 1, 'x', 'x', 'x', 'NORMAL', 'x', 'x', repeat('0', 64), repeat('0', 64), gen_random_uuid(), gen_random_uuid(), now())",
                tipo, sequencia, numero, recebido);
        });
    }

    private void migrar(String versao) {
        Flyway.configure().dataSource(BaseDadosTeste.url(nome), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"))
            .target(versao).load().migrate();
    }
}
