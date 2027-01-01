package mz.gestpro.arranque;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import mz.gestpro.nucleo.Pacote;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** O que o diagnóstico diz do servidor. Da base vão versões e contagens, nunca o que as linhas têm. */
@Configuration
class DiagnosticoDoServidor {
    /** Só o que está aqui: das outras fazem parte a morada e a palavra-passe da base. */
    private static final List<String> CONFIGURACAO = List.of("server.port", "server.tomcat.max-connections", "spring.threads.virtual.enabled",
        "spring.datasource.hikari.connection-timeout", "spring.datasource.hikari.maximum-pool-size", "spring.lifecycle.timeout-per-shutdown-phase", "logging.level.root");

    @Bean
    SeccaoDoDiagnostico versoesNoDiagnostico(BuildProperties build, Pacote pacote, Clock clock) {
        var arrancado = clock.instant();
        return seccao("versoes.json", () -> Map.of("programa", SaudeController.versao(build, pacote), "java", Runtime.version().toString(), "fornecedorDoJava", System.getProperty("java.vendor"),
            "sistema", System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"),
            "processadores", Runtime.getRuntime().availableProcessors(), "memoriaMaximaEmBytes", Runtime.getRuntime().maxMemory(), "arrancadoEm", arrancado, "agora", clock.instant()));
    }

    @Bean
    SeccaoDoDiagnostico baseDeDadosNoDiagnostico(DSLContext bd) {
        return seccao("base-de-dados.json", () -> {
            var linhas = new TreeMap<String, Integer>();
            for (var tabela : bd.fetch("SELECT tablename FROM pg_tables WHERE schemaname = current_schema()").getValues(0, String.class))
                linhas.put(tabela, bd.fetchCount(DSL.table(DSL.name(tabela))));
            var conteudo = new LinkedHashMap<String, Object>();
            conteudo.put("postgresql", bd.fetchSingle("SELECT current_setting('server_version')").get(0, String.class));
            conteudo.put("tamanhoEmBytes", bd.fetchSingle("SELECT pg_database_size(current_database())").get(0, Long.class));
            conteudo.put("migracoes", bd.fetch("SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank").intoMaps());
            conteudo.put("linhas", linhas);
            return conteudo;
        });
    }

    @Bean
    SeccaoDoDiagnostico discoNoDiagnostico(@Value("${gestpro.dados}") String dados) {
        return seccao("disco.json", () -> {
            try {
                var disco = Files.getFileStore(Path.of(dados));
                return Map.of("totalEmBytes", disco.getTotalSpace(), "livreEmBytes", disco.getUsableSpace());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Bean
    SeccaoDoDiagnostico configuracaoNoDiagnostico(Environment ambiente) {
        return seccao("configuracao.json", () -> {
            var valores = new LinkedHashMap<String, String>();
            CONFIGURACAO.forEach(nome -> valores.put(nome, ambiente.getProperty(nome)));
            return valores;
        });
    }

    private static SeccaoDoDiagnostico seccao(String ficheiro, Supplier<Object> conteudo) {
        return new SeccaoDoDiagnostico() {
            @Override
            public String ficheiro() {
                return ficheiro;
            }

            @Override
            public Object conteudo() {
                return conteudo.get();
            }
        };
    }
}
