package mz.gestpro.licenciamento;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.PublicKey;
import java.util.Map;
import mz.gestpro.contratos.EnvelopeAssinado;

/**
 * As chaves públicas em que o produto confia, por {@code kid}. Só vêm do recurso embebido: nenhuma propriedade,
 * variável de ambiente ou ficheiro externo as altera, ou o cliente poderia confiar na sua própria chave. Um pacote de teste
 * confia noutras, que o {@code instaladores/pacote-de-teste.mjs} põe no .jar com a marca que o diz de teste.
 */
public record ChavesDeLicenca(Map<String, PublicKey> porKid) {
    public ChavesDeLicenca {
        porKid = EnvelopeAssinado.conferidas(porKid);
    }

    static ChavesDeLicenca embebidas(boolean deTeste) {
        try (var recurso = ChavesDeLicenca.class.getResourceAsStream(deTeste ? "/licenciamento/chaves-de-teste.json" : "/licenciamento/chaves-publicas.json")) {
            return ler(recurso);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ChavesDeLicenca ler(InputStream json) {
        return new ChavesDeLicenca(EnvelopeAssinado.lerChaves(json));
    }
}
