package mz.gestpro.arranque;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A pasta de dados, já criada e fechada às outras contas. */
record PastaDeDados(Path caminho) {
    static PastaDeDados abrir(Path pedida) {
        var caminho = pedida.toAbsolutePath().normalize();
        try {
            if (!Files.isDirectory(caminho)) {
                Files.createDirectories(caminho.getParent());
                Permissoes.criarDirectorio(caminho);
            }
            caminho = caminho.toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("Não é possível criar a pasta de dados «" + caminho + "» (" + e.getClass().getSimpleName() + ").", e);
        }
        Permissoes.proteger(caminho);
        return new PastaDeDados(caminho);
    }
}
