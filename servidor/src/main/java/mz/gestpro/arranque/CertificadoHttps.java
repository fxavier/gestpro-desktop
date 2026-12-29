package mz.gestpro.arranque;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.util.io.pem.PemObject;

/**
 * O certificado HTTPS próprio da Instalação (ECDSA P-256), em {@code certificado-https.pem} com a sua chave.
 * O Posto fixa o SHA-256 do SubjectPublicKeyInfo: não conta a cadeia, o nome nem as datas.
 */
record CertificadoHttps(PrivateKey chave, X509Certificate certificado) {
    private static final String ASSINATURA = "SHA256withECDSA";
    // Como o Posto não olha às datas, um prazo curto só serviria para parar a Instalação sem proteger nada.
    // 9999-12-31 é o valor do RFC 5280 para «sem fim»; o início recuado tolera um relógio atrasado.
    private static final Instant DESDE = Instant.parse("2000-01-01T00:00:00Z");
    private static final Instant ATE = Instant.parse("9999-12-31T23:59:59Z");

    static CertificadoHttps abrir(Path dados) {
        var lido = FicheiroDeChave.abrir(dados.resolve("certificado-https.pem"), "CERTIFICATE", CertificadoHttps::criar,
            CertificadoHttps::ler, "Não é substituído, porque os Postos deixariam de reconhecer o servidor. Reponha-o a partir de "
                + "uma cópia, ou mude-lhe o nome para criar outro e indique a nova impressão digital em cada Posto.");
        try {
            FicheirosNaPasta.substituir(dados.resolve("impressao-digital.txt"), (lido.impressaoDigital() + "\n").getBytes(US_ASCII));
        } catch (IOException e) {
            throw new UncheckedIOException("Não é possível gravar a impressão digital.", e);
        }
        return lido;
    }

    String impressaoDigital() {
        return HexFormat.of().formatHex(ChaveDaInstalacao.sha256(certificado.getPublicKey().getEncoded()));
    }

    private static CertificadoHttps ler(byte[] privada, byte[] publico) throws Exception {
        var chave = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(privada));
        var certificado = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(publico));
        certificado.verify(certificado.getPublicKey());
        var assinatura = Signature.getInstance(ASSINATURA);
        assinatura.initSign(chave);
        var assinado = assinatura.sign();
        assinatura.initVerify(certificado.getPublicKey());
        if (!assinatura.verify(assinado)) throw new IllegalStateException("A chave não é a do certificado.");
        return new CertificadoHttps(chave, certificado);
    }

    private static List<PemObject> criar() throws Exception {
        var gerador = KeyPairGenerator.getInstance("EC");
        gerador.initialize(new ECGenParameterSpec("secp256r1"));
        var par = gerador.generateKeyPair();
        var nome = new X500Name("CN=GestPro");
        var certificado = new JcaX509v3CertificateBuilder(nome, new BigInteger(127, new SecureRandom()).add(BigInteger.ONE),
                Date.from(DESDE), Date.from(ATE), nome, par.getPublic())
            .addExtension(Extension.basicConstraints, true, new BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature))
            .addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
            .addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[] {
                new GeneralName(GeneralName.dNSName, "localhost"), new GeneralName(GeneralName.iPAddress, "127.0.0.1"),
                new GeneralName(GeneralName.iPAddress, "::1")}))
            .build(new JcaContentSignerBuilder(ASSINATURA).build(par.getPrivate()));
        return List.of(new PemObject("PRIVATE KEY", par.getPrivate().getEncoded()),
            new PemObject("CERTIFICATE", new JcaX509CertificateConverter().getCertificate(certificado).getEncoded()));
    }
}
