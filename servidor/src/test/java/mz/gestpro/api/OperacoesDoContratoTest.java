package mz.gestpro.api;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.stream.BaseStream;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.autoconfigure.error.BasicErrorController;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

/** Nenhum endpoint escapa ao ponto único, e cada um declara exactamente o que o contrato diz. */
@TesteDoServidor
class OperacoesDoContratoTest {
    record Declarada(String modulo, String classe, String permissao, boolean publica, boolean transaccaoPropria, boolean semPosto, boolean porPin, boolean aprovavel) {}

    @Autowired RequestMappingHandlerMapping rotas;
    @Autowired List<HandlerMapping> mapeamentos;
    @Autowired ServletContext servlets;
    @Autowired FilterChainProxy seguranca;

    @Test
    void todosOsEndpointsDeclaramAOperacao() {
        rotas.getHandlerMethods().forEach((rota, metodo) -> {
            if (metodo.getBeanType() == BasicErrorController.class) return;
            var operacao = metodo.getMethodAnnotation(Operacao.class);
            assertThat(operacao).as("%s em %s", rota, metodo).isNotNull();
            // Sem verbo, a rota escaparia à comparação com o contrato.
            if (metodo.getBeanType() != OperacaoDesconhecida.class) assertThat(rota.getMethodsCondition().getMethods()).as("%s", rota).isNotEmpty();
            // Sem Posto não há sessão, e uma operação pública não tem quem a aprove.
            if (operacao.semPosto()) assertThat(operacao.publica()).as("%s", rota).isTrue();
            if (operacao.aprovavel()) assertThat(operacao.publica()).as("%s", rota).isFalse();
            if (!operacao.permissao().isEmpty()) assertThat(PermissoesEfectivas.modulo(operacao.permissao())).as("%s", rota).contains(operacao.modulo());
            // Uma resposta produzida mais tarde correria fora da transacção.
            assertThat(metodo.getReturnType().getParameterType()).as("%s", rota).satisfies(t -> {
                for (var tardia : List.of(Callable.class, CompletionStage.class, DeferredResult.class, ResponseBodyEmitter.class, StreamingResponseBody.class, BaseStream.class))
                    assertThat(tardia.isAssignableFrom(t)).isFalse();
            });
        });
    }

    @Test
    void nadaRespondeForaDosControladores() {
        assertThat(servlets.getServletRegistrations().keySet()).containsExactly("dispatcherServlet");
        for (var m : mapeamentos)
            switch (m) {
                case RequestMappingHandlerMapping r -> assertThat(r).isSameAs(rotas);
                case RouterFunctionMapping r -> assertThat(r.getRouterFunction()).isNull();
                case AbstractUrlHandlerMapping u -> {
                    assertThat(u.getHandlerMap()).as("%s", u).isEmpty();
                    assertThat(u.getRootHandler()).as("%s", u).isNull();
                    assertThat(u.getDefaultHandler()).as("%s", u).isNull();
                }
                default -> throw new AssertionError("Mapeamento desconhecido: " + m);
            }
    }

    /** Um filtro corre antes do ponto único. Acrescentar um é uma decisão, por isso a lista está à vista. */
    @Test
    void osFiltrosSaoOsConhecidos() {
        assertThat(servlets.getFilterRegistrations().keySet())
            .containsExactlyInAnyOrder("limiteDoCorpo", "characterEncodingFilter", "requestContextFilter", "springSecurityFilterChain", "Tomcat WebSocket (JSR356) Filter");
        assertThat(seguranca.getFilterChains()).singleElement().satisfies(c -> assertThat(c.getFilters().stream().map(f -> f.getClass().getSimpleName()))
            .containsExactly("DisableEncodeUrlFilter", "WebAsyncManagerIntegrationFilter", "SecurityContextHolderFilter", "HeaderWriterFilter",
                "RequestCacheAwareFilter", "SecurityContextHolderAwareRequestFilter", "AnonymousAuthenticationFilter", "SessionManagementFilter",
                "ExceptionTranslationFilter", "AuthorizationFilter"));
    }

    @Test
    void asOperacoesSaoAsDoContrato() throws Exception {
        var obtidas = new TreeMap<String, Declarada>();
        rotas.getHandlerMethods().forEach((rota, metodo) -> {
            var o = metodo.getMethodAnnotation(Operacao.class);
            if (o == null || metodo.getBeanType() == OperacaoDesconhecida.class) return;
            for (var caminho : rota.getPatternValues())
                for (var verbo : rota.getMethodsCondition().getMethods())
                    obtidas.put(verbo + " " + caminho, new Declarada(o.modulo().name(), o.classe().name(), o.permissao(), o.publica(), o.transaccaoPropria(),
                        o.semPosto(), o.porPin(), o.aprovavel()));
        });
        assertThat(obtidas).isEqualTo(doContrato(false));
        // Uma operação já feita não pode ficar marcada: a marca tira-se com ela.
        assertThat(obtidas).doesNotContainKeys(doContrato(true).keySet().toArray(String[]::new));
    }

    /** {@code x-por-construir} diz que ainda está por fazer. No fim da fase que a faz não pode restar nenhuma dela. */
    @SuppressWarnings("unchecked")
    private static Map<String, Declarada> doContrato(boolean porConstruir) throws Exception {
        Map<String, Object> yaml = new Yaml().load(Files.readString(Path.of("../docs/contratos/api-v1.yaml")));
        var esperadas = new TreeMap<String, Declarada>();
        ((Map<String, Map<String, Object>>) yaml.get("paths")).forEach((caminho, verbos) -> verbos.forEach((verbo, valor) -> {
            if (!new TreeSet<>(List.of("get", "post", "put", "delete")).contains(verbo)) return;
            var o = (Map<String, Object>) valor;
            if (o.containsKey("x-por-construir") != porConstruir) return;
            esperadas.put(verbo.toUpperCase() + " /api/v1" + caminho, new Declarada((String) o.getOrDefault("x-modulo", Modulo.NUCLEO.name()), (String) o.get("x-classe"),
                (String) o.getOrDefault("x-permissao", ""), List.of().equals(o.get("security")), "propria".equals(o.get("x-transaccao")),
                o.containsKey("x-sem-posto"), o.containsKey("x-por-pin"), o.containsKey("x-aprovavel")));
        }));
        return esperadas;
    }
}
