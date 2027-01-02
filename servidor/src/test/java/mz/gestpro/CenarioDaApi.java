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
import java.util.concurrent.ConcurrentHashMap;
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
import mz.gestpro.nucleo.ChavesDeTaxas;
import mz.gestpro.nucleo.EmissorDeTaxas;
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
    /** Por pasta de dados, como {@link PostosDeTeste}. */
    protected static final Map<String, String> RECUPERACAO = new ConcurrentHashMap<>();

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
            var segredo = PostosDeTeste.novoSegredo();
            var criado = pedirDe(segredo, "POST", "/arranque/administrador", null, Map.of("codigoArranque", codigo, "nomeUtilizador", "admin", "nome", "Ana",
                "palavraPasse", PALAVRA_PASSE));
            assertThat(criado.estado()).isEqualTo(201);
            PostosDeTeste.principal(dados, segredo);
            RECUPERACAO.put(dados, criado.texto("codigoRecuperacao"));
        }
        admin = entrar("admin");
        if (comLicenca()) licenciar();
    }

    protected boolean comLicenca() {
        return true;
    }

    /** Sem limites: os testes que partilham a base criam cada um os seus utilizadores, Postos e armazéns. */
    protected void alterarLicenca(Map<String, Object> licenca) {
        licenca.put("limites", com(Map.of(), "utilizadores", null, "postos", null, "armazens", null));
    }

    private void licenciar() {
        var situacao = pedir("GET", "/licenca", admin, null);
        if (situacao.corpo().get("situacao").asString().equals("VALIDA")) return;
        var ficheiro = emissor.licenca(instalacao, 1, relogio.inicio, relogio.inicio.plus(Duration.ofDays(200)), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    /** Um Posto só tem uma sessão: cada pessoa entra no seu, e o administrador no principal. */
    protected String entrar(String nome) {
        return entrar(nome, nome.equals("admin") ? PostosDeTeste.principal(dados) : emparelhar());
    }

    protected String entrar(String nome, String segredo) {
        var r = pedirDe(segredo, "POST", "/sessao", null, Map.of("nomeUtilizador", nome, "palavraPasse", PALAVRA_PASSE));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        PostosDeTeste.abriu(r.texto("testemunho"), segredo);
        return r.texto("testemunho");
    }

    /** Um Posto novo, como em produção: o administrador gera o código e o Posto gasta-o. Devolve o segredo. */
    protected String emparelhar() {
        // Um de cada vez: um código novo anula o anterior do mesmo administrador.
        synchronized (RECUPERACAO) {
            var segredo = PostosDeTeste.novoSegredo();
            var novo = pedirDe(segredo, "POST", "/postos", null, Map.of("codigo", codigoDeEmparelhamento(admin), "nome", "Balcão " + unico()));
            assertThat(novo.estado()).as("%s", novo.corpo()).isEqualTo(201);
            PostosDeTeste.ID.put(segredo, novo.texto("id"));
            return segredo;
        }
    }

    /** O id do Posto onde esta pessoa entrou. */
    protected String postoDe(String testemunho) {
        return PostosDeTeste.ID.computeIfAbsent(PostosDeTeste.da(testemunho, dados), s -> pedir("GET", "/postos", testemunho, null).corpo().get("itens").valueStream()
            .filter(p -> p.get("esteProprio").asBoolean()).findFirst().orElseThrow().get("id").asString());
    }

    protected String codigoDeEmparelhamento(String administrador) {
        var r = pedir("POST", "/postos/codigos", administrador, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("codigo");
    }

    /** Muda de cada vez que se usa. */
    protected String codigoDeRecuperacao() {
        return RECUPERACAO.get(dados);
    }

    /** Repõe o acesso do administrador, com a mesma palavra-passe, a partir do Posto com este segredo. */
    protected R recuperar(String segredo, String codigo) {
        var r = pedirDe(segredo, "POST", "/recuperacao", null, Map.of("codigoRecuperacao", codigo, "nomeUtilizador", "admin", "palavraPasse", PALAVRA_PASSE));
        if (r.estado() == 200) RECUPERACAO.put(dados, r.texto("codigoRecuperacao"));
        return r;
    }

    protected String entrarComo(String papel) {
        var nome = "u" + unico();
        assertThat(pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE,
            "papeis", List.of(papel))).estado()).isEqualTo(201);
        return entrar(nome);
    }

    /** Com a sessão renovada. O servidor aceita um relógio acertado para trás até cinco minutos: é como o mês de hoje pode já estar apurado ou fechado. */
    protected void irPara(String instante) {
        relogio.agora = Instant.parse(instante);
        admin = entrar("admin");
    }

    protected R doMes(String metodo, String caminho, Object corpo) {
        return pedir(metodo, "/contabilidade/periodos/" + caminho, admin, corpo);
    }

    protected JsonNode apurarOMes(String mes) {
        var r = doMes("POST", mes + "/iva", null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.corpo();
    }

    /** Já apurado. Faz antes a verificação dos documentos, que o fecho exige. */
    protected JsonNode fecharOMes(String mes) {
        assertThat(pedir("GET", "/faturas/integridade", admin, null).estado()).isEqualTo(200);
        var r = doMes("POST", mes + "/fecho", Map.of("id", java.util.UUID.randomUUID()));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.corpo();
    }

    protected void reabrirOMes(String mes) {
        var r = doMes("POST", mes + "/reabertura", Map.of("motivo", "Faltava um papel do mês"));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
    }

    protected void estornarOMes(String mes) {
        var r = doMes("POST", mes + "/iva/estorno", Map.of("motivo", "Faltava um papel do mês"));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
    }

    /** Nove algarismos diferentes em cada chamada, para os testes partilharem a base sem se cruzarem. */
    protected static String unico() {
        return String.valueOf(100_000_000 + SEQUENCIA.incrementAndGet());
    }

    /** A categoria com a taxa que o gespro guarda no produto: os cenários da paridade trazem o número. */
    protected static String categoriaIva(String taxa) {
        return Map.of("0", "ISENTA", "0.05", "REDUZIDA", "0.16", "NORMAL").get(new java.math.BigDecimal(taxa).stripTrailingZeros().toPlainString());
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
        return pedirDe(PostosDeTeste.da(testemunho, dados), metodo, caminho, testemunho, corpo);
    }

    /** De um certo Posto, ou de nenhum se o segredo for nulo. Os cabeçalhos vêm aos pares. */
    protected R pedirDe(String segredo, String metodo, String caminho, String testemunho, Object corpo, String... cabecalhos) {
        return resposta(enviar(segredo, metodo, caminho, testemunho, corpo, cabecalhos));
    }

    private static R resposta(HttpResponse<byte[]> r) {
        return new R(r.statusCode(), r.body().length == 0 ? null : JsonMapper.shared().readTree(r.body()));
    }

    protected Bytes pedirBytes(String caminho, String testemunho) {
        var r = enviar(PostosDeTeste.da(testemunho, dados), "GET", caminho, testemunho, null);
        return new Bytes(r.statusCode(), r.headers().firstValue("Content-Type").orElse(null), r.body());
    }

    protected static String json(Object corpo) {
        return corpo instanceof String json ? json : JsonMapper.shared().writeValueAsString(corpo);
    }

    protected HttpResponse<byte[]> enviar(String segredo, String metodo, String caminho, String testemunho, Object corpo, String... cabecalhos) {
        var pedido = HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1" + caminho))
            .timeout(Duration.ofSeconds(30)).version(HttpClient.Version.HTTP_1_1).header("Content-Type", "application/json")
            .method(metodo, corpo == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json(corpo)));
        if (testemunho != null) pedido.header("Authorization", "Bearer " + testemunho);
        if (segredo != null) pedido.header(PostosDeTeste.CABECALHO, segredo);
        if (cabecalhos.length > 0) pedido.headers(cabecalhos);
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
        EmissorDeTaxas emissorDeTaxas() {
            return new EmissorDeTaxas();
        }

        @Bean
        @Primary
        ChavesDeTaxas chavesDeTaxasDeTeste(EmissorDeTaxas emissor) {
            return emissor.chaves();
        }

        @Bean
        @Primary
        ChavesDeLicenca chavesDeTeste(Emissor emissor) {
            return emissor.chaves();
        }
    }
}
