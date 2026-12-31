package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.nucleo.EmissorDeTaxas.conteudo;
import static mz.gestpro.nucleo.EmissorDeTaxas.linha;
import static mz.gestpro.nucleo.EmissorDeTaxas.tabela;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.EnvelopeAssinado;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.licenciamento.Emissor;
import mz.gestpro.nucleo.ChavesDeTaxas;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Cada caso importa numa transacção que se desfaz: todos partem das taxas que vêm com o programa. */
@TesteDoServidor
@Import(PacoteDeTaxasTest.Pecas.class)
class PacoteDeTaxasTest {
    private static final JsonNode VECTORES = JsonMapper.shared().readTree(Path.of("../docs/contratos/vectores/taxas-v1.json"));
    private static final EmissorDeTaxas EMISSOR = new EmissorDeTaxas();

    @Autowired TaxasDeIvaNaBase taxas;
    @Autowired TransactionTemplate transaccao;

    @TestFactory
    Stream<DynamicTest> vectoresDoContrato() {
        assertThat(VECTORES.get("casos").size()).isEqualTo(37);
        return VECTORES.get("casos").valueStream().map(caso -> dynamicTest(caso.get("nome").asString(), () -> {
            var anteriores = caso.get("jwsDoUltimo").isNull() ? List.<String>of() : List.of(caso.get("jwsDoUltimo").asString());
            assertThat(importar(anteriores, caso.get("jws").asString())).isEqualTo(JsonMapper.shared().convertValue(caso.get("resultado"), Map.class));
        }));
    }

    @Test
    void aChaveDasLicencasNaoAssinaTaxasNemOContrario() {
        var licencas = new Emissor();
        // O mesmo kid, a chave das licenças.
        recusa(licencas.assinar(EmissorDeTaxas.TIPO, conteudo(1, tabela(null))), CodigoErro.ASSINATURA_INVALIDA);
        recusa(EMISSOR.assinar("gestpro-licenca+jws", conteudo(1, tabela(null))), CodigoErro.CHAVE_DESCONHECIDA);
        recusa(EMISSOR.assinar("gestpro-desbloqueio+jws", conteudo(1, tabela(null))), CodigoErro.CHAVE_DESCONHECIDA);
    }

    /** Enquanto não há chaves de produção estão os dois vazios; quando houver, isto impede que se copie uma para o outro. */
    @Test
    void osDoisFicheirosDeChavesNaoTemNenhumaEmComum() {
        var dasTaxas = ChavesDeTaxas.embebidas().porKid();
        var dasLicencas = EnvelopeAssinado.lerChaves(getClass().getResourceAsStream("/licenciamento/chaves-publicas.json"));
        assertThat(java.util.Collections.disjoint(dasTaxas.values(), dasLicencas.values())).isTrue();
        assertThat(dasTaxas).as("até haver chaves de produção nenhum pacote é aceite").isEmpty();
    }

    @Test
    void umSoOctetoAlteradoInvalidaAAssinatura() {
        var partes = EMISSOR.pacote(1, tabela(null)).split("\\.");
        var conteudo = Base64.getUrlDecoder().decode(partes[1]);
        for (int i = 0; i < conteudo.length; i += 7) {
            var alterado = conteudo.clone();
            alterado[i] ^= 1;
            recusa(partes[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(alterado) + "." + partes[2], CodigoErro.ASSINATURA_INVALIDA);
        }
        recusa(partes[0] + "." + partes[1] + "." + partes[2].substring(0, 80), CodigoErro.ASSINATURA_INVALIDA);
        recusa("a".repeat(16_385), CodigoErro.TAXAS_ILEGIVEIS);
    }

    @TestFactory
    Stream<DynamicTest> oQueOsVectoresNaoTrazem() {
        var casos = new LinkedHashMap<String, Consumer<Map<String, Object>>>();
        casos.put("número decimal", c -> c.put("numero", 1.5));
        casos.put("número que não cabe num inteiro", c -> c.put("numero", 1L << 40));
        casos.put("instante com desvio em vez de Z", c -> c.put("emitidoEm", "2027-01-10T08:00:00+02:00"));
        casos.put("irps que não é lista", c -> c.put("irps", Map.of()));
        casos.put("linha sem ate", c -> c.put("iva", tabela(null).stream().map(l -> semAte(l)).toList()));
        casos.put("uma taxa sem fim e outra depois dela", c -> c.put("iva", tabela(null, linha("NORMAL", "0.17", "2028-01-01", null))));
        casos.put("uma outra antes, que acaba depois de esta começar", c -> c.put("iva", tabela(null, linha("NORMAL", "0.17", "2020-01-01", "2023-01-01"))));
        casos.put("dia por extenso", c -> c.put("iva", tabela("2027-1-1")));
        return casos.entrySet().stream().map(e -> dynamicTest(e.getKey(), () -> {
            var c = conteudo(1, tabela(null));
            e.getValue().accept(c);
            recusa(EMISSOR.assinar(EmissorDeTaxas.TIPO, c), CodigoErro.TAXAS_ILEGIVEIS);
        }));
    }

    private static Map<String, Object> semAte(Map<String, Object> linha) {
        var copia = new HashMap<>(linha);
        copia.remove("ate");
        return copia;
    }

    /** Fechar duas, prolongar uma já fechada e acrescentar outras, no mesmo pacote e por qualquer ordem. */
    @Test
    void asTaxasPodemAcabarProlongarSeEComecarNoMesmoPacote() {
        var primeiro = EMISSOR.pacote(1, tabela("2027-12-31", linha("NORMAL", "0.17", "2028-07-01", null)));
        var tabela = new ArrayList<>(tabela("2028-03-31", linha("NORMAL", "0.17", "2028-07-01", "2028-12-31"), linha("NORMAL", "0.160000", "2028-04-01", "2028-06-30"), linha("NORMAL", "0.18", "2029-01-01", null)));
        java.util.Collections.reverse(tabela);
        assertThat(((List<?>) importar(List.of(primeiro), EMISSOR.pacote(7, tabela)).get("iva")).stream().map(Object::toString).filter(l -> l.contains("NORMAL")).toList()).containsExactly(
            "{categoria=NORMAL, taxa=0.16, desde=2023-01-01, ate=2028-03-31}", "{categoria=NORMAL, taxa=0.16, desde=2028-04-01, ate=2028-06-30}",
            "{categoria=NORMAL, taxa=0.17, desde=2028-07-01, ate=2028-12-31}", "{categoria=NORMAL, taxa=0.18, desde=2029-01-01, ate=null}");
    }

    private void recusa(String ficheiro, CodigoErro codigo) {
        assertThat(importar(List.of(), ficheiro)).isEqualTo(Map.of("codigo", codigo.name()));
    }

    /** O resultado na forma dos vectores. */
    private Map<String, Object> importar(List<String> anteriores, String ficheiro) {
        return transaccao.execute(t -> {
            t.setRollbackOnly();
            anteriores.forEach(a -> taxas.importar(a, UUID.randomUUID()));
            var antes = taxas.consultar();
            try {
                var importadas = taxas.importar(ficheiro, UUID.randomUUID()).taxas();
                assertThat(taxas.consultar()).isEqualTo(importadas);
                var ordem = List.of("ISENTA", "REDUZIDA", "NORMAL");
                var iva = importadas.iva().stream().sorted(java.util.Comparator.comparing(l -> ordem.indexOf(l.categoria()))).map(l -> {
                    var linha = linha(l.categoria(), l.taxa(), l.desde().toString(), l.ate() == null ? null : l.ate().toString());
                    var ordenada = new LinkedHashMap<String, Object>();
                    for (var campo : List.of("categoria", "taxa", "desde", "ate")) ordenada.put(campo, linha.get(campo));
                    return ordenada;
                }).toList();
                return Map.of("numero", importadas.numero(), "iva", iva);
            } catch (Recusa e) {
                assertThat(taxas.consultar()).as("uma recusa não muda nada").isEqualTo(antes);
                return Map.of("codigo", e.codigo().name());
            }
        });
    }

    @TestConfiguration
    static class Pecas {
        /** As dos vectores e a deste teste. */
        @Bean
        @Primary
        ChavesDeTaxas chavesDosVectores() {
            var todas = new HashMap<String, PublicKey>(EnvelopeAssinado.lerChaves(new java.io.ByteArrayInputStream(VECTORES.get("chaves").toString().getBytes(StandardCharsets.UTF_8))));
            todas.putAll(EMISSOR.chaves().porKid());
            return new ChavesDeTaxas(todas);
        }
    }
}
