package mz.gestpro.copias;

import java.nio.file.Files;
import java.nio.file.Path;

/** O conteúdo de um {@code pg_dump -Fc} em SQL, que se pode procurar: no ficheiro vai comprimido. */
final class ProgramasEmTexto {
    private ProgramasEmTexto() {}

    static byte[] sql(Path junto, byte[] despejo) throws Exception {
        var ficheiro = Files.createTempFile("despejo", null);
        try {
            Files.write(ficheiro, despejo);
            var processo = new ProcessBuilder(Path.of(CenarioDeCopias.postgres(), "pg_restore").toString(), "-f", "-", ficheiro.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            var sql = processo.getInputStream().readAllBytes();
            if (processo.waitFor() != 0) throw new IllegalStateException("O pg_restore não leu o despejo de " + junto);
            return sql;
        } finally {
            Files.delete(ficheiro);
        }
    }
}
