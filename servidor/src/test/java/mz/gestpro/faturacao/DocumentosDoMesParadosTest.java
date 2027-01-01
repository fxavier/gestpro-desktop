package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.EXPORTACAO_EM_CURSO;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.arranque.ClienteFixado;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(properties = "teste.contexto=documentos-do-mes-parados") // fabrica milhares de facturas sem série
@Timeout(120)
class DocumentosDoMesParadosTest extends CenarioDeFaturacao {
    /** Mais do que as ligações à base. */
    private static final int LEITORES = 12;

    @Autowired TransactionTemplate transaccao;

    /** Quem pede o ficheiro e não o lê (um computador que adormeceu, ou alguém de má-fé) não pára os outros Postos. */
    @Test
    void quemNaoLeOFicheiroNaoPrendeABase() throws Exception {
        milharesDeFacturasComo(emitida(fatura()).texto("id"));
        var parados = new ArrayList<InputStream>();
        try (var cliente = ClienteFixado.cliente(dados)) {
            try {
                String ultimo = null;
                for (int i = 0; i < LEITORES; i++) {
                    ultimo = entrarComo("LEITURA");
                    var r = cliente.send(HttpRequest.newBuilder(URI.create("https://localhost:" + porto + "/api/v1/faturacao/documentos-do-mes/csv?mes=2027-01")).version(HttpClient.Version.HTTP_1_1)
                        .header("Authorization", "Bearer " + ultimo).header(PostosDeTeste.CABECALHO, PostosDeTeste.da(ultimo, dados)).build(), BodyHandlers.ofInputStream());
                    parados.add(r.body());
                    assertThat(r.statusCode()).as("leitor %s", i).isEqualTo(200);
                }
                assertThat(pedir("GET", "/faturas", admin, null).estado()).isEqualTo(200);
                assertThat(pedir("POST", "/clientes", admin, Map.of("nome", "Mercearia", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30)).estado()).isEqualTo(201);
                // Cada um só ocupa o disco do Servidor com um ficheiro de cada vez, e isso não conta para os outros.
                assertThat(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", ultimo).codigo()).isEqualTo(EXPORTACAO_EM_CURSO);
                assertThat(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", admin).estado()).isEqualTo(200);
                assertThat(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", admin).estado()).as("outra vez, depois de acabar").isEqualTo(200);
            } finally {
                for (var p : parados) p.close();
            }
        }
        var temporarios = Path.of(dados, "temporarios").toFile();
        for (int i = 0; i < 100 && temporarios.list().length > 0; i++) Thread.sleep(100);
        assertThat(temporarios.list()).isEmpty();
    }

    /** Cópias de uma factura, com um nome comprido: o ficheiro não cabe no que a rede guarda por ler. */
    private void milharesDeFacturasComo(String modelo) {
        transaccao.executeWithoutResult(t -> {
            bd.execute("SET LOCAL session_replication_role = replica");
            bd.execute("CREATE TEMP TABLE copia ON COMMIT DROP AS SELECT f.*, gen_random_uuid() AS novo, n FROM fatura f, generate_series(1, 4000) n WHERE f.id = ?", UUID.fromString(modelo));
            bd.execute("UPDATE copia SET id = novo, sequencia = 100000 + n, numero = 'FAT/2027/' || (100000 + n), lancamento = gen_random_uuid(), cliente_nome = repeat('x', 5000)");
            bd.execute("ALTER TABLE copia DROP COLUMN novo, DROP COLUMN n");
            bd.execute("INSERT INTO fatura SELECT * FROM copia");
            bd.execute("INSERT INTO fatura_linha SELECT (jsonb_populate_record(l, jsonb_build_object('fatura', c.id))).* FROM fatura_linha l, copia c WHERE l.fatura = ?", UUID.fromString(modelo));
        });
    }
}
