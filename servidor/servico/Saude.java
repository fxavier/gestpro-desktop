import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HexFormat;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** java Saude.java <porto> <impressão digital>: sai com 0 se a saúde responder 200 com o certificado esperado. */
public class Saude {
    public static void main(String[] args) throws Exception {
        var esperada = args[1].strip();
        // Como o Posto: só conta o SHA-256 do SubjectPublicKeyInfo.
        var fixado = new X509TrustManager() {
            public void checkServerTrusted(X509Certificate[] cadeia, String tipo) throws CertificateException {
                try {
                    var obtida = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cadeia[0].getPublicKey().getEncoded()));
                    if (!obtida.equals(esperada)) throw new CertificateException("Impressão digital inesperada: " + obtida);
                } catch (java.security.NoSuchAlgorithmException e) {
                    throw new CertificateException(e);
                }
            }

            public void checkClientTrusted(X509Certificate[] cadeia, String tipo) throws CertificateException {
                throw new CertificateException();
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[] {fixado}, null);
        try (var cliente = HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).build()) {
            var pedido = HttpRequest.newBuilder(URI.create("https://localhost:" + args[0] + "/api/v1/saude")).timeout(Duration.ofSeconds(10)).build();
            var resposta = cliente.send(pedido, BodyHandlers.ofString());
            System.out.println(resposta.statusCode() + " " + resposta.body());
            System.exit(resposta.statusCode() == 200 ? 0 : 1);
        }
    }
}
