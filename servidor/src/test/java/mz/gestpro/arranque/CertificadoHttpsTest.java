package mz.gestpro.arranque;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.interfaces.ECPublicKey;
import java.util.HexFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CertificadoHttpsTest {
    @TempDir Path temp;
    Path dados;

    @BeforeEach
    void abrir() {
        dados = PastaDeDados.abrir(temp.resolve("dados")).caminho();
    }

    @Test
    void criaUmCertificadoProprioEVoltaAUsalo() throws Exception {
        var primeiro = CertificadoHttps.abrir(dados);
        var segundo = CertificadoHttps.abrir(dados);
        var certificado = segundo.certificado();
        assertThat(certificado).isEqualTo(primeiro.certificado());
        assertThat(((ECPublicKey) certificado.getPublicKey()).getParams().getCurve().getField().getFieldSize()).isEqualTo(256);
        certificado.verify(certificado.getPublicKey());
        certificado.checkValidity(java.util.Date.from(java.time.Instant.parse("2100-01-01T00:00:00Z")));

        var impressao = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificado.getPublicKey().getEncoded()));
        assertThat(segundo.impressaoDigital()).isEqualTo(impressao);
        assertThat(dados.resolve("impressao-digital.txt")).content().isEqualTo(impressao + "\n");
        FicheirosNaPastaTest.assertSoDoDono(dados.resolve("certificado-https.pem"), "rw-------");
    }

    @Test
    void naoUsaAChaveDaInstalacao() {
        var chave = new ChaveDaInstalacao(dados);
        assertThat(CertificadoHttps.abrir(dados).certificado().getPublicKey().getEncoded()).isNotEqualTo(chave.chavePublica());
    }

    @Test
    void umCertificadoCorrompidoNuncaESubstituido() throws IOException {
        CertificadoHttps.abrir(dados);
        var ficheiro = dados.resolve("certificado-https.pem");
        var estragado = Files.readString(ficheiro).substring(0, 200);
        Files.writeString(ficheiro, estragado);
        assertThatThrownBy(() -> CertificadoHttps.abrir(dados)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(ficheiro.toString()).hasMessageContaining("mude-lhe o nome");
        assertThat(ficheiro).content().isEqualTo(estragado);
    }
}
