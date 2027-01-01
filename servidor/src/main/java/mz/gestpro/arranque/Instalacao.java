package mz.gestpro.arranque;

import java.nio.file.Path;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.MoradaDoServidor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.DefaultSslBundleRegistry;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundleKey;
import org.springframework.boot.ssl.SslOptions;
import org.springframework.boot.ssl.SslStoreBundle;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.boot.web.server.Ssl;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

/** O que é desta Instalação e vive na pasta de dados: ficheiros, chave e certificado HTTPS. */
@Configuration
class Instalacao {
    private static final Logger registo = LoggerFactory.getLogger(Instalacao.class);

    @Bean
    PastaDeDados pastaDeDados(@Value("${gestpro.dados}") String pasta) {
        if (pasta.isBlank()) throw new IllegalStateException("Indique a pasta de dados em GESTPRO_DADOS.");
        return PastaDeDados.abrir(Path.of(pasta));
    }

    @Bean
    Ficheiros ficheiros(PastaDeDados dados) {
        var ficheiros = new FicheirosNaPasta(dados.caminho());
        ficheiros.limparTemporarios();
        return ficheiros;
    }

    @Bean
    IdentidadeDaInstalacao identidadeDaInstalacao(PastaDeDados dados) {
        return new ChaveDaInstalacao(dados.caminho());
    }

    /** O servidor só fala HTTPS. Vem no fim, para nenhuma propriedade server.ssl.* o poder desligar. */
    @Bean
    Https https(PastaDeDados dados) {
        var lido = CertificadoHttps.abrir(dados.caminho());
        registo.info("Impressão digital do certificado: {}", lido.impressaoDigital());
        return new Https(lido);
    }

    @Bean
    MoradaDoServidor moradaDoServidor(Https https, Environment ambiente) {
        return new MoradaNaRede(https.impressaoDigital, ambiente);
    }

    static final class Https implements WebServerFactoryCustomizer<ConfigurableWebServerFactory>, Ordered {
        private final SslBundle pacote;
        private final String impressaoDigital;

        private Https(CertificadoHttps lido) {
            this.impressaoDigital = lido.impressaoDigital();
            // O armazém só existe em memória; a palavra-passe é uma exigência da API, não protege nada.
            var senha = "em-memoria";
            try {
                var armazem = java.security.KeyStore.getInstance("PKCS12");
                armazem.load(null, null);
                armazem.setKeyEntry("gestpro", lido.chave(), senha.toCharArray(), new java.security.cert.Certificate[] {lido.certificado()});
                this.pacote = SslBundle.of(SslStoreBundle.of(armazem, senha, null), SslBundleKey.of(senha, "gestpro"),
                    SslOptions.of(null, new String[] {"TLSv1.3", "TLSv1.2"}));
            } catch (java.security.GeneralSecurityException | java.io.IOException e) {
                throw new IllegalStateException("Não é possível preparar o HTTPS.", e);
            }
        }

        @Override
        public void customize(ConfigurableWebServerFactory fabrica) {
            fabrica.setSsl(Ssl.forBundle("instalacao"));
            fabrica.setSslBundles(new DefaultSslBundleRegistry("instalacao", pacote));
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
