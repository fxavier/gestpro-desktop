package mz.gestpro.licenciamento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import mz.gestpro.nucleo.Pacote;
import org.junit.jupiter.api.Test;

class ChavesDeLicencaTest {
    @Test
    void enquantoNaoHaChavesDeProducaoNenhumaLicencaEAceite() {
        assertThat(ChavesDeLicenca.embebidas(false).porKid()).isEmpty();
    }

    /** O recurso dos testes só tem a chave pública; a privada deitou-se fora. */
    @Test
    void soUmPacoteDeTesteConfiaNasChavesDeTeste() {
        assertThat(ChavesDeLicenca.embebidas(true).porKid()).containsOnlyKeys("dos-testes-1");
    }

    @Test
    void asDoServidorSaoAsDoPacoteQueEstaInstalado() {
        assertThat(new ConfiguracaoDoLicenciamento().chavesDeLicenca(new Pacote(true)).porKid()).containsOnlyKeys("dos-testes-1");
        assertThat(new ConfiguracaoDoLicenciamento().chavesDeLicenca(new Pacote(false)).porKid()).isEmpty();
    }

    @Test
    void leAsDuasChavesDoRecurso() {
        var a = Emissor.parDeChaves().getPublic();
        var b = Emissor.parDeChaves().getPublic();
        var json = "{\"chave-1\":\"%s\",\"chave-2\":\"%s\"}".formatted(base64(a.getEncoded()), base64(b.getEncoded()));
        assertThat(ler(json).porKid()).containsEntry("chave-1", a).containsEntry("chave-2", b).hasSize(2);
    }

    /** Um kid com aspas mudaria o cabeçalho esperado. */
    @Test
    void recusaUmKidForaDoContrato() {
        var json = "{\"Chave 1\":\"%s\"}".formatted(base64(Emissor.parDeChaves().getPublic().getEncoded()));
        assertThatThrownBy(() -> ler(json)).isInstanceOf(IllegalArgumentException.class);
    }

    private static ChavesDeLicenca ler(String json) {
        return ChavesDeLicenca.ler(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static String base64(byte[] octetos) {
        return Base64.getEncoder().encodeToString(octetos);
    }
}
