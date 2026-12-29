package mz.gestpro.licenciamento;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * As chaves públicas em que o produto confia, por {@code kid}. Só vêm do recurso embebido: nenhuma propriedade,
 * variável de ambiente ou ficheiro externo as altera, ou o cliente poderia confiar na sua própria chave.
 */
public record ChavesDeLicenca(Map<String, PublicKey> porKid) {
    public ChavesDeLicenca {
        porKid = Map.copyOf(porKid);
        if (!porKid.keySet().stream().allMatch(kid -> kid.matches("[a-z0-9-]{1,32}"))) throw new IllegalArgumentException("kid inválido");
    }

    static ChavesDeLicenca embebidas() {
        try (var recurso = ChavesDeLicenca.class.getResourceAsStream("/licenciamento/chaves-publicas.json")) {
            return ler(recurso);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ChavesDeLicenca ler(InputStream json) {
        var chaves = new HashMap<String, PublicKey>();
        for (var c : JsonMapper.shared().readTree(json).properties())
            try {
                var spki = new X509EncodedKeySpec(Base64.getDecoder().decode(c.getValue().asString()));
                chaves.put(c.getKey(), KeyFactory.getInstance("Ed25519").generatePublic(spki));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Chave pública inválida: " + c.getKey(), e);
            }
        return new ChavesDeLicenca(chaves);
    }
}
