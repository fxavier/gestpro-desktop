package mz.gestpro.contratos;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O que têm em comum os ficheiros assinados por nós (docs/contratos/licenca-v1.md e taxas-v1.md): um JWS com o cabeçalho
 * exacto e uma chave que se conhece. Cada espécie de ficheiro tem o seu {@code typ} e as suas chaves.
 *
 * @param jws sem os espaços das pontas
 */
public record EnvelopeAssinado(String jws, JsonNode campos) {
    private static final int TAMANHO_MAXIMO = 16_384;
    private static final Pattern INSTANTE = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d{1,9})?Z");

    /**
     * Regras 1 a 4 dos dois contratos. Só depois da assinatura se interpreta o conteúdo.
     *
     * @param ilegivel o código desta espécie quando o ficheiro não tem a forma certa
     */
    public static EnvelopeAssinado abrir(String ficheiro, String tipo, Map<String, PublicKey> chaves, CodigoErro ilegivel) {
        var jws = ficheiro.strip();
        exigir(jws.length() <= TAMANHO_MAXIMO, ilegivel);
        var partes = jws.split("\\.", -1);
        exigir(partes.length == 3, ilegivel);
        var cabecalho = new String(descodificar(partes[0], ilegivel), UTF_8);
        var conteudo = descodificar(partes[1], ilegivel);
        var assinatura = descodificar(partes[2], ilegivel);

        var chave = chaves.entrySet().stream()
            .filter(e -> cabecalho.equals("{\"alg\":\"Ed25519\",\"kid\":\"" + e.getKey() + "\",\"typ\":\"" + tipo + "\"}"))
            .findFirst().orElseThrow(() -> new Recusa(CodigoErro.CHAVE_DESCONHECIDA)).getValue();
        exigir(assinaturaValida(chave, (partes[0] + "." + partes[1]).getBytes(US_ASCII), assinatura), CodigoErro.ASSINATURA_INVALIDA);
        JsonNode campos;
        try {
            campos = JsonMapper.shared().readTree(conteudo);
        } catch (JacksonException e) {
            throw new Recusa(ilegivel);
        }
        exigir(campos.isObject(), ilegivel);
        var versao = campos.path("versao");
        exigir(versao.isIntegralNumber() && versao.canConvertToInt() && versao.intValue() == 1, CodigoErro.VERSAO_NAO_SUPORTADA);
        return new EnvelopeAssinado(jws, campos);
    }

    /** As chaves públicas de um recurso embebido: {@code { "<kid>": "<SubjectPublicKeyInfo em base64>" }}. */
    public static Map<String, PublicKey> lerChaves(InputStream json) {
        var chaves = new HashMap<String, PublicKey>();
        for (var c : JsonMapper.shared().readTree(json).properties())
            try {
                var spki = new X509EncodedKeySpec(Base64.getDecoder().decode(c.getValue().asString()));
                chaves.put(c.getKey(), KeyFactory.getInstance("Ed25519").generatePublic(spki));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("Chave pública inválida: " + c.getKey(), e);
            }
        return conferidas(chaves);
    }

    /** Um {@code kid} com aspas mudaria o cabeçalho esperado. */
    public static Map<String, PublicKey> conferidas(Map<String, PublicKey> porKid) {
        if (!porKid.keySet().stream().allMatch(kid -> kid.matches("[a-z0-9-]{1,32}"))) throw new IllegalArgumentException("kid inválido");
        return Map.copyOf(porKid);
    }

    /** RFC 3339, sempre em UTC com {@code Z}. Vazio se não tiver essa forma. */
    public static Optional<Instant> instante(JsonNode valor) {
        try {
            return valor.isString() && INSTANTE.matcher(valor.stringValue()).matches() ? Optional.of(Instant.parse(valor.stringValue())) : Optional.empty();
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /** O descodificador do JDK aceita preenchimento e bits finais por usar; o contrato só tem uma forma de escrever cada valor. */
    private static byte[] descodificar(String parte, CodigoErro ilegivel) {
        try {
            var octetos = Base64.getUrlDecoder().decode(parte);
            exigir(Base64.getUrlEncoder().withoutPadding().encodeToString(octetos).equals(parte), ilegivel);
            return octetos;
        } catch (IllegalArgumentException e) {
            throw new Recusa(ilegivel);
        }
    }

    private static boolean assinaturaValida(PublicKey chave, byte[] assinado, byte[] assinatura) {
        try {
            var s = Signature.getInstance("Ed25519");
            s.initVerify(chave);
            s.update(assinado);
            return s.verify(assinatura);
        } catch (SignatureException e) { // o JDK lança em vez de devolver falso quando o tamanho está errado
            return false;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 indisponível no runtime", e);
        }
    }

    private static void exigir(boolean condicao, CodigoErro codigo) {
        if (!condicao) throw new Recusa(codigo);
    }
}
