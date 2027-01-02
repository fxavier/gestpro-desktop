package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL;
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
        voltarAV16();

        arrancar();
        assertThat(hashes()).isEqualTo(antes).contains("FAT").contains("ND");
        assertThat(noRegisto("FAT/2027")).isEqualTo(3);
        assertThat(noRegisto("ND/2027")).isEqualTo(1);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(emitir(2)).containsExactly("FAT/2027/000004", "FAT/2027/000005");
        assertThat(integridade().toString()).isEqualTo("{\"verificadas\":6,\"falhas\":[]}");
    }

    /** Os documentos de antes já saíram, e nada de novo se numera: não há o que proteger ao entregá-los. */
    @Test
    void semConseguirCriarORegistoOsPdfAntigosAbremENadaSeNumera() throws Exception {
        var antiga = fatura();
        numero(antiga);
        parar();
        voltarAV16();
        disco.falha = () -> true;
        arrancar();
        assertThat(pedirBytes("/faturas/" + antiga.get("id") + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(emitir(fatura()).codigo()).isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).codigo()).isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(contar("fatura")).isEqualTo(1);
        assertThat(contar("nota_debito")).isZero();
        assertThat(naBase(b -> b.fetchValues("SELECT DISTINCT proximo_numero FROM serie_documento WHERE tipo = 'FATURA'")).toString()).isEqualTo("[2]");
        disco.falha = () -> false;
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");
    }

    /** O contrário da V17, e do que veio depois dela, para ela correr sobre documentos verdadeiros. */
    private void voltarAV16() throws Exception {
        naBase(b -> {
            voltarAV23(b);
            for (var sql : List.of("DROP TABLE origem, periodo_provisorio", "ALTER TABLE recebimento_anulacao DROP COLUMN nao_cobrado, DROP COLUMN ficou_recebido, DROP COLUMN ficou_devolvido", "DROP INDEX fatura_contingencia", "ALTER TABLE fatura DROP CONSTRAINT contingencia, ALTER serie SET NOT NULL",
                "DELETE FROM papel_permissao WHERE permissao = 'faturacao:contingencia:registar'", "DELETE FROM permissao WHERE codigo = 'faturacao:contingencia:registar'",
                "DROP TABLE impressao_resultado, impressao", "DROP INDEX movimento_caixa_documento", "DROP TABLE copia, copia_config, chave_das_copias", "DROP TABLE serie_lacuna, restauro, registo_externo", "DROP FUNCTION decidir_restauro_uma_vez", "DROP INDEX serie_aberta",
                "ALTER TABLE serie_documento DROP ultimo_hash, DROP ultimo_hash_completo, DROP encerrada_em, DROP encerrada_por, ADD CONSTRAINT serie_documento_tipo_ano_key UNIQUE (tipo, ano)",
                "DELETE FROM flyway_schema_history WHERE version::int >= 17")) b.execute(sql);
            return null;
        });
        Files.delete(ficheiroDoRegisto());
    }

    private String hashes() {
        return naBase(b -> b.fetch("SELECT prefixo, proximo_numero, ultimo_hash, ultimo_hash_completo FROM serie_documento WHERE proximo_numero > 1 ORDER BY prefixo").formatCSV());
    }
}
