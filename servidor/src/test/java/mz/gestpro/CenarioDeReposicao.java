package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.licenciamento.ChavesDeLicenca;
import mz.gestpro.nucleo.Reposicoes;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Um servidor só deste teste, que se pára, cuja base se copia e repõe, e que volta a arrancar. As cópias são bases de
 * dados inteiras ({@code CREATE DATABASE … TEMPLATE}); a pasta de dados fica onde está, como numa reposição verdadeira.
 */
public abstract class CenarioDeReposicao extends CenarioDaApi {
    protected static final String REGISTO = "series/registo.json";
    private static final Duration ANO = Duration.ofDays(365);

    @TempDir protected Path pasta;
    protected final Disco disco = new Disco();
    protected String base;
    protected String cliente;
    private final List<String> bases = new ArrayList<>();
    private ConfigurableApplicationContext servidor;
    private int revisao = 100;

    /** O disco do servidor, que o teste estraga. Só a pasta das séries é que falha. */
    protected static class Disco {
        public volatile BooleanSupplier falha = () -> false;
        public volatile BooleanSupplier leituraFalha = () -> false;
        public volatile long livre = Long.MAX_VALUE;
        /** Corre antes de cada gravação do registo. */
        public volatile Runnable antes = () -> {};
        /** Corre depois de cada gravação do registo. */
        public volatile Runnable depois = () -> {};
        /** Antes de ler qualquer ficheiro, com o caminho dele; vazio para o espaço livre. */
        public volatile Consumer<String> aoLer = caminho -> {};
        public volatile Consumer<String> depoisDeLer = caminho -> {};
    }

    @BeforeEach
    void servidorNovo() {
        base = novaBase("");
        dados = pasta.resolve("dados").toString();
        relogio = new Relogio(INICIO);
        arrancar();
        administrador();
        assertThat(pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")).estado()).isEqualTo(200);
        var r = pedir("POST", "/clientes", admin, Map.of("nome", "Mercearia Central", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        cliente = r.texto("id");
    }

    @AfterEach
    void apagarTudo() {
        parar();
        for (var b : bases) BaseDadosTeste.executar("DROP DATABASE IF EXISTS " + b + " WITH (FORCE)");
    }

    protected String novaBase(String modelo) {
        var nome = "teste_" + UUID.randomUUID().toString().replace("-", "");
        BaseDadosTeste.executar("CREATE DATABASE " + nome + (modelo.isEmpty() ? "" : " TEMPLATE " + modelo));
        bases.add(nome);
        return nome;
    }

    protected void arrancar() {
        servidor = arrancar(base, dados, relogio, emissor.chaves(), disco, propriedades(), this::pecas);
        porto = Integer.parseInt(servidor.getEnvironment().getRequiredProperty("local.server.port"));
        ficheiros = servidor.getBean(Ficheiros.class);
        instalacao = servidor.getBean(IdentidadeDaInstalacao.class);
    }

    /** O que este servidor tem a mais na configuração. */
    protected Map<String, Object> propriedades() {
        return Map.of();
    }

    /** As peças que o teste troca, além do relógio, das chaves e do disco. */
    protected void pecas(GenericApplicationContext servidor) {}

    protected <T> T peca(Class<T> tipo) {
        return servidor.getBean(tipo);
    }

    /** A ferramenta que se chama com o servidor parado, tal como os scripts a chamam. */
    protected static int ferramenta(List<String> argumentos, Map<String, String> ambiente, String entrada, PrintStream saida, Clock relogio) {
        return Ferramenta.correr(argumentos, ambiente, new ByteArrayInputStream(entrada.getBytes(StandardCharsets.UTF_8)), saida, relogio);
    }

    static ConfigurableApplicationContext arrancar(String base, String dados, Clock relogio, ChavesDeLicenca chaves, Disco disco) {
        return arrancar(base, dados, relogio, chaves, disco, Map.of(), g -> {});
    }

    private static ConfigurableApplicationContext arrancar(String base, String dados, Clock relogio, ChavesDeLicenca chaves, Disco disco, Map<String, Object> mais,
            Consumer<GenericApplicationContext> pecas) {
        return new SpringApplicationBuilder(GestProServidor.class).initializers(c -> {
            if (!mais.isEmpty()) c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("a-mais", mais));
            c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("reposicao", Map.of("spring.datasource.url", BaseDadosTeste.url(base),
                "gestpro.dados", dados, "server.address", "127.0.0.1", "server.port", "0", "spring.main.banner-mode", "off")));
            var g = (GenericApplicationContext) c;
            // As peças dos outros testes estão no mesmo pacote; fora de um teste do Spring, ninguém as exclui.
            g.getBeanFactory().registerSingleton("semPecasDeTeste", new TypeExcludeFilter() {
                @Override
                public boolean match(MetadataReader lido, MetadataReaderFactory fabrica) {
                    return lido.getAnnotationMetadata().hasAnnotation(TestConfiguration.class.getName());
                }
            });
            g.registerBean("relogioDeTeste", Clock.class, () -> relogio, d -> d.setPrimary(true));
            g.registerBean("chavesDeTeste", ChavesDeLicenca.class, () -> chaves, d -> d.setPrimary(true));
            g.registerBean("discoQueFalha", BeanPostProcessor.class, () -> new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String nome) {
                    return bean instanceof Ficheiros f ? comFalhas(f, disco) : bean;
                }
            });
            pecas.accept(g);
        }).run();
    }

    private static Ficheiros comFalhas(Ficheiros f, Disco disco) {
        return new Ficheiros() {
            @Override
            public Optional<byte[]> ler(String caminho) {
                if (caminho.equals(REGISTO) && disco.leituraFalha.getAsBoolean()) throw new UncheckedIOException(new IOException("Input/output error"));
                disco.aoLer.accept(caminho);
                var lido = f.ler(caminho);
                disco.depoisDeLer.accept(caminho);
                return lido;
            }

            @Override
            public void gravar(String caminho, byte[] conteudo) {
                if (caminho.startsWith("series/")) {
                    if (caminho.equals(REGISTO)) disco.antes.run();
                    if (disco.falha.getAsBoolean()) throw new UncheckedIOException(new IOException("No space left on device"));
                }
                f.gravar(caminho, conteudo);
                if (caminho.equals(REGISTO)) disco.depois.run();
            }

            @Override
            public void apagar(String caminho) {
                f.apagar(caminho);
            }

            @Override
            public FileChannel temporario() throws IOException {
                return f.temporario();
            }

            @Override
            public long espacoLivre() {
                disco.aoLer.accept("");
                return Math.min(disco.livre, f.espacoLivre());
            }
        };
    }

    protected void parar() {
        if (servidor != null) servidor.close();
        servidor = null;
    }

    /** Uma cópia de segurança: a base como está agora. */
    protected String copiar() {
        parar();
        var copia = novaBase(base);
        arrancar();
        return copia;
    }

    /** O que a ferramenta de restauro há-de fazer. A mesma cópia pode repor-se várias vezes. */
    protected void repor(String copia) {
        reporAMao(copia, b -> new Reposicoes(b, relogio).registar(INICIO));
    }

    /** Sem a ferramenta: ninguém avisa a base de que foi reposta. */
    protected void reporAMao(String copia) {
        reporAMao(copia, b -> {});
    }

    private void reporAMao(String copia, Consumer<DSLContext> depois) {
        parar();
        base = novaBase(copia);
        naBase(b -> {
            depois.accept(b);
            return null;
        });
        arrancar();
    }

    /**
     * Um computador novo, onde o instalador já arrancou o serviço uma vez: tem um registo seu, vazio. Fica parado, à espera
     * de uma cópia. A janela é a mesma: o Posto dela está na base que se vai repor.
     */
    protected void computadorNovo() {
        parar();
        var segredo = PostosDeTeste.principal(dados);
        dados = pasta.resolve("computador-" + UUID.randomUUID()).toString();
        base = novaBase("");
        arrancar();
        assertThat(ficheiroDoRegisto()).exists();
        parar();
        PostosDeTeste.principal(dados, segredo);
    }

    /** Outra Instalação, do princípio: base e pasta novas, e o administrador criado. */
    protected void nascer() {
        parar();
        dados = pasta.resolve("instalacao-" + UUID.randomUUID()).toString();
        baseVazia();
    }

    /** Uma base do princípio, na mesma pasta de dados. */
    protected void baseVazia() {
        parar();
        base = novaBase("");
        arrancar();
        administrador();
    }

    /** Põe o relógio certo, com desbloqueio e uma Licença que valha nesse dia. */
    protected void acertarRelogio(Instant agora) {
        relogio.agora = agora;
        admin = entrar("admin");
        pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, agora)));
        var ficheiro = emissor.licenca(instalacao, ++revisao, agora, agora.plus(Duration.ofDays(200)), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    /** Lê a base por fora do servidor. */
    protected <T> T naBase(Function<DSLContext, T> pergunta) {
        try (var c = DriverManager.getConnection(BaseDadosTeste.url(base), BaseDadosTeste.ambiente("GESTPRO_BD_UTILIZADOR"), BaseDadosTeste.ambiente("GESTPRO_BD_PALAVRA_PASSE"))) {
            return pergunta.apply(DSL.using(c, SQLDialect.POSTGRES));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Desfaz o que veio depois da V23, para um arranque o voltar a aplicar sobre uma base como a que um programa de antes deixou.
     * Uma migração nova acrescenta aqui o seu contrário.
     */
    protected static void voltarAV23(DSLContext b) {
        b.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica"); // a base não deixa apagar séries
            t.dsl().execute("DELETE FROM serie_documento WHERE tipo IN ('REQUISICAO_COMPRA', 'COTACAO_RFQ', 'PEDIDO_COMPRA', 'CONTA_PAGAR', 'PAGAMENTO')");
        });
        for (var sql : List.of("DROP TABLE recepcao_compra_linha, recepcao_compra, aprovacao_decisao, aprovacao_aprovador, aprovacao_nivel, pedido_compra_linha, pedido_compra, cotacao_compra_resposta,"
                + " cotacao_compra_fornecedor, cotacao_compra_linha, cotacao_compra, requisicao_compra_linha, requisicao_compra, circuito_aprovador, circuito_nivel, circuito_aprovacao CASCADE",
            "DROP TABLE pagamento_fornecedor, conta_pagar_documento, conta_pagar_cancelamento, conta_pagar_iva, conta_pagar",
            "DROP FUNCTION exigir_recepcao_dentro_do_pedido, exigir_divida_em_aberto",
            "ALTER TABLE movimento_stock DROP CONSTRAINT movimento_stock_recepcao_check, DROP CONSTRAINT movimento_stock_custo_check, DROP CONSTRAINT movimento_stock_documento_check,"
                + " DROP CONSTRAINT movimento_stock_documento_tipo_check, ADD CONSTRAINT movimento_stock_documento_tipo_check CHECK (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario', 'StockInicial', 'Perda', 'Manual')),"
                + " ADD CONSTRAINT movimento_stock_check CHECK ((documento_id IS NOT NULL) = (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario'))),"
                + " ADD CONSTRAINT movimento_stock_check1 CHECK (custo_unitario IS NULL OR documento_tipo = 'StockInicial')",
            "INSERT INTO papel_permissao (papel, permissao) VALUES ('OPERADOR', 'rh:payroll:read'), ('LEITURA', 'rh:payroll:read')",
            "DROP TABLE natureza",
            "DROP TABLE renovacao",
            "ALTER TABLE registo_auditoria DROP CONSTRAINT registo_auditoria_autor_check, ALTER autor SET NOT NULL",
            "ALTER TABLE pacote_taxas ALTER aplicado_por SET NOT NULL",
            "ALTER TABLE fatura DROP CONSTRAINT contingencia, ADD CONSTRAINT contingencia CHECK (serie IS NOT NULL OR (tipo = 'FATURA' AND recebido_na_emissao = 0"
                + " AND numero ~ '^[0-9A-Z][0-9A-Z ./-]{0,29}$' AND numero ~ '[0-9]' AND numero !~ '^(FAT|FR)(-[0-9A-Z]{4})?/[0-9]{4}/[0-9]+$'))",
            "DROP TRIGGER mes_aberto ON lancamento",
            "DROP FUNCTION recusar_mes_fechado",
            "DROP TABLE reabertura_periodo, fecho_periodo, apuramento_iva_declaracao, apuramento_iva_estorno, apuramento_iva_linha, apuramento_iva",
            "ALTER TABLE serie_documento DROP CONSTRAINT serie_documento_tipo_check, ADD CONSTRAINT serie_documento_tipo_check"
                + " CHECK (tipo IN ('FATURA', 'FATURA_RECIBO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'VENDA', 'SESSAO_CAIXA', 'CONTAGEM_STOCK'))",
            "DELETE FROM flyway_schema_history WHERE version::int > 23")) b.execute(sql);
    }

    protected int contar(String tabela) {
        return naBase(b -> b.fetchCount(DSL.table(tabela)));
    }

    protected Path ficheiroDoRegisto() {
        return Path.of(dados).resolve(REGISTO);
    }

    protected JsonNode registo() {
        try {
            return JsonMapper.shared().readTree(Files.readAllBytes(ficheiroDoRegisto())).get("series");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Zero se o registo não conhece a série. */
    protected int noRegisto(String serie) {
        return registo().has(serie) ? registo().get(serie).get("ultimo").asInt() : 0;
    }

    /** Número («FAT/2027/000003») em série e sequência. */
    protected static String serie(String numero) {
        return numero.substring(0, numero.lastIndexOf('/'));
    }

    protected static int sequencia(String numero) {
        return Integer.parseInt(numero.substring(numero.lastIndexOf('/') + 1));
    }

    protected Map<String, Object> fatura(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", relogio.agora, "dataVencimento", relogio.agora.plus(ANO.dividedBy(12)), "linhas",
            List.of(Map.of("descricao", "Cimento 50 kg", "quantidade", "10", "precoUnitario", "485.50", "taxaIva", "0.16"))), mudancas);
    }

    protected Map<String, Object> notaDeDebito() {
        return Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Juros de mora", "dataEmissao", relogio.agora, "linhas",
            List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0", "motivoIsencao", "Não sujeito")));
    }

    protected R emitir(Map<String, Object> fatura) {
        return pedir("POST", "/faturas", admin, fatura);
    }

    /** Emite e devolve o número. */
    protected String numero(Map<String, Object> fatura) {
        var r = emitir(fatura);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("numero");
    }

    protected List<String> emitir(int quantas) {
        var numeros = new ArrayList<String>();
        for (int i = 0; i < quantas; i++) numeros.add(numero(fatura()));
        return numeros;
    }

    protected R decidir(String decisao) {
        return pedir("POST", "/series/decisao", admin, Map.of("decisao", decisao));
    }

    protected JsonNode situacao() {
        var r = pedir("GET", "/series/registo", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r.corpo();
    }

    protected JsonNode integridade() {
        return pedir("GET", "/faturas/integridade", admin, null).corpo();
    }

    protected static Instant em(String instante) {
        return Instant.parse(instante);
    }
}
