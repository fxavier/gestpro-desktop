package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyPair;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import mz.gestpro.BaseDadosTeste;
import mz.gestpro.CenarioDeReposicao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * Um servidor com destino, os programas do PostgreSQL e uma conta <b>sem poderes de administrador</b>, como em produção: o
 * dos outros testes é o administrador do contentor, e com ele nada disto provava coisa nenhuma.
 */
abstract class CenarioDeCopias extends CenarioDeReposicao {
    protected static final String CONTA = "conta_" + UUID.randomUUID().toString().replace("-", "");
    protected static final String SENHA_DA_CONTA = "senha-da-conta";
    /** A do fornecedor. Só existe durante o teste. */
    protected static final KeyPair FORNECEDOR = Cifra.novoPar();

    protected Path destino;
    /** Tirado da configuração. */
    protected boolean semDestino;
    protected boolean haChaveDoFornecedor = true;
    protected final PenDeTeste pen = new PenDeTeste();
    protected volatile Consumer<Process> aoDespejar = p -> {};
    /** No lugar do verdadeiro, se não for nulo. */
    protected volatile List<String> pgDump;

    record Saida(int codigo, String texto) {}

    /** O disco do destino, que se enche. */
    static class PenDeTeste extends DiscoDoDestino {
        /** Quantos octetos ainda cabem. */
        volatile long cabem = Long.MAX_VALUE;
        volatile Runnable aoAbrir = () -> {};
        volatile Runnable aoLer = () -> {};
        volatile boolean soDeLeitura;
        /** O nome do ficheiro em que troca um octeto, sem dar erro. */
        volatile String estraga;

        @Override
        void antesDeLer() {
            aoLer.run();
        }

        @Override
        OutputStream abrir(Path ficheiro) throws IOException {
            aoAbrir.run();
            return new FilterOutputStream(super.abrir(ficheiro)) {
                @Override
                public void write(byte[] octetos, int de, int quantos) throws IOException {
                    if (quantos > cabem) {
                        cabem = 0;
                        throw new IOException("No space left on device");
                    }
                    if (cabem != Long.MAX_VALUE) cabem -= quantos;
                    if (ficheiro.getFileName().toString().startsWith(estraga + ".")) {
                        octetos = octetos.clone();
                        octetos[de] ^= 1;
                    }
                    out.write(octetos, de, quantos);
                }

                @Override
                public void write(int octeto) throws IOException {
                    write(new byte[] {(byte) octeto}, 0, 1);
                }
            };
        }

        @Override
        void renovarData(Path ficheiro) throws IOException {
            if (soDeLeitura) throw new IOException("Read-only file system");
            super.renovarData(ficheiro);
        }

        @Override
        long livre(Path pasta) throws IOException {
            return cabem == Long.MAX_VALUE ? super.livre(pasta) : cabem;
        }
    }

    @BeforeAll
    static void conta() {
        comoAdministrador("CREATE ROLE " + CONTA + " LOGIN PASSWORD '" + SENHA_DA_CONTA + "'");
    }

    @AfterAll
    static void semConta() {
        comoAdministrador("DROP ROLE IF EXISTS " + CONTA);
    }

    /** As bases que a ferramenta criou, além das do cenário. */
    @AfterEach
    void apagarAsOutrasBases() {
        parar();
        for (var b : basesComecadasPor(base)) if (!b.equals(base)) comoAdministrador("DROP DATABASE \"" + b + "\" WITH (FORCE)");
    }

    protected static List<String> basesComecadasPor(String nome) {
        var nomes = new ArrayList<String>();
        try (var c = administrador(); var r = c.createStatement().executeQuery("SELECT datname FROM pg_database WHERE starts_with(datname, '" + nome + "') ORDER BY 1")) {
            while (r.next()) nomes.add(r.getString(1));
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return nomes;
    }

    private static java.sql.Connection administrador() throws SQLException {
        return DriverManager.getConnection(System.getenv("GESTPRO_BD_URL"), System.getenv("GESTPRO_BD_UTILIZADOR"), System.getenv("GESTPRO_BD_PALAVRA_PASSE"));
    }

    protected static void comoAdministrador(String sql) {
        try (var c = administrador(); var s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Falha, e não se salta: sem estes programas nada aqui fica provado. */
    protected static String postgres() {
        var pasta = System.getenv("GESTPRO_POSTGRES_BIN");
        if (pasta == null || Files.notExists(Path.of(pasta)))
            throw new IllegalStateException("Indique em GESTPRO_POSTGRES_BIN a pasta bin do PostgreSQL 18. Em macOS e Windows: instaladores/obter-postgres.sh <pasta>, e depois <pasta>/pgsql/bin.");
        return pasta;
    }

    @Override
    protected String novaBase(String modelo) {
        var nome = super.novaBase(modelo);
        comoAdministrador("ALTER DATABASE " + nome + " OWNER TO " + CONTA);
        return nome;
    }

    @Override
    protected Map<String, Object> propriedades() {
        if (destino == null) destino = pasta.resolve("destino");
        return Map.of("spring.datasource.username", CONTA, "spring.datasource.password", SENHA_DA_CONTA, "gestpro.postgres.bin", postgres(),
            "gestpro.copias.destino", semDestino ? "" : destino.toString(), "gestpro.copias.verificar-cada", "1000h");
    }

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        servidor.registerBean("penDeTeste", DiscoDoDestino.class, () -> pen, d -> d.setPrimary(true));
        servidor.registerBean("fornecedorDeTeste", ChavesDeRecuperacao.class,
            () -> new ChavesDeRecuperacao(haChaveDoFornecedor ? Map.of("efemera", FORNECEDOR.getPublic()) : Map.of()), d -> d.setPrimary(true));
        servidor.registerBean("programasDeTeste", ProgramasDoPostgres.class, () -> new ProgramasDoPostgres(postgres()) {
            @Override
            void depoisDeArrancar(Process processo) {
                aoDespejar.accept(processo);
            }

            @Override
            List<String> comando(String programa) {
                return pgDump != null && programa.equals("pg_dump") ? pgDump : super.comando(programa);
            }
        }, d -> d.setPrimary(true));
    }

    protected Map<String, String> ambiente() {
        return new HashMap<>(Map.of("GESTPRO_DADOS", dados, "GESTPRO_BD_URL", BaseDadosTeste.url(base), "GESTPRO_BD_UTILIZADOR", CONTA, "GESTPRO_BD_PALAVRA_PASSE", SENHA_DA_CONTA,
            "GESTPRO_BD_ADMIN_UTILIZADOR", System.getenv("GESTPRO_BD_UTILIZADOR"), "GESTPRO_BD_ADMIN_PALAVRA_PASSE", System.getenv("GESTPRO_BD_PALAVRA_PASSE"),
            "GESTPRO_POSTGRES_BIN", postgres()));
    }

    /** @param entrada o que se escreve quando ela pergunta */
    protected Saida ferramenta(String entrada, String... argumentos) {
        var texto = new ByteArrayOutputStream();
        int codigo = ferramenta(Arrays.asList(argumentos), ambiente(), entrada, new PrintStream(texto, true, StandardCharsets.UTF_8), relogio);
        return new Saida(codigo, texto.toString(StandardCharsets.UTF_8));
    }

    /** O que um administrador faz para começar a ter cópias. */
    protected void activarCopias() {
        assertThat(ferramenta("", "destino", destino.toString())).extracting(Saida::codigo).isEqualTo(0);
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", true)).estado()).isEqualTo(204);
    }

    /** Pede uma cópia pela janela, espera por ela e devolve o que ficou registado. */
    protected JsonNode pedirCopia() {
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1)); // cada cópia tem a sua data
        var r = pedir("POST", "/copias", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(202);
        ate(() -> !estado().get("emCurso").asBoolean());
        return estado().get("ultimaTentativa");
    }

    /** Uma cópia que tem de correr bem. Devolve a pasta. */
    protected Path copia() {
        var t = pedirCopia();
        assertThat(t.has("erro")).as("%s", t).isFalse();
        return destino.resolve(t.get("pasta").asString());
    }

    protected JsonNode estado() {
        var r = pedir("GET", "/copias", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r.corpo();
    }

    protected static void ate(BooleanSupplier condicao) {
        var fim = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!condicao.getAsBoolean()) {
            if (System.nanoTime() > fim) throw new AssertionError("Passou um minuto e não aconteceu.");
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    protected List<String> noDestino() {
        try {
            return new Destino(destino, "").copias();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static byte[] ler(Path ficheiro) {
        try {
            return Files.readAllBytes(ficheiro);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static List<Path> ficheirosEm(Path pasta) {
        try (var tudo = Files.walk(pasta)) {
            return tudo.filter(Files::isRegularFile).toList();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static void trocarUmOcteto(Path ficheiro) {
        var octetos = ler(ficheiro);
        octetos[octetos.length / 2] ^= 1;
        escrever(ficheiro, octetos);
    }

    protected static void escrever(Path ficheiro, byte[] octetos) {
        try {
            // Troca-se inteiro, como o produto faz: a cópia em segundo plano pode estar a lê-lo.
            var parte = Files.createTempFile(ficheiro.getParent(), "~", "~");
            Files.write(parte, octetos);
            Files.move(parte, ficheiro, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
