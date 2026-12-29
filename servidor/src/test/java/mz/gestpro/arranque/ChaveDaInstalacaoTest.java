package mz.gestpro.arranque;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;
import org.bouncycastle.util.io.pem.PemReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class ChaveDaInstalacaoTest {
    @TempDir Path temp;
    Path dados;
    Path ficheiro;

    @BeforeEach
    void abrir() {
        dados = PastaDeDados.abrir(temp.resolve("dados")).caminho();
        ficheiro = dados.resolve("chave-instalacao.pem");
    }

    /** O esperado foi calculado fora deste código (Python), sobre a chave dos vectores da licença. */
    @Test
    void oIdDerivaDaChavePublicaComoOContratoDiz() {
        var chave = Base64.getDecoder().decode("MCowBQYDK2VwAyEAZrdk5LuNi+Zb+X+2kniaS7mAxfdQdFkYSI9mLWGJ1zI=");
        assertThat(ChaveDaInstalacao.calcularId(chave)).isEqualTo("GP-VY3Q-3YS6");
    }

    @Test
    void umaInstalacaoNovaCriaAChaveEVoltaAUsala() throws Exception {
        var primeira = new ChaveDaInstalacao(dados);
        var segunda = new ChaveDaInstalacao(dados);
        assertThat(segunda.id()).isEqualTo(primeira.id()).isEqualTo(ChaveDaInstalacao.calcularId(primeira.chavePublica()));
        assertThat(segunda.chavePublica()).isEqualTo(primeira.chavePublica());
        FicheirosNaPastaTest.assertSoDoDono(ficheiro, "rw-------");

        // A chave privada que está no disco é mesmo a par da pública anunciada.
        try (var pem = new PemReader(new StringReader(Files.readString(ficheiro)))) {
            var fabrica = KeyFactory.getInstance("Ed25519");
            var assinatura = Signature.getInstance("Ed25519");
            assinatura.initSign(fabrica.generatePrivate(new PKCS8EncodedKeySpec(pem.readPemObject().getContent())));
            assinatura.update("prova".getBytes(US_ASCII));
            var assinado = assinatura.sign();
            assinatura.initVerify(fabrica.generatePublic(new X509EncodedKeySpec(primeira.chavePublica())));
            assinatura.update("prova".getBytes(US_ASCII));
            assertThat(assinatura.verify(assinado)).isTrue();
        }
    }

    @Test
    void outraInstalacaoTemOutraChave() {
        var outra = PastaDeDados.abrir(temp.resolve("outra")).caminho();
        assertThat(new ChaveDaInstalacao(outra).id()).isNotEqualTo(new ChaveDaInstalacao(dados).id());
    }

    @Test
    void umaCriacaoInterrompidaNaoDeixaUmaChaveEstragada() throws IOException {
        Files.writeString(dados.resolve("~123~"), "-----BEGIN PRIV");
        assertThat(new ChaveDaInstalacao(dados).id()).startsWith("GP-");
        assertThat(Files.readString(ficheiro)).contains("END PUBLIC KEY");
    }

    @Test
    void umaChaveCorrompidaNuncaESubstituida() throws IOException {
        new ChaveDaInstalacao(dados);
        var boa = Files.readString(ficheiro);
        var outra = PastaDeDados.abrir(temp.resolve("outra")).caminho();
        new ChaveDaInstalacao(outra);
        var publicaAlheia = Files.readString(outra.resolve("chave-instalacao.pem"));
        for (UnaryOperator<String> estrago : java.util.List.<UnaryOperator<String>>of(
                s -> "", s -> "lixo", s -> s.substring(0, s.length() / 2), s -> s.substring(0, s.indexOf("-----BEGIN PUBLIC")),
                s -> s.substring(0, s.indexOf("-----BEGIN PUBLIC")) + publicaAlheia.substring(publicaAlheia.indexOf("-----BEGIN PUBLIC")))) {
            var estragada = estrago.apply(boa);
            Files.writeString(ficheiro, estragada);
            assertThatThrownBy(() -> new ChaveDaInstalacao(dados)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(ficheiro.toString()).hasMessageContaining("mude-lhe o nome");
            assertThat(Files.readString(ficheiro)).isEqualTo(estragada);
        }
    }

    @Test
    void umaChaveQueNaoSeConsegueLerNuncaESubstituida() throws IOException {
        Files.createDirectory(ficheiro);
        assertThatThrownBy(() -> new ChaveDaInstalacao(dados)).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(ficheiro.toString());
        assertThat(ficheiro).isDirectory();
    }

    /** Um problema de acesso não é uma chave estragada: mudar-lhe o nome deitava fora a identidade e a Licença. */
    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void umProblemaDeAcessoNaoSeFazPassarPorCorrupcao() throws IOException {
        new ChaveDaInstalacao(dados);
        Files.setPosixFilePermissions(dados, PosixFilePermissions.fromString("r-x------"));
        try {
            assertThatThrownBy(() -> new ChaveDaInstalacao(dados)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Não é possível proteger").hasMessageNotContaining("corrompido").hasMessageNotContaining("mude-lhe");
        } finally {
            Files.setPosixFilePermissions(dados, PosixFilePermissions.fromString("rwx------"));
        }
    }

    /** Dois primeiros arranques sobre a mesma pasta: nenhum pode substituir a chave que o outro já usa. */
    @Test
    void doisPrimeirosArranquesFicamComAMesmaChave() throws Exception {
        var arranques = 8;
        try (var fios = Executors.newFixedThreadPool(arranques)) {
            for (var vez = 0; vez < 20; vez++) {
                var pasta = temp.resolve("corrida" + vez);
                var partida = new CyclicBarrier(arranques);
                Callable<String> arranque = () -> {
                    partida.await();
                    return new ChaveDaInstalacao(PastaDeDados.abrir(pasta).caminho()).id();
                };
                var ids = new HashSet<String>();
                for (var futuro : fios.invokeAll(Collections.nCopies(arranques, arranque))) ids.add(futuro.get());
                assertThat(ids).hasSize(1).containsExactly(new ChaveDaInstalacao(pasta).id());
            }
        }
    }

    /** O sistema de ficheiros de um zip não tem ligações físicas, como FAT32 e exFAT. */
    @Test
    void semLigacoesFisicasAMensagemDiLo() throws Exception {
        try (var zip = FileSystems.newFileSystem(temp.resolve("disco.zip"), Map.of("create", "true"))) {
            var pasta = Files.createDirectory(zip.getPath("/dados"));
            assertThatThrownBy(() -> new ChaveDaInstalacao(pasta)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("chave-instalacao.pem").hasMessageContaining("ligações físicas");
        }
    }
}
