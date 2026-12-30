package mz.gestpro.nucleo.series;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.List;
import mz.gestpro.CenarioDeReposicao;
import org.junit.jupiter.api.Test;

/** A V17 numa base que já tem documentos, emitidos pela API. */
class MigracaoDoRegistoTest extends CenarioDeReposicao {
    @Test
    void aCadeiaContinuaDoUltimoDocumentoDeCadaSerieEORegistoNasceDaBase() throws Exception {
        emitir(3);
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).estado()).isEqualTo(201);
        parar();
        var antes = hashes();
        naBase(b -> {
            // Volta à V16: o contrário da V17, para ela correr sobre documentos verdadeiros.
            for (var sql : List.of("DROP TABLE serie_lacuna, restauro, registo_externo", "DROP FUNCTION decidir_restauro_uma_vez", "DROP INDEX serie_aberta",
                "ALTER TABLE serie_documento DROP ultimo_hash, DROP ultimo_hash_completo, DROP encerrada_em, DROP encerrada_por, ADD CONSTRAINT serie_documento_tipo_ano_key UNIQUE (tipo, ano)",
                "DELETE FROM flyway_schema_history WHERE version = '17'")) b.execute(sql);
            return null;
        });
        Files.delete(ficheiroDoRegisto());

        arrancar();
        assertThat(hashes()).isEqualTo(antes).contains("FAT").contains("ND");
        assertThat(noRegisto("FAT/2027")).isEqualTo(3);
        assertThat(noRegisto("ND/2027")).isEqualTo(1);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(emitir(2)).containsExactly("FAT/2027/000004", "FAT/2027/000005");
        assertThat(integridade().toString()).isEqualTo("{\"verificadas\":6,\"falhas\":[]}");
    }

    private String hashes() {
        return naBase(b -> b.fetch("SELECT prefixo, proximo_numero, ultimo_hash, ultimo_hash_completo FROM serie_documento WHERE proximo_numero > 1 ORDER BY prefixo").formatCSV());
    }
}
