package mz.gestpro.arranque;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.util.PrivateKeyFactory;
import org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory;
import org.bouncycastle.util.io.pem.PemObject;

/** A chave Ed25519 da Instalação, em {@code chave-instalacao.pem}. O id não se guarda: calcula-se dela. */
class ChaveDaInstalacao implements IdentidadeDaInstalacao {
    private static final String ALFABETO = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    private final byte[] chavePublica;

    ChaveDaInstalacao(Path dados) {
        this.chavePublica = FicheiroDeChave.abrir(dados.resolve("chave-instalacao.pem"), "PUBLIC KEY", () -> {
            var par = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            return List.of(new PemObject("PRIVATE KEY", par.getPrivate().getEncoded()),
                new PemObject("PUBLIC KEY", par.getPublic().getEncoded()));
        }, (privada, publica) -> {
            var chave = (Ed25519PrivateKeyParameters) PrivateKeyFactory.createKey(privada);
            var derivada = SubjectPublicKeyInfoFactory.createSubjectPublicKeyInfo(chave.generatePublicKey()).getEncoded();
            // Uma das duas partes alterada não se pode tomar por outra identidade.
            if (!Arrays.equals(derivada, publica)) throw new IllegalStateException("As duas partes não são um par.");
            return derivada;
        }, "Não é substituído, porque isso invalidaria a Licença. Reponha-o a partir de uma cópia, "
            + "ou mude-lhe o nome para começar com outra identidade.");
    }

    @Override
    public String id() {
        return calcularId(chavePublica);
    }

    @Override
    public byte[] chavePublica() {
        return chavePublica.clone();
    }

    /** Os primeiros 40 bits do SHA-256, em oito grupos de 5 (licenca-v1.md, «Pedido de licença»). */
    static String calcularId(byte[] chavePublica) {
        long bits = ByteBuffer.wrap(sha256(chavePublica)).getLong() >>> 24;
        var id = new StringBuilder("GP-");
        for (var i = 0; i < 8; i++) {
            if (i == 4) id.append('-');
            id.append(ALFABETO.charAt((int) (bits >>> (35 - 5 * i)) & 31));
        }
        return id.toString();
    }

    static byte[] sha256(byte[] dados) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(dados);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
