package mz.gestpro.nucleo;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/** O pacote que está instalado. @param deTeste se leva a marca do {@code instaladores/pacote-de-teste.mjs} */
public record Pacote(boolean deTeste) {
    /** Do próprio .jar, e não do BuildProperties do Spring, que uma propriedade pode desviar para outro ficheiro. */
    public static Pacote doJar() {
        try (var ficheiro = Pacote.class.getResourceAsStream("/META-INF/build-info.properties")) {
            return ler(ficheiro);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Pacote ler(InputStream ficheiro) throws IOException {
        var p = new Properties();
        p.load(ficheiro);
        return new Pacote("true".equals(p.getProperty("build.teste")));
    }
}
