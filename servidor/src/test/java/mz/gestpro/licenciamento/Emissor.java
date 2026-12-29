package mz.gestpro.licenciamento;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import tools.jackson.databind.json.JsonMapper;

/** Faz o papel do Licenciador com uma chave que só existe durante o teste. */
public final class Emissor {
    static final String KID = "efemera-1";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private final KeyPair chave = parDeChaves();

    public ChavesDeLicenca chaves() {
        return new ChavesDeLicenca(Map.of(KID, chave.getPublic()));
    }

    public String licenca(IdentidadeDaInstalacao para, int revisao, Instant emitidaEm, Instant validaAte, Consumer<Map<String, Object>> alteracao) {
        var c = new LinkedHashMap<String, Object>();
        c.put("versao", 1);
        c.put("licencaId", UUID.randomUUID().toString());
        c.put("revisao", revisao);
        c.put("tipo", "PRODUCAO");
        c.put("edicao", "A_MEDIDA");
        c.put("periodicidade", "ANUAL");
        c.put("cliente", Map.of("nome", "Exemplo, Lda.", "nuit", "400000000"));
        c.put("instalacao", instalacao(para));
        c.put("modulos", List.of("FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS"));
        var limites = new LinkedHashMap<String, Object>();
        limites.put("utilizadores", 5);
        limites.put("postos", 3);
        limites.put("armazens", null);
        c.put("limites", limites);
        c.put("emitidaEm", emitidaEm.toString());
        c.put("validaAte", validaAte.toString());
        alteracao.accept(c);
        return assinar("gestpro-licenca+jws", c);
    }

    public String desbloqueio(IdentidadeDaInstalacao para, Instant instante) {
        return assinar("gestpro-desbloqueio+jws", Map.of("versao", 1, "desbloqueioId", UUID.randomUUID().toString(),
            "instalacao", instalacao(para), "instante", instante.toString(), "emitidoEm", instante.toString()));
    }

    private static Map<String, Object> instalacao(IdentidadeDaInstalacao i) {
        return Map.of("id", i.id(), "chavePublica", Base64.getEncoder().encodeToString(i.chavePublica()));
    }

    private String assinar(String tipo, Map<String, Object> conteudo) {
        var cabecalho = "{\"alg\":\"Ed25519\",\"kid\":\"" + KID + "\",\"typ\":\"" + tipo + "\"}";
        var assinado = B64.encodeToString(cabecalho.getBytes(StandardCharsets.UTF_8)) + "."
            + B64.encodeToString(JsonMapper.shared().writeValueAsBytes(conteudo));
        try {
            var s = Signature.getInstance("Ed25519");
            s.initSign(chave.getPrivate());
            s.update(assinado.getBytes(StandardCharsets.US_ASCII));
            return assinado + "." + B64.encodeToString(s.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static KeyPair parDeChaves() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
