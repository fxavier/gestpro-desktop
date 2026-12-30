package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jooq.Field;
import org.jooq.TableRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class HashCompletoTest {
    /** Uma coluna nova que nenhum hash cubra falha aqui, em vez de se poder alterar sem ninguém dar por isso. */
    @ParameterizedTest
    @EnumSource
    void cadaColunaDoDocumentoEDasLinhasEntraNumDosHashes(Especie especie) {
        var documento = documento(especie);
        var original = hashes(documento);
        assertThat(hashes(documento(especie))).as("o mesmo documento dá sempre o mesmo").isEqualTo(original);
        for (var coluna : especie.tabela.fields()) {
            if (coluna.getName().startsWith("hash")) continue;
            var d = documento(especie);
            mudar(d.cabecalho(), coluna);
            assertThat(hashes(d)).as("%s.%s", especie, coluna.getName()).isNotEqualTo(original);
        }
        for (var coluna : especie.linhas.fields()) {
            if (coluna.getName().equals(especie.chave) && especie == Especie.FATURA || coluna.getName().equals("nota")) continue; // é por ela que se lêem as linhas
            var d = documento(especie);
            mudar(d.registos().getFirst(), coluna);
            assertThat(hashes(d)).as("%s, linha.%s", especie, coluna.getName()).isNotEqualTo(original);
        }
        assertThat(HashCompleto.calcular(documento, "")).as("o anterior").isNotEqualTo(original.getLast());
        documento.cabecalho().fromMap(java.util.Map.of("hash", "outro"));
        assertThat(HashCompleto.calcular(documento, "anterior")).as("o primeiro hash").isNotEqualTo(original.getLast());
    }

    private static List<String> hashes(Documento<?> d) {
        return List.of(HashDaFatura.calcular(d.serializacao(), "anterior"), HashCompleto.calcular(d, "anterior"));
    }

    private static Documento<?> documento(Especie especie) {
        var cabecalho = especie.tabela.newRecord();
        var linha = especie.linhas.newRecord();
        for (var f : cabecalho.fields()) por(cabecalho, f, "a", 1);
        for (var f : linha.fields()) por(linha, f, "a", 1);
        return new Documento<>(cabecalho, List.of(linha));
    }

    private static void mudar(TableRecord<?> registo, Field<?> coluna) {
        por(registo, coluna, "b", 2);
    }

    private static void por(TableRecord<?> registo, Field<?> coluna, String texto, int numero) {
        Object valor = switch (coluna.getType().getSimpleName()) {
            case "String" -> texto;
            case "Integer" -> numero;
            case "BigDecimal" -> new BigDecimal(numero);
            case "UUID" -> new UUID(0, numero);
            case "Instant" -> Instant.ofEpochSecond(numero);
            default -> throw new AssertionError(coluna);
        };
        registo.fromMap(java.util.Map.of(coluna.getName(), valor));
    }
}
