package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.EXPORTACAO_EM_CURSO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.util.zip.ZipInputStream;
import mz.gestpro.arranque.ClienteFixado;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {"teste.contexto=exportacao-grande", "server.tomcat.connection-timeout=2s"})
class ExportacaoGrandeTest extends CenarioDaExportacao {
    /** Uma tabela maior do que toda a memória desta máquina virtual sai na mesma. Só o volume se fabrica aqui. */
    @Test
    void umaTabelaMaiorDoQueAMemoriaSaiInteira() throws Exception {
        int linhas = (int) (Runtime.getRuntime().maxMemory() * 3 / 2 / 8000);
        bd.execute("INSERT INTO registo_auditoria SELECT gen_random_uuid(), 'teste', n::text, 'TESTE', NULL, jsonb_build_object('x', repeat('x', 8000)), gen_random_uuid(), now() FROM generate_series(1, ?) n", linhas);
        var fim = 0L;
        try (var cliente = ClienteFixado.cliente(dados); var zip = new ZipInputStream(abrirExportacao(cliente, admin).body())) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry())
                if (e.getName().equals("dados/auditoria.csv")) fim = zip.transferTo(OutputStream.nullOutputStream());
        }
        assertThat(fim).isGreaterThan(Runtime.getRuntime().maxMemory());
    }

    /** Quem fica ligado e deixa de ler (um computador que adormeceu) não prende a exportação: o Servidor desiste no limite do Tomcat, aqui encurtado. */
    @Test
    void quemDeixaDeLerNaoPrendeAExportacao() throws Exception {
        bd.execute("INSERT INTO registo_auditoria SELECT gen_random_uuid(), 'teste', md5(n::text), 'TESTE', NULL, NULL, gen_random_uuid(), now() FROM generate_series(1, 300000) n");
        try (var cliente = ClienteFixado.cliente(dados)) {
            var r = abrirExportacao(cliente, admin);
            try (var parado = r.body()) {
                assertThat(r.statusCode()).isEqualTo(200);
                assertThat(pedirBytes("/exportacao", admin).codigo()).isEqualTo(EXPORTACAO_EM_CURSO);
                var limite = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                while (pedirBytes("/exportacao", admin).estado() == 409) {
                    assertThat(System.nanoTime()).as("continua presa").isLessThan(limite);
                    Thread.sleep(200);
                }
                assertThatThrownBy(() -> parado.transferTo(OutputStream.nullOutputStream())).as("o que chegou não passa por inteiro").isInstanceOf(IOException.class);
            }
        }
    }
}
