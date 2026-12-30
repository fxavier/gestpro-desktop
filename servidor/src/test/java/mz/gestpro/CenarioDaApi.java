package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import mz.gestpro.arranque.ClienteFixado;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.licenciamento.ChavesDeLicenca;
import mz.gestpro.licenciamento.Emissor;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O servidor por HTTPS, com administrador, licença de uma chave efémera e o relógio de teste. */
@TesteDoServidor
@Import(CenarioDaApi.Pecas.class)
public abstract class CenarioDaApi {
    /** Quem precisar de outro dia declara {@code teste.inicio}: o servidor não aceita andar para trás. */
    protected static final Instant INICIO = Instant.parse("2027-01-15T09:00:00Z");
    protected static final String PALAVRA_PASSE = "palavra-passe boa";
    private static final AtomicInteger SEQUENCIA = new AtomicInteger();

    @LocalServerPort protected int porto;
    @Value("${gestpro.dados}") protected String dados;
    @Autowired protected Emissor emissor;
    @Autowired protected IdentidadeDaInstalacao instalacao;
    @Autowired protected Ficheiros ficheiros;
    @Autowired protected Relogio relogio;
    protected String admin;

    public record R(int estado, JsonNode corpo) {
        public CodigoErro codigo() {
            return estado >= 400 && corpo != null && corpo.has("codigo") ? CodigoErro.valueOf(corpo.get("codigo").asString()) : null;
        }

        public String texto(String campo) {
            return corpo.has(campo) ? corpo.get(campo).asString() : null;
        }
    }

    /** Uma resposta que pode não ser JSON. */
    public record Bytes(int estado, String tipo, byte[] corpo) {
        public CodigoErro codigo() {
            return estado < 400 ? null : CodigoErro.valueOf(JsonMapper.shared().readTree(corpo).get("codigo").asString());
        }
    }

    @BeforeEach
    void administrador() {
        relogio.agora = relogio.inicio;
        if (pedir("GET", "/arranque", null, null).corpo().get("faltaAdministrador").asBoolean()) {
            var codigo = new String(ficheiros.ler("arranque/codigo-administrador.txt").orElseThrow(), StandardCharsets.UTF_8);
            assertThat(pedir("POST", "/arranque/administrador", null, Map.of("codigoArranque", codigo, "nomeUtilizador", "admin", "nome", "Ana",
                "palavraPasse", PALAVRA_PASSE)).estado()).isEqualTo(201);
        }
        admin = entrar("admin");
        if (comLicenca()) licenciar();
    }

    protected boolean comLicenca() {
        return true;
    }

    /** Sem limites: os testes que partilham a base criam cada um os seus utilizadores e armazéns. */
    protected void alterarLicenca(Map<String, Object> licenca) {
        licenca.put("limites", com(Map.of(), "utilizadores", null, "postos", null, "armazens", null));
    }

    private void licenciar() {
        var situacao = pedir("GET", "/licenca", admin, null);
        if (situacao.corpo().get("situacao").asString().equals("VALIDA")) return;
        var ficheiro = emissor.licenca(instalacao, 1, relogio.inicio, relogio.inicio.plus(Duration.ofDays(200)), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    protected String entrar(String nome) {
        var r = pedir("POST", "/sessao", null, Map.of("nomeUtilizador", nome, "palavraPasse", PALAVRA_PASSE));
        assertThat(r.estado()).isEqualTo(201);
        return r.corpo().get("testemunho").asString();
    }

    protected String entrarComo(String papel) {
        var nome = "u" + unico();
        assertThat(pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE,
            "papeis", List.of(papel))).estado()).isEqualTo(201);
        return entrar(nome);
    }

    /** Nove algarismos diferentes em cada chamada, para os testes partilharem a base sem se cruzarem. */
    protected static String unico() {
        return String.valueOf(100_000_000 + SEQUENCIA.incrementAndGet());
    }

    protected static Map<String, Object> com(Map<String, Object> base, Object... chavesEValores) {
        var copia = new HashMap<>(base);
        for (int i = 0; i < chavesEValores.length; i += 2) copia.put((String) chavesEValores[i], chavesEValores[i + 1]);
        return copia;
    }

    protected static String url(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    protected void recusaOCampo(String metodo, String caminho, Object corpo, String campo) {
        var r = pedir(metodo, caminho, admin, corpo);
        assertThat(r.codigo()).as("%s: %s", campo, corpo).isEqualTo(CodigoErro.PEDIDO_INVALIDO);
        assertThat(r.corpo().get("campos").propertyNames()).as("%s", corpo).containsExactly(campo);
    }

    protected static <T> List<T> aoMesmoTempo(int vezes, IntFunction<T> pedido) throws Exception {
        try (var fios = Executors.newFixedThreadPool(vezes)) {
            var tarefas = IntStream.range(0, vezes).<Callable<T>>mapToObj(i -> () -> pedido.apply(i)).toList();
            var resultados = new ArrayList<T>();
            for (var f : fios.invokeAll(tarefas)) resultados.add(f.get());
            return resultados;
        }
    }

    /** Um corpo em texto vai tal e qual: serve para o que o Java não sabe codificar, como um substituto solto. */
    protected R pedir(String metodo, String caminho, String testemunho, Object corpo) {
        var r = enviar(metodo, caminho, testemunho, corpo);
        return new R(r.statusCode(), r.body().length == 0 ? null : JsonMapper.shared().readTree(r.body()));
    }

    protected Bytes pedirBytes(String caminho, String testemunho) {
        var r = enviar("GET", caminho, testemunho, null);
        return new Bytes(r.statusCode(), r.headers().firstValue("Content-Type").orElse(null), r.body());
    }

    protected static String json(Object corpo) {
        return corpo instanceof String json ? json : JsonMapper.shared().writeValueAsString(corpo);
    }

    private HttpResponse<byte[]> enviar(String metodo, String caminho, String testemunho, Object corpo) {
        var pedido = HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1" + caminho))
            .timeout(Duration.ofSeconds(30)).version(HttpClient.Version.HTTP_1_1).header("Content-Type", "application/json")
            .method(metodo, corpo == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json(corpo)));
        if (testemunho != null) pedido.header("Authorization", "Bearer " + testemunho);
        try (var cliente = ClienteFixado.cliente(dados)) {
            return cliente.send(pedido.build(), BodyHandlers.ofByteArray());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected static class Relogio extends Clock {
        final Instant inicio;
        public volatile Instant agora;

        Relogio(Instant inicio) {
            this.inicio = inicio;
            this.agora = inicio;
        }

        @Override
        public Instant instant() {
            return agora;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            throw new UnsupportedOperationException();
        }
    }

    @TestConfiguration
    static class Pecas {
        @Bean
        @Primary
        Relogio relogioDeTeste(@Value("${teste.inicio:2027-01-15T09:00:00Z}") Instant inicio) {
            return new Relogio(inicio);
        }

        @Bean
        Emissor emissor() {
            return new Emissor();
        }

        @Bean
        @Primary
        ChavesDeLicenca chavesDeTeste(Emissor emissor) {
            return emissor.chaves();
        }
    }
}
