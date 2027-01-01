package mz.gestpro.copias;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Collection;
import java.util.HexFormat;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cms.CMSAlgorithm;
import org.bouncycastle.cms.CMSAuthEnvelopedDataParser;
import org.bouncycastle.cms.CMSAuthEnvelopedDataStreamGenerator;
import org.bouncycastle.cms.CMSException;
import org.bouncycastle.cms.KeyTransRecipientId;
import org.bouncycastle.cms.jcajce.JceCMSContentEncryptorBuilder;
import org.bouncycastle.cms.jcajce.JceKeyTransAuthEnvelopedRecipient;
import org.bouncycastle.cms.jcajce.JceKeyTransRecipientInfoGenerator;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.OutputAEADEncryptor;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaAlgorithmParametersConverter;
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo;
import org.bouncycastle.pkcs.PKCSException;
import org.bouncycastle.pkcs.jcajce.JcaPKCS8EncryptedPrivateKeyInfoBuilder;
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEInputDecryptorProviderBuilder;
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEOutputEncryptorBuilder;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemReader;
import org.bouncycastle.util.io.pem.PemWriter;

/**
 * CMS (RFC 5083) com AES-256-GCM e RSA-OAEP para cada destinatário: abre-se com o openssl, sem o GestPro. O fornecedor tem
 * de ser o BouncyCastle: o do JDK, ao abrir GCM, guarda o ficheiro inteiro em memória.
 */
final class Cifra {
    /** Nem esta chave nem este código a abrem, ou o ficheiro foi cortado ou alterado. */
    static class NaoAbre extends Exception {
        NaoAbre(String motivo) {
            super(motivo);
        }
    }

    private static final Provider BC = new BouncyCastleProvider();
    /** O código já tem 120 bits; isto só trava quem o tente com erros. */
    private static final int ITERACOES = 100_000;
    private static final String PROTEGIDA = "ENCRYPTED PRIVATE KEY";

    private Cifra() {}

    static KeyPair novoPar() {
        try {
            var gerador = KeyPairGenerator.getInstance("RSA");
            gerador.initialize(3072);
            return gerador.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** O CMS só fica completo ao fechar o que isto devolve, que não fecha o {@code destino}. */
    static OutputStream cifrar(OutputStream destino, Collection<PublicKey> destinatarios) throws IOException {
        try {
            var oaep = new JcaAlgorithmParametersConverter().getAlgorithmIdentifier(PKCSObjectIdentifiers.id_RSAES_OAEP,
                new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            var gerador = new CMSAuthEnvelopedDataStreamGenerator();
            for (var chave : destinatarios) gerador.addRecipientInfoGenerator(destinatario(chave, oaep));
            return gerador.open(destino, (OutputAEADEncryptor) new JceCMSContentEncryptorBuilder(CMSAlgorithm.AES256_GCM).setProvider(BC).build());
        } catch (CMSException | GeneralSecurityException e) {
            throw new IllegalStateException("A cifra das cópias falhou.", e);
        }
    }

    private static JceKeyTransRecipientInfoGenerator destinatario(PublicKey chave, AlgorithmIdentifier oaep) throws GeneralSecurityException {
        return new JceKeyTransRecipientInfoGenerator(identificador(chave), oaep, chave).setProvider(BC);
    }

    private static byte[] identificador(PublicKey chave) throws GeneralSecurityException {
        return new JcaX509ExtensionUtils().createSubjectKeyIdentifier(chave).getKeyIdentifier();
    }

    /**
     * Escreve à medida que abre: só se sabe que está intacto quando isto acaba. Se lançar, quem chama deita fora o que recebeu.
     * Uma falha a escrever em {@code limpo} sai como {@link IOException}; tudo o que seja do ficheiro, como {@link NaoAbre}.
     */
    static void decifrar(InputStream cifrado, PrivateKey privada, OutputStream limpo) throws IOException, NaoAbre {
        InputStream claro;
        try {
            var ficheiro = new CMSAuthEnvelopedDataParser(cifrado);
            var meu = ficheiro.getRecipientInfos().get(new KeyTransRecipientId(identificador(publica(privada))));
            if (meu == null) throw new NaoAbre("não é para esta chave");
            claro = meu.getContentStream(new JceKeyTransAuthEnvelopedRecipient(privada).setProvider(BC)).getContentStream();
        } catch (CMSException | IOException | GeneralSecurityException | RuntimeException e) {
            throw new NaoAbre(e.getClass().getSimpleName());
        }
        var bloco = new byte[1 << 16];
        while (true) {
            int lidos;
            try {
                lidos = claro.read(bloco);
            } catch (IOException | RuntimeException e) {
                throw new NaoAbre(e.getClass().getSimpleName());
            }
            if (lidos < 0) return;
            limpo.write(bloco, 0, lidos);
        }
    }

    static boolean eDestinatario(InputStream cifrado, PublicKey chave) {
        try {
            return new CMSAuthEnvelopedDataParser(cifrado).getRecipientInfos().get(new KeyTransRecipientId(identificador(chave))) != null;
        } catch (CMSException | IOException | GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /** PEM, para o openssl. A palavra-passe é o código já normalizado: maiúsculas, sem espaços nem hífenes. */
    static byte[] proteger(PrivateKey privada, String codigo) {
        try {
            var cifrador = new JcePKCSPBEOutputEncryptorBuilder(NISTObjectIdentifiers.id_aes256_CBC).setProvider(BC)
                .setPRF(new AlgorithmIdentifier(PKCSObjectIdentifiers.id_hmacWithSHA256)).setIterationCount(ITERACOES).build(codigo.toCharArray());
            return pem(PROTEGIDA, new JcaPKCS8EncryptedPrivateKeyInfoBuilder(privada).build(cifrador).getEncoded());
        } catch (OperatorCreationException | IOException e) {
            throw new IllegalStateException("Não foi possível proteger a chave das cópias.", e);
        }
    }

    static PrivateKey desproteger(byte[] protegida, String codigo) throws NaoAbre {
        try {
            var info = new PKCS8EncryptedPrivateKeyInfo(dePem(PROTEGIDA, protegida));
            var clara = info.decryptPrivateKeyInfo(new JcePKCSPBEInputDecryptorProviderBuilder().setProvider(BC).build(codigo.toCharArray()));
            return privada(clara.getEncoded());
        } catch (PKCSException | IOException | GeneralSecurityException | RuntimeException e) {
            throw new NaoAbre(e.getClass().getSimpleName()); // a causa podia citar a chave
        }
    }

    static byte[] pem(String tipo, byte[] conteudo) throws IOException {
        var texto = new StringWriter();
        try (var escritor = new PemWriter(texto)) {
            escritor.writeObject(new PemObject(tipo, conteudo));
        }
        return texto.toString().getBytes(US_ASCII);
    }

    static byte[] dePem(String tipo, byte[] pem) throws IOException {
        try (var leitor = new PemReader(new StringReader(new String(pem, US_ASCII)))) {
            var bloco = leitor.readPemObject();
            if (bloco == null || !bloco.getType().equals(tipo)) throw new IOException("Falta o bloco " + tipo);
            return bloco.getContent();
        }
    }

    static PrivateKey privada(byte[] pkcs8) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    static PublicKey publica(byte[] spki) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(spki));
    }

    static PublicKey publica(PrivateKey privada) throws GeneralSecurityException {
        var rsa = (RSAPrivateCrtKey) privada;
        return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(rsa.getModulus(), rsa.getPublicExponent()));
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] octetos) {
        return HexFormat.of().formatHex(octetos);
    }
}
