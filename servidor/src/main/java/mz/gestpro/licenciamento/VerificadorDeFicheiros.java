package mz.gestpro.licenciamento;

import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.EnvelopeAssinado;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TipoDaLicenca.Tipo;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Regras 1 a 7 de docs/contratos/licenca-v1.md, por essa ordem: as quatro primeiras em {@link EnvelopeAssinado}. As 8 e 9 estão em {@link RevisaoAplicada}. */
@Component
class VerificadorDeFicheiros {
    record Desbloqueio(UUID id, Instant instante) {}

    private static final Pattern UUID_COMPLETO = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern NUIT = Pattern.compile("\\d{9}");

    private final ChavesDeLicenca chaves;
    private final IdentidadeDaInstalacao instalacao;

    VerificadorDeFicheiros(ChavesDeLicenca chaves, IdentidadeDaInstalacao instalacao) {
        this.chaves = chaves;
        this.instalacao = instalacao;
    }

    Licenca licenca(String ficheiro) {
        return licenca(ficheiro, true);
    }

    /** Tudo menos a regra 7: para a Licença de outra Instalação, que veio numa cópia. */
    Licenca licencaDaCopia(String ficheiro) {
        return licenca(ficheiro, false);
    }

    private Licenca licenca(String ficheiro, boolean desta) {
        var envelope = EnvelopeAssinado.abrir(ficheiro, "gestpro-licenca+jws", chaves.porKid(), CodigoErro.LICENCA_ILEGIVEL);
        var c = envelope.campos();
        exigir(c.hasNonNull("validaAte"), CodigoErro.SEM_VALIDADE);

        var cliente = objecto(c, "cliente");
        var limites = objecto(c, "limites");
        exigirForma(Set.of("PRODUCAO", "DEMONSTRACAO").contains(texto(c, "tipo")));
        exigirForma(Set.of("SEMESTRAL", "ANUAL").contains(texto(c, "periodicidade")));
        texto(c, "edicao");
        exigirForma(NUIT.matcher(texto(cliente, "nuit")).matches());
        var licenca = new Licenca(envelope.jws(), texto(objecto(c, "instalacao"), "id"), uuid(c, "licencaId"), positivo(c.path("revisao")), Tipo.valueOf(texto(c, "tipo")), texto(cliente, "nome"), texto(cliente, "nuit"), modulos(c.path("modulos")),
            new InformacaoDaLicenca.Limites(limite(limites, "utilizadores"), limite(limites, "postos"), limite(limites, "armazens")),
            instante(c, "emitidaEm"), instante(c, "validaAte"));
        if (desta) exigirEstaInstalacao(c);
        return licenca;
    }

    Desbloqueio desbloqueio(String ficheiro) {
        var c = EnvelopeAssinado.abrir(ficheiro, "gestpro-desbloqueio+jws", chaves.porKid(), CodigoErro.LICENCA_ILEGIVEL).campos();
        var desbloqueio = new Desbloqueio(uuid(c, "desbloqueioId"), instante(c, "instante"));
        instante(c, "emitidoEm");
        exigirEstaInstalacao(c);
        return desbloqueio;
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
        return EnvelopeAssinado.instante(pai.path(campo)).orElseThrow(() -> new Recusa(CodigoErro.LICENCA_ILEGIVEL));
    }

    private static void exigirForma(boolean condicao) {
        exigir(condicao, CodigoErro.LICENCA_ILEGIVEL);
    }

    private static void exigir(boolean condicao, CodigoErro codigo) {
        if (!condicao) throw new Recusa(codigo);
    }
}
