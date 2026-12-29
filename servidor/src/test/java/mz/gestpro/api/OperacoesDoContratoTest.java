package mz.gestpro.api;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.autoconfigure.error.BasicErrorController;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.Yaml;

/** Nenhum endpoint escapa ao ponto único, e cada um declara exactamente o que o contrato diz. */
@TesteDoServidor
class OperacoesDoContratoTest {
    record Declarada(String classe, String permissao, boolean publica, boolean transaccaoPropria) {}

    @Autowired RequestMappingHandlerMapping rotas;
    @Autowired List<HandlerMapping> mapeamentos;
    @Autowired ServletContext servlets;

    @Test
    void todosOsEndpointsDeclaramAOperacao() {
        rotas.getHandlerMethods().forEach((rota, metodo) -> {
            if (metodo.getBeanType() != BasicErrorController.class)
                assertThat(metodo.getMethodAnnotation(Operacao.class)).as("%s em %s", rota, metodo).isNotNull();
        });
    }

    @Test
    void nadaRespondeForaDosControladores() {
        // Um segundo servlet, ou recursos estáticos, não passariam pelo interceptor.
        assertThat(servlets.getServletRegistrations().keySet()).containsExactly("dispatcherServlet");
    }

    @Test
    void asOperacoesSaoAsDoContrato() throws Exception {
        var obtidas = new TreeMap<String, Declarada>();
        rotas.getHandlerMethods().forEach((rota, metodo) -> {
            var o = metodo.getMethodAnnotation(Operacao.class);
            if (o == null || metodo.getBeanType() == OperacaoDesconhecida.class) return;
            assertThat(o.modulo()).isEqualTo(Modulo.NUCLEO);
            for (var caminho : rota.getPatternValues())
                for (var verbo : rota.getMethodsCondition().getMethods())
                    obtidas.put(verbo + " " + caminho, new Declarada(o.classe().name(), o.permissao(), o.publica(), o.transaccaoPropria()));
        });
        assertThat(obtidas).isEqualTo(doContrato());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Declarada> doContrato() throws Exception {
        Map<String, Object> yaml = new Yaml().load(Files.readString(Path.of("../docs/contratos/api-v1.yaml")));
        var esperadas = new TreeMap<String, Declarada>();
        ((Map<String, Map<String, Object>>) yaml.get("paths")).forEach((caminho, verbos) -> verbos.forEach((verbo, valor) -> {
            if (!new TreeSet<>(List.of("get", "post", "put", "delete")).contains(verbo)) return;
            var o = (Map<String, Object>) valor;
            esperadas.put(verbo.toUpperCase() + " /api/v1" + caminho, new Declarada((String) o.get("x-classe"),
                (String) o.getOrDefault("x-permissao", ""), List.of().equals(o.get("security")), "propria".equals(o.get("x-transaccao"))));
        }));
        return esperadas;
    }
}
