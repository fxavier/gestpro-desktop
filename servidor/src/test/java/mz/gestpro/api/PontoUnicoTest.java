package mz.gestpro.api;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import endpointsdeteste.EndpointsDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.arranque.ClienteFixado;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.licenciamento.ChavesDeLicenca;
import mz.gestpro.licenciamento.Emissor;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O servidor por HTTPS com o certificado fixado, com licenças verdadeiras de uma chave efémera, contas verdadeiras e só o relógio de teste. */
@TesteDoServidor
@Import({PontoUnicoTest.Pecas.class, EndpointsDeTeste.ModulosDeTeste.class, EndpointsDeTeste.TransaccoesDeTeste.class})
class PontoUnicoTest {
    static final Instant INICIO = Instant.parse("2027-01-15T09:00:00Z");
    static final Instant FIM = Instant.parse("2027-07-15T21:59:59Z");
    static final String PALAVRA_PASSE = "palavra-passe boa";
    static final Set<Modulo> VENDIDOS = EnumSet.complementOf(EnumSet.of(Modulo.NUCLEO));
    /** Uma por contexto: a Instalação e a sequência de Revisões atravessam os testes, como em produção. */
    private static int revisao;
    private static int nomes;

    @LocalServerPort int porto;
    @Value("${gestpro.dados}") String dados;
    @Autowired Emissor emissor;
    @Autowired IdentidadeDaInstalacao instalacao;
    @Autowired Ficheiros ficheiros;
    @Autowired Relogio relogio;
    @Autowired EndpointsDeTeste.TransaccoesDeTeste transaccoes;
    @Autowired DSLContext bd;
    private String admin;

    record R(int estado, JsonNode corpo, String tipo) {
        CodigoErro codigo() {
            return corpo != null && corpo.has("codigo") ? CodigoErro.valueOf(corpo.get("codigo").asString()) : null;
        }
    }

    @BeforeEach
    void instalacaoComAdministradorELicenca() {
        relogio.agora = INICIO;
        if (pedir("GET", "/arranque", null, null).corpo().get("faltaAdministrador").asBoolean()) {
            var codigo = new String(ficheiros.ler("arranque/codigo-administrador.txt").orElseThrow(), StandardCharsets.UTF_8);
            var segredo = PostosDeTeste.novoSegredo();
            var criado = enviarDe(segredo, "POST", "/arranque/administrador", null, corpo(Map.of("codigoArranque", codigo, "nomeUtilizador", "admin", "nome", "Ana",
                "palavraPasse", PALAVRA_PASSE)));
            assertThat(criado.estado()).isEqualTo(201);
            PostosDeTeste.principal(dados, segredo);
        }
        admin = entrar("admin");
        // O relógio pode ter ficado adiantado por outro teste: corrige-se como em produção.
        assertThat(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, INICIO))).estado()).isEqualTo(204);
        licenciar(VENDIDOS, null);
    }

    @Test
    void cadaModuloSoRespondeSeEstiverNaLicenca() {
        licenciar(EnumSet.of(Modulo.FATURACAO, Modulo.INVENTARIO), null);
        for (var modulo : VENDIDOS) {
            var direito = modulo == Modulo.FATURACAO || modulo == Modulo.INVENTARIO;
            // Só o RH já foi usado: perde a escrita mas não a consulta.
            var consulta = direito || modulo == Modulo.RH;
            assertThat(pedir("GET", "/teste/" + modulo, admin, null).codigo()).as("consultar %s", modulo).isEqualTo(consulta ? null : MODULO_INDISPONIVEL);
            assertThat(pedir("POST", "/teste/" + modulo, admin, null).codigo()).as("gravar em %s", modulo)
                .isEqualTo(direito ? null : modulo == Modulo.RH ? MODULO_EM_LEITURA : MODULO_INDISPONIVEL);
        }
    }

    /** Fechar o que ficou a meio passa num Módulo em Leitura e com a Instalação em Leitura, mas nunca sem sessão. */
    @Test
    void emLeituraSoSeFechaOQueFicouAMeio() {
        licenciar(EnumSet.of(Modulo.FATURACAO), null);
        assertThat(pedir("POST", "/teste/RH", admin, null).codigo()).isEqualTo(MODULO_EM_LEITURA);
        assertThat(pedir("POST", "/teste/encerramento", admin, null).estado()).isEqualTo(200);

        licenciar(VENDIDOS, null);
        relogio.agora = FIM.plus(Duration.ofDays(16));
        admin = entrar("admin");
        assertThat(pedir("POST", "/teste/RH", admin, null).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(pedir("POST", "/teste/encerramento", admin, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/teste/encerramento", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
    }

    @Test
    void umModuloDesligadoNaoRespondeELigarRepoe() {
        assertThat(pedir("DELETE", "/modulos/VENDAS_POS/ligacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/teste/VENDAS_POS", admin, null).codigo()).isEqualTo(MODULO_DESLIGADO);
        assertThat(pedir("PUT", "/modulos/VENDAS_POS/ligacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/teste/VENDAS_POS", admin, null).estado()).isEqualTo(200);
    }

    @Test
    void depoisDaToleranciaSoPassaOQueNaoIniciaNada() {
        relogio.agora = FIM.plus(Duration.ofDays(15));
        admin = entrar("admin");
        assertThat(pedir("POST", "/teste/RH", admin, null).estado()).isEqualTo(200);
        relogio.agora = FIM.plus(Duration.ofDays(15)).plusSeconds(1);
        assertThat(pedir("GET", "/teste/RH", admin, null).estado()).isEqualTo(200);
        for (var caminho : List.of("/teste/RH", "/teste/emissao", "/teste/grava-e-recusa"))
            assertThat(pedir("POST", caminho, admin, null).codigo()).as(caminho).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(pedir("DELETE", "/modulos/RH/ligacao", admin, null).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("situacao").asString()).isEqualTo("LEITURA");

        var nova = emissor.licenca(instalacao, ++revisao, INICIO, FIM.plus(Duration.ofDays(365)), c -> c.put("modulos", List.of("RH")));
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", nova)).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/teste/RH", admin, null).estado()).isEqualTo(200);
    }

    @Test
    void comORelogioRecuadoSoAEmissaoPara() {
        assertThat(pedir("POST", "/teste/emissao", admin, null).estado()).isEqualTo(200);
        relogio.agora = INICIO.minus(Duration.ofMinutes(5)).minusSeconds(1);
        assertThat(pedir("POST", "/teste/emissao", admin, null).codigo()).isEqualTo(RELOGIO_RECUADO);
        assertThat(pedir("GET", "/teste/FATURACAO", admin, null).estado()).isEqualTo(200);
        assertThat(pedir("POST", "/teste/FATURACAO", admin, null).estado()).isEqualTo(200);
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("relogioRecuado").asBoolean()).isTrue();
    }

    @Test
    void comALicencaExpiradaAtrasarORelogioNaoRepoeAEscritaEODesbloqueioSim() {
        relogio.agora = FIM.plus(Duration.ofDays(16));
        admin = entrar("admin");
        assertThat(pedir("POST", "/teste/RH", admin, null).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        relogio.agora = INICIO;
        assertThat(pedir("POST", "/teste/RH", admin, null).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(pedir("GET", "/teste/RH", admin, null).estado()).isEqualTo(200);
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("situacao").asString()).isEqualTo("LEITURA");
        assertThat(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, INICIO))).estado()).isEqualTo(204);
        assertThat(pedir("POST", "/teste/RH", admin, null).estado()).isEqualTo(200);
    }

    @Test
    void aOrdemESessaoModuloPermissao() {
        licenciar(EnumSet.of(Modulo.FATURACAO), null);
        assertThat(pedir("POST", "/teste/VENDAS_POS", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        // Sem o módulo e sem a permissão, responde o módulo.
        assertThat(pedir("POST", "/teste/permissao", admin, null).codigo()).isEqualTo(MODULO_EM_LEITURA);
        licenciar(EnumSet.of(Modulo.RH), null);
        assertThat(pedir("POST", "/teste/permissao", admin, null).codigo()).isEqualTo(SEM_PERMISSAO);
        // Um corpo inválido só se comenta a quem pode fazer a operação.
        assertThat(pedir("POST", "/utilizadores", null, Map.of()).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("POST", "/utilizadores", entrar(criar("OPERADOR")), Map.of()).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void umaRecusaDesfazATransaccaoToda() {
        assertThat(pedir("POST", "/teste/grava-e-recusa", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(transaccoes.dentro.get()).isTrue();
        assertThat(pedir("GET", "/utilizadores", admin, null).corpo().toString()).contains("\"admin\"").doesNotContain("desfeito");
    }

    @Test
    void osImpedimentosChegamTodosEComOsSeusDados() {
        var r = pedir("POST", "/teste/impedimentos", admin, null);
        assertThat(r.codigo()).isEqualTo(PERIODO_COM_IMPEDIMENTOS);
        var impedimentos = r.corpo().get("impedimentos");
        assertThat(impedimentos.size()).isEqualTo(2);
        assertThat(impedimentos.get(0).toString()).isEqualTo("{\"codigo\":\"IVA_POR_APURAR\",\"dados\":{}}");
        assertThat(impedimentos.get(1).get("codigo").asString()).isEqualTo("CAIXA_ABERTO");
        assertThat(impedimentos.get(1).get("dados").get("terminais").get(0).get("nome").asString()).isEqualTo("Balcão");
        assertThat(r.corpo().has("detalhes")).isFalse();
        assertThat(pedir("GET", "/nada", admin, null).corpo().has("impedimentos")).as("nas outras recusas nem aparece").isFalse();
    }

    @Test
    void oQueNaoDeclaraAOperacaoNaoExiste() {
        transaccoes.dentro.set(false);
        assertThat(pedir("GET", "/teste/sem-declaracao", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(transaccoes.dentro.get()).isFalse();
        assertThat(pedir("GET", "/nada", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        assertThat(pedir("GET", "/nada", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("PUT", "/utilizadores", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void osErrosSaoOsDoContratoESemPormenoresInternos(CapturedOutput registos) {
        var interno = pedir("GET", "/teste/rebenta", admin, null);
        assertThat(interno.codigo()).isEqualTo(ERRO_INTERNO);
        assertThat(interno.corpo().toString()).doesNotContain("segredo");
        assertThat(registos.getOut()).contains("segredo interno");

        var invalido = pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", "Com Espaço", "nome", "X", "palavraPasse", "curta", "papeis", List.of("OPERADOR")));
        assertThat(invalido.codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(invalido.tipo()).startsWith("application/problem+json");
        assertThat(invalido.corpo().get("type").asString()).isEqualTo("about:blank");
        assertThat(invalido.corpo().get("campos").propertyNames()).containsExactlyInAnyOrder("nomeUtilizador", "palavraPasse");
        assertThat(invalido.corpo().toString()).doesNotContain("curta", "Com Espaço");

        assertThat(pedir("PUT", "/modulos/NAO_HA/ligacao", admin, null).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("PUT", "/utilizadores/1/activacao", admin, null).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", "lixo")).codigo()).isEqualTo(LICENCA_ILEGIVEL);
    }

    /** O espaço em branco não conta para o tamanho do campo: só o limite do corpo o pode recusar. */
    @Test
    void umCorpoDemasiadoGrandeERecusadoAntesDaSessao() {
        var grande = "{\"ficheiro\":\"lixo\"" + " ".repeat(LimiteDoCorpo.MAXIMO) + "}";
        assertThat(enviar("PUT", "/licenca", null, BodyPublishers.ofString(grande)).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(enviar("PUT", "/licenca", admin, BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream("{}".getBytes()))).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(enviar("PUT", "/licenca", admin, BodyPublishers.ofString(grande.substring(0, 60_000) + "}")).codigo()).isEqualTo(LICENCA_ILEGIVEL);
    }

    @Test
    void osPormenoresDoPostgresqlNaoChegamAosRegistos() {
        assertThatThrownBy(() -> bd.execute("INSERT INTO permissao SELECT * FROM permissao WHERE codigo = 'rh:ver'"))
            .hasStackTraceContaining("duplicate key").satisfies(e -> {
                for (Throwable c = e; c != null; c = c.getCause()) assertThat(c.getMessage()).doesNotContain("(rh:ver)");
            });
    }

    @Test
    void oLimiteDaLicencaValeAoCriarEAoActivarMesmoEmSimultaneo() throws Exception {
        var antigo = criar("OPERADOR");
        var id = idDe(antigo);
        assertThat(pedir("DELETE", "/utilizadores/" + id + "/activacao", admin, null).estado()).isEqualTo(204);
        int activos = activos();
        licenciar(VENDIDOS, activos + 1);

        Callable<CodigoErro> pedidoDeCriacao = () -> novo("OPERADOR").codigo();
        try (var fios = Executors.newFixedThreadPool(4)) {
            var codigos = Stream.of(1, 2, 3, 4).map(i -> fios.submit(pedidoDeCriacao)).toList().stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
            assertThat(codigos).containsOnlyOnce((CodigoErro) null).filteredOn(c -> c != null).hasSize(3).containsOnly(LIMITE_DE_UTILIZADORES);
        }
        assertThat(activos()).isEqualTo(activos + 1);
        assertThat(pedir("PUT", "/utilizadores/" + id + "/activacao", admin, null).codigo()).isEqualTo(LIMITE_DE_UTILIZADORES);
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("excedida").asBoolean()).isFalse();

        licenciar(VENDIDOS, 1);
        assertThat(pedir("GET", "/licenca", admin, null).corpo().get("excedida").asBoolean()).isTrue();
        // Excedida não tira nada a ninguém: activar quem já está activo continua a não fazer nada.
        assertThat(pedir("PUT", "/utilizadores/" + idDe("admin") + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(activos()).isEqualTo(activos + 1);
    }

    @Test
    void umGestorNaoCriaNemDesactivaAdministradores() {
        var gestor = entrar(criar("GESTOR"));
        assertThat(pedir("POST", "/utilizadores", gestor, Map.of("nomeUtilizador", "intruso", "nome", "X", "palavraPasse", PALAVRA_PASSE,
            "papeis", List.of("ADMIN"))).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("DELETE", "/utilizadores/" + idDe("admin") + "/activacao", gestor, null).codigo()).isEqualTo(SEM_PERMISSAO);
    }

    @Test
    void asPermissoesDaSessaoSeguemOsModulos() {
        licenciar(EnumSet.of(Modulo.FATURACAO), null);
        var permissoes = pedir("GET", "/sessao", admin, null).corpo().get("permissoes").toString();
        assertThat(permissoes).contains("\"faturacao:fatura:emitir\"", "\"admin:gerir_utilizadores\"", "\"rh:ver\"").doesNotContain("\"producao:", "\"rh:criar\"");
    }

    @Test
    void aInstalacaoOsModulosEAFormaDaLicencaSaoOsDoContrato() {
        licenciar(EnumSet.of(Modulo.INVENTARIO, Modulo.COMPRAS), 5);
        var pedido = pedir("GET", "/instalacao", admin, null).corpo();
        assertThat(pedido.get("versao").asInt()).isEqualTo(1);
        assertThat(pedido.get("id").asString()).isEqualTo(instalacao.id());

        var modulos = pedir("GET", "/modulos", admin, null).corpo();
        assertThat(modulos).hasSize(15);
        assertThat(modulos.get(6).toString()).isEqualTo("{\"codigo\":\"COMPRAS\",\"nome\":\"Compras\",\"estado\":\"ACTIVO\",\"licenciado\":true,\"dependeDe\":[\"INVENTARIO\"]}");

        var licenca = pedir("GET", "/licenca", admin, null).corpo();
        assertThat(licenca.propertyNames()).containsExactlyInAnyOrder("situacao", "relogioRecuado", "excedida", "revisao", "cliente", "validaAte", "toleranciaAte", "diasRestantes", "limites");
        assertThat(licenca.get("validaAte").asString()).isEqualTo("2027-07-15T21:59:59Z");
        assertThat(licenca.get("limites").get("armazens").isNull()).isTrue();
    }

    @Test
    void sairTerminaASessaoEMudarAPalavraPasseGuardaATentativaFalhada() {
        var nome = criar("OPERADOR");
        var sessao = entrar(nome);
        var errada = Map.of("actual", "não é esta", "nova", "outra palavra-passe");
        Stream.generate(() -> pedir("PUT", "/sessao/palavra-passe", sessao, errada).codigo()).limit(10).forEach(c -> assertThat(c).isEqualTo(CREDENCIAIS_INVALIDAS));
        assertThat(pedir("PUT", "/sessao/palavra-passe", sessao, errada).codigo()).isEqualTo(CONTA_BLOQUEADA);
        assertThat(pedir("DELETE", "/sessao", sessao, null).estado()).isEqualTo(204);
        assertThat(pedir("GET", "/sessao", sessao, null).codigo()).isEqualTo(SESSAO_INVALIDA);
    }

    private void licenciar(Set<Modulo> modulos, Integer utilizadores) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, INICIO, FIM, c -> {
            c.put("modulos", modulos.stream().map(Enum::name).toList());
            var limites = new java.util.HashMap<String, Object>();
            limites.put("utilizadores", utilizadores);
            limites.put("postos", null);
            limites.put("armazens", null);
            c.put("limites", limites);
        });
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    private R novo(String papel) {
        String nome;
        synchronized (PontoUnicoTest.class) {
            nome = "u" + 100 + ++nomes;
        }
        return pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of(papel)));
    }

    private String criar(String papel) {
        var r = novo(papel);
        assertThat(r.estado()).isEqualTo(201);
        return r.corpo().get("nomeUtilizador").asString();
    }

    private String entrar(String nome) {
        // Um Posto só tem uma sessão: cada pessoa entra no seu, e o administrador no principal.
        var segredo = nome.equals("admin") ? PostosDeTeste.principal(dados) : PostosDeTeste.novoSegredo();
        if (!nome.equals("admin")) enviarDe(segredo, "POST", "/postos", null,
            corpo(Map.of("codigo", pedir("POST", "/postos/codigos", admin, null).corpo().get("codigo").asString(), "nome", "Balcão de " + nome)));
        var r = enviarDe(segredo, "POST", "/sessao", null, corpo(Map.of("nomeUtilizador", nome, "palavraPasse", PALAVRA_PASSE)));
        assertThat(r.estado()).isEqualTo(201);
        var testemunho = r.corpo().get("testemunho").asString();
        PostosDeTeste.abriu(testemunho, segredo);
        return testemunho;
    }

    private String idDe(String nome) {
        return utilizadores().filter(u -> u.get("nomeUtilizador").asString().equals(nome)).findFirst().orElseThrow().get("id").asString();
    }

    private int activos() {
        return (int) utilizadores().filter(u -> u.get("activo").asBoolean()).count();
    }

    private Stream<JsonNode> utilizadores() {
        return pedir("GET", "/utilizadores", admin, null).corpo().valueStream();
    }

    private R pedir(String metodo, String caminho, String testemunho, Object corpo) {
        return enviar(metodo, caminho, testemunho, corpo(corpo));
    }

    private static HttpRequest.BodyPublisher corpo(Object corpo) {
        return corpo == null ? BodyPublishers.noBody() : BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(corpo));
    }

    private R enviar(String metodo, String caminho, String testemunho, HttpRequest.BodyPublisher corpo) {
        return enviarDe(PostosDeTeste.da(testemunho, dados), metodo, caminho, testemunho, corpo);
    }

    private R enviarDe(String segredo, String metodo, String caminho, String testemunho, HttpRequest.BodyPublisher corpo) {
        var pedido = HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1" + caminho))
            .timeout(Duration.ofSeconds(30)).method(metodo, corpo).version(HttpClient.Version.HTTP_1_1)
            .header("Content-Type", "application/json");
        if (testemunho != null) pedido.header("Authorization", "Bearer " + testemunho);
        if (segredo != null) pedido.header(PostosDeTeste.CABECALHO, segredo);
        try (var cliente = ClienteFixado.cliente(dados)) {
            var r = cliente.send(pedido.build(), BodyHandlers.ofString());
            return new R(r.statusCode(), r.body().isEmpty() ? null : JsonMapper.shared().readTree(r.body()), r.headers().firstValue("Content-Type").orElse(null));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static class Relogio extends Clock {
        volatile Instant agora = INICIO;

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
        Relogio relogioDeTeste() {
            return new Relogio();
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
}
