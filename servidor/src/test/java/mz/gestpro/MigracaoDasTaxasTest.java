package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** De uma base na V15 para a V16. É o único teste que insere produtos à mão: a V15 já não tem quem os crie. */
class MigracaoDasTaxasTest {
    private final String nome = "teste_" + UUID.randomUUID().toString().replace("-", "");
    private DSLContext bd;

    @BeforeEach
    void baseNaV15() {
        BaseDadosTeste.executar("CREATE DATABASE " + nome);
        migrar("15");
        bd = DSL.using(BaseDadosTeste.url(nome), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"));
    }

    @AfterEach
    void apagar() {
        BaseDadosTeste.executar("DROP DATABASE IF EXISTS " + nome + " WITH (FORCE)");
    }

    @Test
    void cadaProdutoFicaComACategoriaDaSuaTaxa() {
        produto("A", "0.16");
        produto("B", "0.050000");
        produto("C", "0");
        migrar("16");
        assertThat(bd.fetch("SELECT sku || ' ' || categoria_iva FROM produto ORDER BY sku").getValues(0, String.class)).containsExactly("A NORMAL", "B REDUZIDA", "C ISENTA");
        assertThat(bd.fetch("SELECT categoria || ' ' || taxa::float8 || ' ' || vigente_desde FROM taxa_iva ORDER BY taxa").getValues(0, String.class))
            .containsExactly("ISENTA 0 2023-01-01", "REDUZIDA 0.05 2023-01-01", "NORMAL 0.16 2023-01-01");
    }

    /** Nunca se adivinha: sem categoria certa, a migração pára e fica tudo como estava. */
    @Test
    void umProdutoComUmaTaxaForaDaTabelaParaAMigracao() {
        produto("A", "0.17");
        assertThatThrownBy(() -> migrar("16")).hasMessageContaining("categoria_iva");
        assertThat(bd.fetch("SELECT taxa_iva::float8::text FROM produto").getValues(0, String.class)).containsExactly("0.17");
    }

    @Test
    void aBaseSoAceitaUmaTaxaPorCategoriaEmCadaDia() {
        migrar("16");
        for (var categoria : new String[] {"NORMAL", "REDUZIDA"})
            assertThatThrownBy(() -> taxa(categoria, "0.17", "2028-01-01")).as(categoria).isInstanceOf(DataAccessException.class).hasMessageContaining("exclusion");
        assertThatThrownBy(() -> taxa("ISENTA", "0", "2028-01-01")).isInstanceOf(DataAccessException.class).hasMessageContaining("exclusion");
        bd.execute("UPDATE taxa_iva SET vigente_ate = '2028-01-01' WHERE categoria = 'NORMAL'");
        assertThatThrownBy(() -> taxa("NORMAL", "0.17", "2028-01-01")).as("o último dia conta").hasMessageContaining("exclusion");
        taxa("NORMAL", "0.05", "2028-01-02"); // duas categorias podem ter a mesma taxa
        assertThatThrownBy(() -> taxa("ISENTA", "0.01", "2020-01-01")).hasMessageContaining("check");
        assertThatThrownBy(() -> taxa("OUTRA", "0.01", "2020-01-01")).hasMessageContaining("check");
    }

    @Test
    void umPacoteAplicadoNaoSeAlteraNemSeApaga() {
        migrar("16");
        bd.execute("INSERT INTO pacote_taxas VALUES (1, now(), 'a.b.c', gen_random_uuid(), now())");
        for (var sql : new String[] {"UPDATE pacote_taxas SET numero = 2", "DELETE FROM pacote_taxas", "TRUNCATE pacote_taxas"})
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).isInstanceOf(DataAccessException.class);
    }

    private void taxa(String categoria, String taxa, String desde) {
        bd.execute("INSERT INTO taxa_iva (categoria, taxa, vigente_desde) VALUES (?, ?::numeric, ?::date)", categoria, taxa, desde);
    }

    private void produto(String sku, String taxa) {
        bd.execute("INSERT INTO produto (id, sku, nome, unidade_medida, preco_venda, taxa_iva, criado_em) VALUES (gen_random_uuid(), ?, 'Arroz', 'un', 450, ?::numeric, now())", sku, taxa);
    }

    private void migrar(String versao) {
        Flyway.configure().dataSource(BaseDadosTeste.url(nome), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"))
            .target(MigrationVersion.fromVersion(versao)).load().migrate();
    }
}
