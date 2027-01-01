package mz.gestpro.nucleo.cadastros;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.EnvelopeAssinado;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.ChavesDeTaxas;
import mz.gestpro.nucleo.TaxasDeIva.Vigencia;
import tools.jackson.databind.JsonNode;

/** Um pacote de taxas autêntico e bem formado: as regras 1 a 5 de docs/contratos/taxas-v1.md, por essa ordem. */
record PacoteDeTaxas(String jws, int numero, Instant emitidoEm, List<Vigencia> iva) {
    private static final Pattern CATEGORIA = Pattern.compile("NORMAL|REDUZIDA|ISENTA");
    private static final Pattern TAXA = Pattern.compile("0(\\.\\d{1,6})?");
    private static final Pattern DIA = Pattern.compile("\\d{4}-\\d\\d-\\d\\d");

    static PacoteDeTaxas ler(String ficheiro, ChavesDeTaxas chaves) {
        var envelope = EnvelopeAssinado.abrir(ficheiro, "gestpro-taxas+jws", chaves.porKid(), CodigoErro.TAXAS_ILEGIVEIS);
        var c = envelope.campos();
        var numero = c.path("numero");
        exigir(numero.isIntegralNumber() && numero.canConvertToInt() && numero.intValue() >= 1);
        var emitidoEm = EnvelopeAssinado.instante(c.path("emitidoEm")).orElseThrow(() -> new Recusa(CodigoErro.TAXAS_ILEGIVEIS));
        // O que trazem o IRPS e o INSS fica no ficheiro guardado, até haver quem o interprete.
        exigir(c.path("iva").isArray() && !c.path("iva").isEmpty() && c.path("irps").isArray() && c.path("inss").isArray());
        var iva = new ArrayList<Vigencia>();
        for (var linha : c.path("iva")) {
            var v = vigencia(linha);
            exigir(iva.stream().noneMatch(outra -> outra.categoria().equals(v.categoria()) && outra.sobrepoeSe(v)));
            iva.add(v);
        }
        return new PacoteDeTaxas(envelope.jws(), numero.intValue(), emitidoEm, List.copyOf(iva));
    }

    private static Vigencia vigencia(JsonNode linha) {
        var categoria = texto(linha, "categoria", CATEGORIA);
        var taxa = new BigDecimal(texto(linha, "taxa", TAXA));
        exigir(categoria.equals("ISENTA") == (taxa.signum() == 0));
        exigir(linha.has("ate"));
        var desde = dia(linha, "desde");
        var ate = linha.get("ate").isNull() ? null : dia(linha, "ate");
        exigir(ate == null || !ate.isBefore(desde));
        return new Vigencia(categoria, taxa, desde, ate);
    }

    private static LocalDate dia(JsonNode linha, String campo) {
        try {
            return LocalDate.parse(texto(linha, campo, DIA));
        } catch (DateTimeException e) {
            throw new Recusa(CodigoErro.TAXAS_ILEGIVEIS);
        }
    }

    private static String texto(JsonNode linha, String campo, Pattern forma) {
        exigir(linha.path(campo).isString() && forma.matcher(linha.get(campo).stringValue()).matches());
        return linha.get(campo).stringValue();
    }

    private static void exigir(boolean condicao) {
        if (!condicao) throw new Recusa(CodigoErro.TAXAS_ILEGIVEIS);
    }
}
