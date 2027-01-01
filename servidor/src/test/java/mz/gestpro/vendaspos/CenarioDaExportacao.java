package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.zip.ZipInputStream;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.arranque.ClienteFixado;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** Exporta por HTTPS, lê o pacote e sabe parar a exportação a meio. */
@Import(CenarioDaExportacao.Leituras.class)
@Timeout(120) // um pedido que o Servidor não acabe falha, em vez de prender a corrida
abstract class CenarioDaExportacao extends CenarioDoPos {
    @Autowired Leituras leituras;

    /** Faz uma coisa, uma só vez, antes de se ler certa tabela. Corre no fio de quem a lê, com a transacção dele aberta. */
    @TestConfiguration
    static class Leituras implements ExecuteListener {
        record Antes(Predicate<String> sql, Runnable fazer) {}

        private final AtomicReference<Antes> antes = new AtomicReference<>();

        void antesDeLer(String tabela, Runnable fazer) {
            antesDe(sql -> sql.endsWith("from \"" + tabela + "\""), fazer);
        }

        void antesDe(Predicate<String> sql, Runnable fazer) {
            antes.set(new Antes(sql, fazer));
        }

        @Bean
        DefaultExecuteListenerProvider escutaDeLeituras() {
            return new DefaultExecuteListenerProvider(this);
        }

        @Override
        public void executeStart(ExecuteContext c) {
            var a = antes.get();
            if (a != null && c.sql() != null && a.sql().test(c.sql()) && antes.compareAndSet(a, null)) a.fazer().run();
        }
    }

    HttpResponse<InputStream> abrirExportacao(HttpClient cliente, String quem) throws Exception {
        return cliente.send(HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1/exportacao")).version(HttpClient.Version.HTTP_1_1)
            .header("Authorization", "Bearer " + quem).header(PostosDeTeste.CABECALHO, PostosDeTeste.da(quem, dados)).build(), BodyHandlers.ofInputStream());
    }

    /** Cada ficheiro do pacote, lido até ao fim. */
    Map<String, byte[]> exportar() throws Exception {
        try (var cliente = ClienteFixado.cliente(dados)) {
            var r = abrirExportacao(cliente, admin);
            var ficheiros = new LinkedHashMap<String, byte[]>();
            // O corpo fecha-se em qualquer caminho: HttpClient.close() espera sem limite por um que ficou por ler, e escondia a falha.
            try (var zip = new ZipInputStream(r.body())) {
                assertThat(r.statusCode()).isEqualTo(200);
                assertThat(r.headers().firstValue("Content-Type")).contains("application/zip");
                for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) assertThat(ficheiros.put(e.getName(), zip.readAllBytes())).as(e.getName()).isNull();
            }
            return ficheiros;
        }
    }

    static String texto(byte[] ficheiro) {
        return new String(ficheiro, StandardCharsets.UTF_8);
    }

    /** As linhas de um CSV pelo nome da coluna. Um vazio sem aspas é nulo. */
    static List<Map<String, String>> linhas(Map<String, byte[]> pacote, String nome) {
        var csv = texto(pacote.get("dados/" + nome + ".csv"));
        assertThat(csv).startsWith("\uFEFF").endsWith("\r\n");
        var todas = new ArrayList<List<String>>(List.of(new ArrayList<>()));
        var campo = new StringBuilder();
        boolean dentro = false, comAspas = false;
        for (int i = 1; i < csv.length(); i++) {
            var c = csv.charAt(i);
            if (dentro) {
                if (c != '"') campo.append(c);
                else if (csv.charAt(i + 1) == '"') campo.append(csv.charAt(++i));
                else dentro = false;
            } else if (c == '"') dentro = comAspas = true;
            else if (c == ';' || c == '\r') {
                todas.getLast().add(campo.isEmpty() && !comAspas ? null : campo.toString());
                campo.setLength(0);
                comAspas = false;
                if (c == '\r') {
                    assertThat(csv.charAt(++i)).isEqualTo('\n');
                    todas.add(new ArrayList<>());
                }
            } else campo.append(c);
        }
        todas.removeLast();
        var colunas = todas.removeFirst();
        return todas.stream().map(l -> {
            assertThat(l).as(nome).hasSameSizeAs(colunas);
            var linha = new LinkedHashMap<String, String>();
            for (int i = 0; i < l.size(); i++) linha.put(colunas.get(i), l.get(i));
            return (Map<String, String>) linha;
        }).toList();
    }
}
