package mz.gestpro;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.FileSystemUtils;

/**
 * Cria uma base de dados vazia por contexto de teste no PostgreSQL indicado pelas variáveis
 * GESTPRO_BD_*, e apaga-a no fim. Assim os testes não partilham estado nem dependem de Docker.
 */
public class BaseDadosTeste implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext contexto) {
        var nome = "teste_" + UUID.randomUUID().toString().replace("-", "");
        executar("CREATE DATABASE " + nome);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> executar("DROP DATABASE IF EXISTS " + nome + " WITH (FORCE)")));
        contexto.getEnvironment().getPropertySources().addFirst(
            new MapPropertySource("base-dados-teste", java.util.Map.of("spring.datasource.url", url(nome), "gestpro.dados", pastaDeDados(),
                // Em todas as interfaces, o macOS pode dar um porto que outro programa já ocupa em 127.0.0.1.
                "server.address", "127.0.0.1")));
    }

    /** Uma pasta de dados por contexto, que o servidor cria e que se apaga no fim. */
    private static String pastaDeDados() {
        try {
            var temporaria = Files.createTempDirectory("gestpro-teste");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> FileSystemUtils.deleteRecursively(temporaria.toFile())));
            return temporaria.resolve("dados").toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String url(String base) {
        return ambiente("GESTPRO_BD_URL").replaceFirst("/[^/]*$", "/" + base);
    }

    static void executar(String sql) {
        try (var c = DriverManager.getConnection(ambiente("GESTPRO_BD_URL"), ambiente("GESTPRO_BD_UTILIZADOR"),
                ambiente("GESTPRO_BD_PALAVRA_PASSE")); var s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("PostgreSQL de teste indisponível", e);
        }
    }

    static String ambiente(String nome) {
        var valor = System.getenv(nome);
        if (valor == null) throw new IllegalStateException("Falta a variável de ambiente " + nome);
        return valor;
    }
}
