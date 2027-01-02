package endpointsdeteste;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import mz.gestpro.BaseDadosTeste;
import mz.gestpro.GestProServidor;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.licenciamento.ChavesDeLicenca;
import mz.gestpro.licenciamento.Emissor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.json.JsonMapper;

/**
 * O servidor verdadeiro para a prova ponta a ponta (cliente/e2e). De teste só tem a chave pública efémera, os
 * endpoints por módulo e o relógio, que se adianta escrevendo segundos no ficheiro «adianto» da pasta recebida.
 */
public final class ServidorDeProva {
    private ServidorDeProva() {}

    public static void main(String[] args) throws IOException {
        var pasta = Path.of(args[0]);
        var contexto = new SpringApplicationBuilder(GestProServidor.class, Pecas.class, EndpointsDeTeste.ModulosDeTeste.class)
            .initializers(new BaseDadosTeste())
            .run("--server.port=0", "--prova.pasta=" + pasta);
        escreverLicencas(pasta, contexto.getBean(Emissor.class), contexto.getBean(IdentidadeDaInstalacao.class));
        System.out.println("PRONTO " + JsonMapper.shared().writeValueAsString(Map.of(
            "porto", Integer.parseInt(contexto.getEnvironment().getRequiredProperty("local.server.port")),
            "dados", contexto.getEnvironment().getRequiredProperty("gestpro.dados"))));
    }

    private static void escreverLicencas(Path pasta, Emissor emissor, IdentidadeDaInstalacao esta) throws IOException {
        var agora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var fim = agora.plus(Duration.ofDays(60));
        var conjuntos = List.of(
            List.of("FATURACAO"),
            List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS"),
            List.of("TESOURARIA", "RH"),
            List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS", "COMPRAS", "PRODUCAO"));
        for (int i = 0; i < conjuntos.size(); i++) escrever(pasta, "revisao-" + (i + 1), emissor.licenca(esta, i + 1, agora, fim, modulos(conjuntos.get(i))));
        escrever(pasta, "revisao-5", emissor.licenca(esta, 5, agora, agora.plus(Duration.ofDays(400)), modulos(conjuntos.get(3))));

        escrever(pasta, "demonstracao", emissor.licenca(esta, 1, agora, fim, c -> c.put("tipo", "DEMONSTRACAO")));

        var boa = emissor.licenca(esta, 9, agora, fim, modulos(conjuntos.get(3)));
        var partes = boa.split("\\.");
        escrever(pasta, "alterada", partes[0] + "." + trocar(partes[1], "\"revisao\":9", "\"revisao\":8") + "." + partes[2]);
        escrever(pasta, "sem-assinatura", partes[0] + "." + partes[1] + ".");
        escrever(pasta, "kid-desconhecido", trocar(partes[0], "efemera-1", "outra-1") + "." + partes[1] + "." + partes[2]);
        escrever(pasta, "sem-validade", emissor.licenca(esta, 9, agora, fim, c -> c.remove("validaAte")));
        escrever(pasta, "outra-instalacao", emissor.licenca(new IdentidadeDaInstalacao() {
            @Override
            public String id() {
                return "outra";
            }

            @Override
            public byte[] chavePublica() {
                return new byte[] {1};
            }
        }, 9, agora, fim, c -> {}));
    }

    private static Consumer<Map<String, Object>> modulos(List<String> modulos) {
        return c -> c.put("modulos", modulos);
    }

    private static String trocar(String parte, String antes, String depois) {
        var texto = new String(Base64.getUrlDecoder().decode(parte), StandardCharsets.UTF_8);
        if (!texto.contains(antes)) throw new IllegalStateException("Falta «" + antes + "»");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(texto.replace(antes, depois).getBytes(StandardCharsets.UTF_8));
    }

    private static void escrever(Path pasta, String nome, String jws) throws IOException {
        Files.writeString(pasta.resolve(nome + ".lic"), jws);
    }

    @TestConfiguration
    static class Pecas {
        @Bean
        Emissor emissor() {
            return new Emissor();
        }

        @Bean
        @Primary
        ChavesDeLicenca chavesDeProva(Emissor emissor) {
            return emissor.chaves();
        }

        @Bean
        @Primary
        Clock relogioDeProva(@org.springframework.beans.factory.annotation.Value("${prova.pasta}") Path pasta) {
            return new Adiantado(Clock.systemUTC(), pasta.resolve("adianto"));
        }

        /** Como se o RH já tivesse sido usado: sem direito, fica em Leitura em vez de desaparecer. */
        @Bean
        UsoDoModulo oRhJaFoiUsado() {
            return new UsoDoModulo() {
                @Override
                public Modulo modulo() {
                    return Modulo.RH;
                }

                @Override
                public boolean jaUsado() {
                    return true;
                }
            };
        }
    }

    private static final class Adiantado extends Clock {
        private final Clock base;
        private final Path adianto;

        Adiantado(Clock base, Path adianto) {
            this.base = base;
            this.adianto = adianto;
        }

        @Override
        public Instant instant() {
            try {
                return base.instant().plusSeconds(Long.parseLong(Files.readString(adianto).strip()));
            } catch (NoSuchFileException e) {
                return base.instant();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zona) {
            return new Adiantado(base.withZone(zona), adianto);
        }
    }
}
