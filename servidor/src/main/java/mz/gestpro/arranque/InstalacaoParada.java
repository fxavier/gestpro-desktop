package mz.gestpro.arranque;

import java.nio.file.Files;
import java.nio.file.Path;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;

/** A pasta de dados sem o servidor a correr, para a ferramenta que o prepara e o repõe. */
public record InstalacaoParada(Path dados, Ficheiros ficheiros, IdentidadeDaInstalacao identidade) {
    /**
     * Só abre uma pasta que o servidor já tenha usado, e só com a conta dele: o que outra conta lá escrevesse, ele não
     * conseguia ler. Não cria nada.
     */
    public static InstalacaoParada abrir(Path pedida) {
        if (!Files.isRegularFile(pedida.resolve("chave-instalacao.pem")))
            throw new IllegalStateException("A pasta de dados «" + pedida + "» não é a de um servidor que já tenha arrancado.");
        var dados = PastaDeDados.abrir(pedida).caminho();
        return new InstalacaoParada(dados, new FicheirosNaPasta(dados), new ChaveDaInstalacao(dados));
    }
}
