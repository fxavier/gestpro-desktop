package mz.gestpro.licenciamento;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Regras 1 a 7 de docs/contratos/licenca-v1.md, por essa ordem. As 8 e 9 estão em {@link RevisaoAplicada}. */
@Component
class VerificadorDeFicheiros {
    record Desbloqueio(UUID id, Instant instante) {}

    private record Conteudo(String jws, JsonNode campos) {}

    private static final int TAMANHO_MAXIMO = 16_384;
    private static final Pattern INSTANTE = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d{1,9})?Z");
    private static final Pattern UUID_COMPLETO = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern NUIT = Pattern.compile("\\d{9}");

    private final ChavesDeLicenca chaves;
    private final IdentidadeDaInstalacao instalacao;

    VerificadorDeFicheiros(ChavesDeLicenca chaves, IdentidadeDaInstalacao instalacao) {
        this.chaves = chaves;
        this.instalacao = instalacao;
    }

    Licenca licenca(String ficheiro) {
        var conteudo = autenticar(ficheiro, "gestpro-licenca+jws");
        var c = conteudo.campos();
        exigirVersao1(c);
        exigir(c.hasNonNull("validaAte"), CodigoErro.SEM_VALIDADE);

        var cliente = objecto(c, "cliente");
        var limites = objecto(c, "limites");
        exigirForma(Set.of("PRODUCAO", "DEMONSTRACAO").contains(texto(c, "tipo")));
        exigirForma(Set.of("SEMESTRAL", "ANUAL").contains(texto(c, "periodicidade")));
        texto(c, "edicao");
        exigirForma(NUIT.matcher(texto(cliente, "nuit")).matches());
        var licenca = new Licenca(conteudo.jws(), uuid(c, "licencaId"), positivo(c.path("revisao")), texto(cliente, "nome"), texto(cliente, "nuit"), modulos(c.path("modulos")),
            new InformacaoDaLicenca.Limites(limite(limites, "utilizadores"), limite(limites, "postos"), limite(limites, "armazens")),
            instante(c, "emitidaEm"), instante(c, "validaAte"));
        exigirEstaInstalacao(c);
        return licenca;
    }

    Desbloqueio desbloqueio(String ficheiro) {
        var c = autenticar(ficheiro, "gestpro-desbloqueio+jws").campos();
        exigirVersao1(c);
        var desbloqueio = new Desbloqueio(uuid(c, "desbloqueioId"), instante(c, "instante"));
        instante(c, "emitidoEm");
        exigirEstaInstalacao(c);
        return desbloqueio;
    }

    /** Regras 1 a 3. Só depois da assinatura se interpreta o conteúdo. */
    private Conteudo autenticar(String ficheiro, String tipo) {
        var jws = ficheiro.strip();
        exigirForma(jws.length() <= TAMANHO_MAXIMO);
        var partes = jws.split("\\.", -1);
        exigirForma(partes.length == 3);
        var cabecalho = new String(descodificar(partes[0]), UTF_8);
        var conteudo = descodificar(partes[1]);
        var assinatura = descodificar(partes[2]);

        var chave = chaves.porKid().entrySet().stream()
            .filter(e -> cabecalho.equals("{\"alg\":\"Ed25519\",\"kid\":\"" + e.getKey() + "\",\"typ\":\"" + tipo + "\"}"))
            .findFirst().orElseThrow(() -> new Recusa(CodigoErro.CHAVE_DESCONHECIDA)).getValue();
        exigir(assinaturaValida(chave, (partes[0] + "." + partes[1]).getBytes(US_ASCII), assinatura), CodigoErro.ASSINATURA_INVALIDA);
        try {
            var campos = JsonMapper.shared().readTree(conteudo);
            exigirForma(campos.isObject());
            return new Conteudo(jws, campos);
        } catch (JacksonException e) {
            throw new Recusa(CodigoErro.LICENCA_ILEGIVEL);
        }
    }

    /** O descodificador do JDK aceita preenchimento e bits finais por usar; o contrato só tem uma forma de escrever cada valor. */
    private static byte[] descodificar(String parte) {
        try {
            var octetos = Base64.getUrlDecoder().decode(parte);
            exigirForma(Base64.getUrlEncoder().withoutPadding().encodeToString(octetos).equals(parte));
            return octetos;
        } catch (IllegalArgumentException e) {
            throw new Recusa(CodigoErro.LICENCA_ILEGIVEL);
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

    private static void exigirVersao1(JsonNode c) {
        var versao = c.path("versao");
        exigir(versao.isIntegralNumber() && versao.canConvertToInt() && versao.intValue() == 1, CodigoErro.VERSAO_NAO_SUPORTADA);
    }

    private void exigirEstaInstalacao(JsonNode c) {
        var i = objecto(c, "instalacao");
        var id = texto(i, "id");
        byte[] chave;
        try {
            chave = Base64.getDecoder().decode(texto(i, "chavePublica"));
        } catch (IllegalArgumentException e) {
            throw new Recusa(CodigoErro.LICENCA_ILEGIVEL);
        }
        exigir(id.equals(instalacao.id()) && Arrays.equals(chave, instalacao.chavePublica()), CodigoErro.OUTRA_INSTALACAO);
    }

    private static Set<Modulo> modulos(JsonNode lista) {
        exigirForma(lista.isArray());
        var modulos = EnumSet.noneOf(Modulo.class);
        for (var codigo : lista) {
            exigirForma(codigo.isString() && !codigo.stringValue().equals(Modulo.NUCLEO.name()));
            // Um código desconhecido pode ser de um módulo posterior a esta versão: não dá direito a nada.
            for (var m : Modulo.values()) if (m.name().equals(codigo.stringValue())) modulos.add(m);
        }
        return modulos;
    }

    private static Integer limite(JsonNode limites, String campo) {
        exigirForma(limites.has(campo));
        return limites.get(campo).isNull() ? null : (Integer) positivo(limites.get(campo));
    }

    private static int positivo(JsonNode n) {
        exigirForma(n.isIntegralNumber() && n.canConvertToInt() && n.intValue() >= 1);
        return n.intValue();
    }

    private static JsonNode objecto(JsonNode pai, String campo) {
        exigirForma(pai.path(campo).isObject());
        return pai.get(campo);
    }

    private static String texto(JsonNode pai, String campo) {
        exigirForma(pai.path(campo).isString());
        return pai.get(campo).stringValue();
    }

    private static UUID uuid(JsonNode pai, String campo) {
        var texto = texto(pai, campo);
        exigirForma(UUID_COMPLETO.matcher(texto).matches());
        return UUID.fromString(texto);
    }

    private static Instant instante(JsonNode pai, String campo) {
        var texto = texto(pai, campo);
        exigirForma(INSTANTE.matcher(texto).matches());
        try {
            return Instant.parse(texto);
        } catch (DateTimeException e) {
            throw new Recusa(CodigoErro.LICENCA_ILEGIVEL);
        }
    }

    private static void exigirForma(boolean condicao) {
        exigir(condicao, CodigoErro.LICENCA_ILEGIVEL);
    }

    private static void exigir(boolean condicao, CodigoErro codigo) {
        if (!condicao) throw new Recusa(codigo);
    }
}
