import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.ForcedType;
import org.jooq.meta.jaxb.Generate;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;

/** Argumentos: pasta das migrações e pasta de destino. */
public class GerarJooq {
    public static void main(String[] args) throws Exception {
        var administracao = System.getenv("GESTPRO_BD_URL");
        var utilizador = System.getenv("GESTPRO_BD_UTILIZADOR");
        var palavraPasse = System.getenv("GESTPRO_BD_PALAVRA_PASSE");
        var nome = "geracao_" + ProcessHandle.current().pid();
        var url = administracao.replaceFirst("/[^/]*$", "/" + nome);

        executar(administracao, utilizador, palavraPasse, "CREATE DATABASE " + nome);
        try {
            Flyway.configure().dataSource(url, utilizador, palavraPasse).locations("filesystem:" + args[0]).load().migrate();
            GenerationTool.generate(new Configuration()
                .withJdbc(new Jdbc().withUrl(url).withUser(utilizador).withPassword(palavraPasse))
                .withGenerator(new Generator()
                    .withDatabase(new Database().withInputSchema("public").withOutputSchemaToDefault(true)
                        .withExcludes("flyway_schema_history")
                        .withForcedTypes(new ForcedType().withName("INSTANT").withIncludeTypes("(?i:timestamptz|timestamp.*with time zone)")))
                    .withGenerate(new Generate().withGeneratedAnnotation(false))
                    .withTarget(new Target().withPackageName("mz.gestprobd").withDirectory(args[1]).withClean(true))));
        } finally {
            executar(administracao, utilizador, palavraPasse, "DROP DATABASE " + nome + " WITH (FORCE)");
        }
    }

    private static void executar(String url, String utilizador, String palavraPasse, String sql) throws SQLException {
        try (var c = DriverManager.getConnection(url, utilizador, palavraPasse); var s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
