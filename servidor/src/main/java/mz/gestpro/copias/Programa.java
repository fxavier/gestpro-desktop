package mz.gestpro.copias;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Properties;
import java.util.regex.Pattern;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** A versão deste programa, sem o Spring nem a base. */
final class Programa {
    private static final Pattern MIGRACAO = Pattern.compile("V(\\d+)__.*\\.sql");

    private Programa() {}

    static String versao() {
        try (var ficheiro = Programa.class.getResourceAsStream("/META-INF/build-info.properties")) {
            var p = new Properties();
            p.load(ficheiro);
            return p.getProperty("build.version");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A última migração que este programa conhece. */
    static int esquema() {
        try {
            return Arrays.stream(new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*.sql"))
                .map(r -> MIGRACAO.matcher(r.getFilename())).filter(java.util.regex.Matcher::matches).mapToInt(m -> Integer.parseInt(m.group(1))).max().orElseThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Uma versão que não se entenda conta como mais recente. */
    static boolean maisRecente(String outra) {
        if (outra == null || !outra.matches("\\d{1,6}(\\.\\d{1,6}){0,3}")) return true;
        return Arrays.compare(numeros(outra), numeros(versao())) > 0;
    }

    private static int[] numeros(String versao) {
        return Arrays.copyOf(Arrays.stream(versao.split("\\.")).mapToInt(Integer::parseInt).toArray(), 4);
    }
}
