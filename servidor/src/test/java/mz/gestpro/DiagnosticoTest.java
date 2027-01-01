package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O pacote para o suporte não leva dados pessoais nem segredos. Enche-se a base pela API com marcas únicas em tudo o que
 * alguém escreve, provocam-se erros com elas e procura-se cada uma em todos os ficheiros do zip.
 */
@TestPropertySource(properties = "teste.contexto=diagnostico")
@Import(DiagnosticoTest.SeccaoQueRebenta.class)
class DiagnosticoTest extends CenarioDaApi {
    private static final String PIN = "928374";
    private final List<String> marcas = new ArrayList<>();
    private int seguinte;

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("cliente", Map.of("nome", "Zqx Titular da Licenca, Lda", "nuit", "734915268"));
        licenca.put("licencaId", "7a9f0c31-5b2e-4d8a-9c11-aabbccddee01");
    }

    /** Uma secção que só rebenta ao escrever o JSON. */
    @TestConfiguration
    static class SeccaoQueRebenta {
        public static class Conteudo {
            public String getValor() {
                throw new IllegalStateException("Zqx-nao-sai");
            }
        }

        @Bean
        SeccaoDoDiagnostico rebenta() {
            return new SeccaoDoDiagnostico() {
                @Override
                public String ficheiro() {
                    return "rebenta.json";
                }

                @Override
                public Object conteudo() {
                    return new Conteudo();
                }
            };
        }
    }

    @Test
    void umaSeccaoQueNaoSeEscreveNaoDerrubaOPacote() throws Exception {
        var pacote = pacote(admin);
        assertThat(json(pacote, "rebenta.json").get("erro").asString()).isNotBlank();
        assertThat(pacote.get("rebenta.json")).doesNotContain("Zqx-nao-sai");
        assertThat(json(pacote, "versoes.json").has("erro")).isFalse();
    }

    /** O teste que pôs uma pasta no lugar da licença não a deixa aos outros. */
    @AfterEach
    void semAPastaDaLicenca() throws IOException {
        var licenca = Path.of(dados, "licenca", "licenca.lic");
        if (Files.isDirectory(licenca)) Files.delete(licenca);
    }

    @Test
    void naoLevaDadosPessoaisNemSegredosMesmoDepoisDeErros() throws Exception {
        marcas.addAll(List.of("Zqx Titular", "734915268", "7a9f0c31-5b2e-4d8a-9c11-aabbccddee01", "jdbc:", PALAVRA_PASSE, PIN, admin,
            PostosDeTeste.principal(dados), codigoDeRecuperacao(), "eyJ"));
        encher();
        provocarErros();

        var pacote = pacote(admin);
        for (var ficheiro : pacote.entrySet()) {
            for (var marca : marcas) {
                var procura = marca.matches("[0-9 .,]+") ? "(?<![0-9])" + Pattern.quote(marca) + "(?![0-9])" : Pattern.quote(marca);
                assertThat(Pattern.compile(procura, Pattern.CASE_INSENSITIVE).matcher(ficheiro.getKey() + "\n" + ficheiro.getValue()).find())
                    .as("«%s» em %s", marca, ficheiro.getKey()).isFalse();
            }
        }

        // E leva o que o suporte precisa: não está limpo por estar vazio.
        assertThat(pacote.keySet()).containsExactlyInAnyOrder("versoes.json", "base-de-dados.json", "licenca.json", "series.json", "taxas.json", "disco.json", "copias.json",
            "configuracao.json", "registos.json", "rebenta.json");
        var versoes = json(pacote, "versoes.json");
        assertThat(versoes.get("programa").asString()).isEqualTo(pedir("GET", "/saude", null, null).texto("versao"));
        assertThat(versoes.get("java").asString()).startsWith("25");
        assertThat(versoes.get("sistema").asString()).isNotBlank();
        var bd = json(pacote, "base-de-dados.json");
        assertThat(bd.get("postgresql").asString()).startsWith("18");
        assertThat(bd.get("migracoes")).isNotEmpty();
        assertThat(bd.get("linhas").get("cliente").asInt()).isGreaterThanOrEqualTo(3);
        var licenca = json(pacote, "licenca.json");
        assertThat(licenca.get("situacao").asString()).isEqualTo("LEITURA");
        assertThat(licenca.get("modulos")).hasSize(15);
        assertThat(json(pacote, "series.json").get("series")).isNotEmpty();
        assertThat(json(pacote, "copias.json").get("situacao").asString()).isEqualTo("SEM_DESTINO");
        assertThat(json(pacote, "taxas.json").get("idadeEmDias").asInt()).isNotNegative();
        assertThat(json(pacote, "disco.json").get("livreEmBytes").asLong()).isPositive();
        assertThat(json(pacote, "configuracao.json").get("server.port")).isNotNull();
        assertThat(pacote.get("registos.json")).contains("Erro inesperado", "mz.gestpro.api.Erros", "java.sql.SQLException", "23505", "org.exemplo.Biblioteca");
    }

    @Test
    void soOAdministradorEComPalavraPasse() {
        var gestor = entrarComo("GESTOR");
        assertThat(pedir("GET", "/diagnostico", gestor, null).codigo()).isEqualTo(CodigoErro.SEM_PERMISSAO);
        var nome = "u" + unico();
        var id = pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("ADMIN", "OPERADOR"))).texto("id");
        var quem = entrar(nome);
        assertThat(pedir("PUT", "/sessao/pin", quem, Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)).estado()).isEqualTo(204);
        var porPin = pedir("POST", "/sessao/pin", quem, Map.of("utilizador", id, "pin", PIN)).texto("testemunho");
        PostosDeTeste.abriu(porPin, PostosDeTeste.da(quem, dados));
        assertThat(pedir("GET", "/diagnostico", porPin, null).codigo()).isEqualTo(CodigoErro.EXIGE_PALAVRA_PASSE);
    }

    @Test
    void oTamanhoNaoCresceComOQueSeRegista() throws Exception {
        var registo = LoggerFactory.getLogger("mz.gestpro.Exemplo");
        for (int i = 0; i < 600; i++) registo.warn("x".repeat(5000), new IllegalStateException("causa", new IllegalStateException("funda")));
        assertThat(json(pacote(admin), "registos.json")).hasSize(500);
        assertThat(pedirBytes("/diagnostico", admin).corpo().length).isLessThan(1_000_000);
    }

    /** A mensagem escrita nos nossos registos vai no pacote, por isso tem de ser uma constante: os dados vão nos argumentos, que ficam de fora. */
    @Test
    void asNossasMensagensDeRegistoSaoConstantes() throws Exception {
        var registador = Pattern.compile("Logger\\s+(\\w+)\\s*=");
        var registadores = 0;
        try (var fontes = Files.walk(Path.of("src/main/java"))) {
            for (var fonte : fontes.filter(f -> f.toString().endsWith(".java")).toList()) {
                var codigo = Files.readString(fonte);
                for (var nome = registador.matcher(codigo); nome.find(); registadores++) {
                    var chamada = Pattern.compile("\\b" + nome.group(1) + "\\.(trace|debug|info|warn|error)\\((?!\"(?:[^\"\\\\]|\\\\.)*\"\\s*[,)])");
                    assertThat(chamada.matcher(codigo).find()).as("%s", fonte).isFalse();
                }
            }
        }
        assertThat(registadores).as("os registadores encontrados").isGreaterThanOrEqualTo(3);
    }

    private void encher() {
        feito(200, pedir("PUT", "/empresa", admin, Map.of("endereco", marca(), "cidade", marca(), "provincia", marca(), "telefone", marca(), "email", marcaCurta() + "@exemplo.co.mz",
            "regimeIva", "NORMAL")));
        var nome = "zqx.utilizador";
        marcas.add(nome);
        var senha = marca() + "-senha";
        marcas.add(senha);
        feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", marca(), "palavraPasse", senha, "papeis", List.of("OPERADOR"))));
        marcas.add("918273.45");
        var cliente = feito(201, pedir("POST", "/clientes", admin, cliente("limiteCredito", "918273.45"))).texto("id");
        var outro = feito(201, pedir("POST", "/clientes", admin, cliente())).texto("id");
        feito(204, pedir("DELETE", "/clientes/" + outro + "/activacao", admin, Map.of("motivo", marca())));
        feito(201, pedir("POST", "/fornecedores", admin, Map.of("codigo", marcaCurta(), "nome", marca(), "tipo", "JURIDICA", "nuit", nuit(), "email", marcaCurta() + "@f.co.mz",
            "telefone", marcaCurta(), "endereco", marca(), "cidade", marca(), "diasPagamento", 30)));
        var categoria = marcaCurta();
        feito(201, pedir("POST", "/categorias", admin, Map.of("nome", categoria, "descricao", marca())));
        marcas.add("7319.46");
        var produto = feito(201, pedir("POST", "/produtos", admin, Map.of("sku", marcaCurta(), "nome", marca(), "unidadeMedida", "zqxu", "precoVenda", "7319.46",
            "categoriaIva", "NORMAL", "codigoBarras", "Zqx6009876"))).texto("id");
        var armazem = feito(201, pedir("POST", "/armazens", admin, Map.of("codigo", marcaCurta(), "nome", marca(), "endereco", marca()))).texto("id");
        feito(201, pedir("POST", "/stock/entradas", admin, Map.of("id", UUID.randomUUID(), "produto", produto, "armazem", armazem, "quantidade", "10", "razao", "Manual")));
        feito(201, pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false, "observacoes", marca())));
        feito(201, pedir("POST", "/terminais-pos", admin, Map.of("codigo", marcaCurta(), "nome", marca())));
        var banco = feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", marca(), "tipo", "BANCO", "conta", "121"))).texto("id");
        var codigo = codigoDeEmparelhamento(admin);
        var segredo = PostosDeTeste.novoSegredo();
        feito(201, pedirDe(segredo, "POST", "/postos", null, Map.of("codigo", codigo, "nome", marca())));
        marcas.addAll(List.of(codigo, segredo, "21958.38", "25471.72"));
        var fatura = feito(201, pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", relogio.agora, "dataVencimento", relogio.agora,
            "linhas", List.of(Map.of("descricao", marca(), "quantidade", "3", "precoUnitario", "7319.46", "taxaIva", "0.16"))))).texto("id");
        feito(201, pedir("POST", "/faturas/" + fatura + "/recebimentos", admin, Map.of("id", UUID.randomUUID(), "valor", "100", "recebidoEm", relogio.agora, "meio", "TRANSFERENCIA",
            "contaBancaria", banco, "observacoes", marca())));
        feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura, "motivo", marca(), "dataEmissao", relogio.agora,
            "linhas", List.of(Map.of("ordem", 0, "quantidade", "1")))));
        var csv = "nome;tipo;nuit\n" + marca() + ";singular;" + nuit() + "\n";
        feito(200, pedir("POST", "/clientes/importacao", admin, Map.of("nomeFicheiro", marcaCurta() + ".csv",
            "conteudo", Base64.getEncoder().encodeToString(csv.getBytes(StandardCharsets.UTF_8)), "simular", false)));
    }

    private void provocarErros() {
        var repetido = cliente();
        feito(201, pedir("POST", "/clientes", admin, repetido));
        assertThat(pedir("POST", "/clientes", admin, repetido).codigo()).isEqualTo(CodigoErro.NUIT_EM_USO);
        pedir("POST", "/clientes", admin, "{\"nome\": \"" + marca() + "\", ");
        pedir("GET", "/clientes/" + marcaCurta(), admin, null);
        pedir("GET", "/clientes?pagina=" + marcaCurta(), admin, null);

        // O que uma biblioteca escreve já vem com os dados dentro, e o que o PostgreSQL recusa traz os valores da linha.
        var causa = new SQLException("Key (nuit)=(" + nuit() + ") already exists. " + marca(), "23505");
        LoggerFactory.getLogger("org.exemplo.Biblioteca").warn("Falhou com " + marca(), new IllegalStateException(marca(), causa));
        LoggerFactory.getLogger("mz.gestpro.Exemplo").error("Falhou para {} e {}", marca(), 918_273, new IllegalStateException(marca()));
        marcas.add("918273");

        // Um erro inesperado a sério, e a Instalação sem licença: no lugar do ficheiro está uma pasta.
        ficheiros.apagar("licenca/licenca.lic");
        try {
            Files.createDirectories(Path.of(dados, "licenca", "licenca.lic"));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        var licenca = emissor.licenca(instalacao, 2, relogio.inicio, relogio.inicio.plusSeconds(86_400), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", licenca)).codigo()).isEqualTo(CodigoErro.ERRO_INTERNO);
    }

    private Map<String, Object> cliente(Object... mais) {
        return com(Map.of("nome", marca(), "tipo", "JURIDICA", "nuit", nuit(), "email", marcaCurta() + "@c.co.mz", "telefone", marcaCurta(), "endereco", marca(), "cidade", marca(),
            "diasPagamento", 30), mais);
    }

    /** Até 20 caracteres. */
    private String marcaCurta() {
        var marca = "Zqx" + (7000 + seguinte++) + "k";
        marcas.add(marca);
        return marca;
    }

    private String marca() {
        return "Marca " + marcaCurta();
    }

    private String nuit() {
        var nuit = String.valueOf(761_000_000 + 13 * seguinte++);
        marcas.add(nuit);
        return nuit;
    }

    private R feito(int estado, R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(estado);
        return r;
    }

    private Map<String, String> pacote(String quem) throws IOException {
        var r = pedirBytes("/diagnostico", quem);
        assertThat(r.estado()).as(new String(r.corpo(), StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(r.tipo()).isEqualTo("application/zip");
        var ficheiros = new LinkedHashMap<String, String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(r.corpo()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) ficheiros.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        return ficheiros;
    }

    private static JsonNode json(Map<String, String> pacote, String nome) {
        return JsonMapper.shared().readTree(pacote.get(nome));
    }
}
