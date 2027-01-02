package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** O número que a verificação de integridade tira do histórico de um lançamento a que falta o documento. */
class NumeroCitadoTest {
    @ParameterizedTest
    @CsvSource({
        "Fatura FAT/2027/000001, FAT/2027/000001",
        "Venda POS FR-7F3K/2027/000001, FR-7F3K/2027/000001",
        "Venda POS ENS-FR/2027/000001, ENS-FR/2027/000001",
        "Venda POS ENS-FR-7F3K/2027/000001, ENS-FR-7F3K/2027/000001"})
    void oNumeroVemInteiro(String historico, String numero) {
        assertThat(Integridade.numero(historico)).isEqualTo(numero);
    }
}
