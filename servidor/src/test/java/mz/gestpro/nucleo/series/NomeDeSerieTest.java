package mz.gestpro.nucleo.series;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import mz.gestpro.nucleo.Series.Tipo;
import mz.gestpro.nucleo.series.RegistoDeSeries.Nome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** As chaves do Registo externo. Uma que não se perceba torna o ficheiro inválido, como se faltasse. */
class NomeDeSerieTest {
    @ParameterizedTest
    @CsvSource({"FAT/2027, FATURA, FAT, 2027", "FAT-7F3K/2027, FATURA, FAT-7F3K, 2027", "ENS-FAT/2027, FATURA, ENS-FAT, 2027", "ENS-FAT-7F3K/2028, FATURA, ENS-FAT-7F3K, 2028", "ENS-PC/2027, PEDIDO_COMPRA, ENS-PC, 2027"})
    void leOTipoOPrefixoInteiroEOAno(String chave, Tipo tipo, String prefixo, int ano) {
        assertThat(Nome.de(chave)).contains(new Nome(tipo, prefixo, ano));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENS/2027", "ENS-/2027", "ENS-ENS-FAT/2027", "FAT-ENS/2027", "XX/2027", "ENS-XX/2027", "FAT-7F3K-7F3K/2027", "FAT/27"})
    void oRestoNaoESerieNossa(String chave) {
        assertThat(Nome.de(chave)).isEmpty();
    }

    @Test
    void nenhumTipoTemOPrefixoDoEnsaio() {
        assertThat(Arrays.stream(Tipo.values()).map(Tipo::prefixo)).doesNotContain("ENS").doesNotHaveDuplicates();
    }
}
