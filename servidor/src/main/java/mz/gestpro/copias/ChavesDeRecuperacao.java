package mz.gestpro.copias;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * As chaves públicas do fornecedor, com que abrimos as cópias de quem perdeu o código e não o recusou (ADR 0003). Só vêm
 * do recurso embebido: nenhuma propriedade ou ficheiro externo as altera. Enquanto for {@code {}}, as cópias são só do cliente.
 */
public record ChavesDeRecuperacao(Map<String, PublicKey> porKid) {
    public ChavesDeRecuperacao {
        porKid = Map.copyOf(porKid);
    }

    static ChavesDeRecuperacao embebidas() {
        try (var recurso = ChavesDeRecuperacao.class.getResourceAsStream("/copias/chaves-de-recuperacao.json")) {
            return ler(recurso);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ChavesDeRecuperacao ler(InputStream json) {
        var chaves = new HashMap<String, PublicKey>();
        for (var c : JsonMapper.shared().readTree(json).properties())
            try {
                chaves.put(c.getKey(), Cifra.publica(Base64.getDecoder().decode(c.getValue().asString())));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Chave pública inválida: " + c.getKey(), e);
            }
        return new ChavesDeRecuperacao(chaves);
    }
}
