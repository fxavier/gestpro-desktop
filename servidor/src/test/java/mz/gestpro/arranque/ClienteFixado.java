package mz.gestpro.arranque;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.HexFormat;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Fala com o servidor como um Posto: só aceita o certificado cuja impressão digital está na pasta de dados. */
public final class ClienteFixado {
    private ClienteFixado() {}

    public static HttpResponse<String> pedir(String pastaDeDados, int porto, String caminho, String... protocolos) throws Exception {
        try (var cliente = cliente(pastaDeDados, protocolos)) {
            var pedido = HttpRequest.newBuilder(URI.create("https://localhost:" + porto + caminho)).timeout(Duration.ofSeconds(30));
            return cliente.send(pedido.build(), BodyHandlers.ofString());
        }
    }

    public static HttpClient cliente(String pastaDeDados, String... protocolos) throws Exception {
        var esperada = Files.readString(Path.of(pastaDeDados, "impressao-digital.txt")).strip();
        var fixado = new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] cadeia, String tipo) throws CertificateException {
                try {
                    var obtida = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cadeia[0].getPublicKey().getEncoded()));
                    if (!obtida.equals(esperada)) throw new CertificateException("Impressão digital inesperada");
                } catch (java.security.NoSuchAlgorithmException e) {
                    throw new CertificateException(e);
                }
            }

            @Override
            public void checkClientTrusted(X509Certificate[] cadeia, String tipo) throws CertificateException {
                throw new CertificateException();
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[] {fixado}, null);
        var parametros = new SSLParameters();
        if (protocolos.length > 0) parametros.setProtocols(protocolos);
        return HttpClient.newBuilder().sslContext(tls).sslParameters(parametros).build();
    }
}
