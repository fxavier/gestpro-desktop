package mz.gestpro.arranque;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemReader;
import org.bouncycastle.util.io.pem.PemWriter;

/**
 * Um ficheiro PEM com um par de blocos. Cria-se só quando não existe, de uma vez (nunca fica a meio);
 * o que existe e não se consegue ler nunca é substituído.
 */
final class FicheiroDeChave {
    interface Interpretacao<T> {
        T de(byte[] primeiro, byte[] segundo) throws Exception;
    }

    interface Criacao {
        List<PemObject> blocos() throws Exception;
    }

    private FicheiroDeChave() {}

    static <T> T abrir(Path ficheiro, String tipoDoSegundo, Criacao criacao, Interpretacao<T> interpretacao, String oQueFazer) {
        if (Files.notExists(ficheiro, NOFOLLOW_LINKS)) criar(ficheiro, criacao);
        try {
            if (!Files.isRegularFile(ficheiro, NOFOLLOW_LINKS)) throw new IOException("Não é um ficheiro.");
            Permissoes.proteger(ficheiro);
            var blocos = new ArrayList<PemObject>();
            try (var leitor = new PemReader(new StringReader(Files.readString(ficheiro)))) {
                for (var bloco = leitor.readPemObject(); bloco != null; bloco = leitor.readPemObject()) blocos.add(bloco);
            }
            if (blocos.size() != 2 || !blocos.get(0).getType().equals("PRIVATE KEY") || !blocos.get(1).getType().equals(tipoDoSegundo))
                throw new IOException("Faltam partes ao ficheiro.");
            return interpretacao.de(blocos.get(0).getContent(), blocos.get(1).getContent());
        } catch (Exception e) {
            // A causa não vai na mensagem nem nos registos: pode citar o conteúdo da chave.
            throw new IllegalStateException("O ficheiro «" + ficheiro + "» está ilegível ou corrompido. " + oQueFazer);
        }
    }

    private static void criar(Path ficheiro, Criacao criacao) {
        try {
            var texto = new StringWriter();
            try (var escritor = new PemWriter(texto)) {
                for (var bloco : criacao.blocos()) escritor.writeObject(bloco);
            }
            FicheirosNaPasta.substituir(ficheiro, texto.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (IOException e) {
            throw new UncheckedIOException("Não é possível criar «" + ficheiro + "».", e);
        } catch (Exception e) {
            throw new IllegalStateException("Não é possível criar a chave de «" + ficheiro + "».", e);
        }
    }
}
