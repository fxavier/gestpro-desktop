package mz.gestpro.contratos;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import org.springframework.http.HttpHeaders;

/** Um ficheiro que se envia à medida que se faz: pode ser maior do que a memória. */
public final class Descarga {
    private Descarga() {}

    public interface Escrita {
        void para(OutputStream saida) throws IOException;
    }

    /**
     * Uma falha antes de sair o primeiro bloco ainda dá a resposta de erro normal. Depois, a única forma de quem recebe saber que
     * o ficheiro está cortado é a ligação cair a meio: por isso a falha sobe como {@link IOException} e ninguém lhe pode responder.
     */
    public static void enviar(HttpServletResponse resposta, String tipo, String nome, Escrita escrita) throws IOException {
        resposta.setContentType(tipo);
        resposta.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + nome + "\"");
        try {
            escrita.para(resposta.getOutputStream());
        } catch (IOException | RuntimeException e) {
            if (resposta.isCommitted()) throw new IOException("O envio de " + nome + " ficou a meio", e);
            resposta.reset();
            throw e;
        }
    }
}
