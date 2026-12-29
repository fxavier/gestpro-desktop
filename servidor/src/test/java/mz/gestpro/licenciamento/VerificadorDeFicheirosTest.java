package mz.gestpro.licenciamento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class VerificadorDeFicheirosTest {
    static final Instant EMISSAO = Instant.parse("2027-01-01T00:00:00Z");
    static final Instant FIM = Instant.parse("2028-01-01T00:00:00Z");
    final Emissor emissor = new Emissor();
    final InstalacaoDeTeste instalacao = new InstalacaoDeTeste("GP-AAAA-BBBB", Emissor.parDeChaves().getPublic().getEncoded());
    final VerificadorDeFicheiros verificador = new VerificadorDeFicheiros(emissor.chaves(), instalacao);

    /** Todos os vectores do contrato. As regras 8 e 9 usam a Revisão que o vector diz já estar aplicada. */
    @TestFactory
    Stream<DynamicTest> vectoresDoContrato() throws Exception {
        var vectores = JsonMapper.shared().readTree(Path.of("../docs/contratos/vectores/licenca-v1.json"));
        var chaves = new HashMap<String, PublicKey>();
        for (var c : vectores.get("chaves").properties())
            chaves.put(c.getKey(), KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(c.getValue().asString()))));
        var i = vectores.get("instalacao");
        var v = new VerificadorDeFicheiros(new ChavesDeLicenca(chaves),
            new InstalacaoDeTeste(i.get("id").asString(), Base64.getDecoder().decode(i.get("chavePublica").asString())));
        assertThat(vectores.get("casos").size()).isEqualTo(34);
        return vectores.get("casos").valueStream().map(caso -> dynamicTest(caso.get("nome").asString(), () ->
            assertThat(caso.get("tipo").asString().equals("licenca") ? licenca(v, caso) : desbloqueio(v, caso))
                .isEqualTo(JsonMapper.shared().convertValue(caso.get("resultado"), Map.class))));
    }

    private static Map<String, Object> licenca(VerificadorDeFicheiros v, JsonNode caso) {
        try {
            var licenca = v.licenca(caso.get("jws").asString());
            if (!caso.get("maiorRevisao").isNull()) {
                var maior = new RevisaoAplicada(caso.get("maiorRevisao").asInt(), RevisaoAplicada.resumo(caso.get("jwsDaMaiorRevisao").asString()));
                var recusa = maior.recusa(licenca);
                if (recusa.isPresent()) return Map.of("codigo", recusa.get().name());
            }
            var situacao = licenca.situacao(Instant.parse(caso.get("agora").asString()));
            var modulos = situacao == mz.gestpro.contratos.DireitoAosModulos.Situacao.LEITURA ? List.of()
                : licenca.modulos().stream().sorted(java.util.Comparator.comparing((Modulo m) -> ordem(caso, m))).map(Enum::name).toList();
            return Map.of("situacao", situacao.name(), "modulos", modulos);
        } catch (Recusa e) {
            return Map.of("codigo", e.codigo().name());
        }
    }

    private static int ordem(JsonNode caso, Modulo m) {
        return caso.get("resultado").get("modulos").valueStream().map(JsonNode::asString).toList().indexOf(m.name());
    }

    private static Map<String, Object> desbloqueio(VerificadorDeFicheiros v, JsonNode caso) {
        try {
            return Map.of("ultimoInstante", v.desbloqueio(caso.get("jws").asString()).instante().toString());
        } catch (Recusa e) {
            return Map.of("codigo", e.codigo().name());
        }
    }

    @Test
    void osLimitesELidosTalComoVem() {
        assertThat(verificador.licenca(emitir(c -> {})).limites()).isEqualTo(new InformacaoDaLicenca.Limites(5, 3, null));
    }

    @Test
    void aEdicaoNaoDecideNada() {
        assertThat(verificador.licenca(emitir(c -> c.put("edicao", "EMPRESARIAL"))).modulos())
            .containsExactlyInAnyOrder(Modulo.FATURACAO, Modulo.INVENTARIO, Modulo.CAIXA, Modulo.VENDAS_POS);
    }

    @Test
    void assinaturaDeTamanhoErradoEInvalidaENaoIlegivel() {
        var jws = emitir(c -> {});
        recusa(jws.substring(0, jws.length() - 2), CodigoErro.ASSINATURA_INVALIDA);
        recusa(jws + "AAAA", CodigoErro.ASSINATURA_INVALIDA);
    }

    @Test
    void base64ComPreenchimentoOuNaoCanonicoEIlegivel() {
        var jws = emitir(c -> {});
        recusa(jws + "==", CodigoErro.LICENCA_ILEGIVEL);
        // 64 octetos deixam 4 bits por usar no último carácter: outro carácter daria a mesma assinatura.
        var ultimo = jws.charAt(jws.length() - 1);
        recusa(jws.substring(0, jws.length() - 1) + (char) (ultimo + 1), CodigoErro.LICENCA_ILEGIVEL);
    }

    @Test
    void oTamanhoMaximoContaSemOsEspacosDasPontas() {
        recusa("a".repeat(16_385), CodigoErro.LICENCA_ILEGIVEL);
        assertThat(verificador.licenca(emitir(c -> {}) + " ".repeat(17_000)).revisao()).isEqualTo(1);
        recusa(emitir(c -> c.put("outro", "x".repeat(13_000))), CodigoErro.LICENCA_ILEGIVEL);
    }

    /** A ordem das regras é normativa: com vários defeitos, decide o primeiro. */
    @Test
    void aPrimeiraRegraQueFalhaDecideOCodigo() {
        recusa(emitir(c -> { c.put("versao", 2); c.remove("validaAte"); }), CodigoErro.VERSAO_NAO_SUPORTADA);
        recusa(emitir(c -> c.remove("versao")), CodigoErro.VERSAO_NAO_SUPORTADA);
        recusa(emitir(c -> { c.remove("validaAte"); c.remove("modulos"); }), CodigoErro.SEM_VALIDADE);
        recusa(emitir(c -> { c.remove("modulos"); c.put("instalacao", Map.of("id", "GP-2222-2222", "chavePublica", "AAAA")); }), CodigoErro.LICENCA_ILEGIVEL);
    }

    @TestFactory
    Stream<DynamicTest> camposEmFaltaOuSemAForma() {
        var casos = new LinkedHashMap<String, Consumer<Map<String, Object>>>();
        for (var campo : List.of("licencaId", "revisao", "tipo", "edicao", "periodicidade", "cliente", "instalacao", "modulos", "limites", "emitidaEm"))
            casos.put("sem " + campo, c -> c.remove(campo));
        casos.put("licencaId que não é UUID", c -> c.put("licencaId", "1-1-1-1-1"));
        casos.put("revisao zero", c -> c.put("revisao", 0));
        casos.put("revisao em texto", c -> c.put("revisao", "3"));
        casos.put("revisao que não cabe num inteiro", c -> c.put("revisao", 1L << 40));
        casos.put("tipo desconhecido", c -> c.put("tipo", "OUTRO"));
        casos.put("periodicidade desconhecida", c -> c.put("periodicidade", "MENSAL"));
        casos.put("nuit curto", c -> c.put("cliente", Map.of("nome", "X", "nuit", "40000000")));
        casos.put("chave em falta", c -> c.put("instalacao", Map.of("id", "GP-AAAA-BBBB")));
        casos.put("módulo que não é texto", c -> c.put("modulos", List.of(1)));
        casos.put("Núcleo na lista", c -> c.put("modulos", List.of("NUCLEO")));
        casos.put("limite em falta", c -> c.put("limites", Map.of("utilizadores", 1, "postos", 1)));
        casos.put("limite decimal", c -> c.put("limites", Map.of("utilizadores", 1.5, "postos", 1, "armazens", 1)));
        casos.put("instante com desvio em vez de Z", c -> c.put("validaAte", "2028-01-01T00:00:00+02:00"));
        casos.put("instante fora do calendário", c -> c.put("validaAte", "2028-02-30T00:00:00Z"));
        casos.put("ano com mais de quatro algarismos", c -> c.put("validaAte", "+999999999-01-01T00:00:00Z"));
        return casos.entrySet().stream().map(e -> dynamicTest(e.getKey(), () -> recusa(emitir(e.getValue()), CodigoErro.LICENCA_ILEGIVEL)));
    }

    private String emitir(Consumer<Map<String, Object>> alteracao) {
        return emissor.licenca(instalacao, 1, EMISSAO, FIM, alteracao);
    }

    private void recusa(String ficheiro, CodigoErro codigo) {
        assertThatThrownBy(() -> verificador.licenca(ficheiro)).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(codigo));
    }
}
