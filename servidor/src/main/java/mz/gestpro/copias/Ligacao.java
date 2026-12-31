package mz.gestpro.copias;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

/** Uma base do PostgreSQL desta máquina, com a conta com que se entra nela. */
public record Ligacao(String url, String utilizador, String palavraPasse) {
    private static final Pattern FORMA = Pattern.compile("jdbc:postgresql://(?<host>\\[[0-9a-fA-F:]+]|[^:/?\\[]+)(:(?<porto>\\d{1,5}))?/(?<base>[A-Za-z0-9_-]+)(?<resto>\\?.*)?");

    public Ligacao {
        if (!FORMA.matcher(url).matches()) throw new IllegalArgumentException("O endereço da base de dados não se entende.");
    }

    /** Sem a palavra-passe, para nunca chegar aos registos por engano. */
    @Override
    public String toString() {
        return "Ligacao[" + base() + "]";
    }

    String base() {
        return partes().group("base");
    }

    Ligacao comBase(String outra) {
        var p = partes();
        return new Ligacao(url.substring(0, p.start("base")) + outra + url.substring(p.end("base")), utilizador, palavraPasse);
    }

    Connection abrir() throws SQLException {
        var propriedades = new Properties();
        propriedades.put("user", utilizador);
        propriedades.put("password", palavraPasse);
        propriedades.put("logServerErrorDetail", "false"); // os pormenores trazem valores das linhas
        return DriverManager.getConnection(url, propriedades);
    }

    /** Para os programas do PostgreSQL. Nada disto vai na linha de comandos, que qualquer conta da máquina pode ver. */
    Map<String, String> ambiente() {
        var p = partes();
        return Map.of("PGHOST", p.group("host").replaceAll("[\\[\\]]", ""), "PGPORT", p.group("porto") == null ? "5432" : p.group("porto"), "PGDATABASE", base(),
            "PGUSER", utilizador, "PGPASSWORD", palavraPasse);
    }

    static DSLContext sobre(Connection ligacao) {
        return DSL.using(ligacao); // o dialecto vem do endereço
    }

    private java.util.regex.Matcher partes() {
        var forma = FORMA.matcher(url);
        forma.matches();
        return forma;
    }
}
