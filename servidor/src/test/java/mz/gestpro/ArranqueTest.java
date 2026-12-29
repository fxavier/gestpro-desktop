package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

@TesteDoServidor
class ArranqueTest {
    @LocalServerPort int porto;
    @org.springframework.beans.factory.annotation.Value("${gestpro.dados}") String dados;
    @Autowired Flyway flyway;
    @Autowired org.jooq.DSLContext bd;

    @Test
    void numaBaseVaziaAplicaAsMigracoesERespondeQueEstaBem() throws Exception {
        var r = pedir("/api/v1/saude");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"baseDados\":\"OK\"");
        assertThat(flyway.info().applied()).isNotEmpty();
    }

    @Test
    void voltarAMigrarNaoAlteraNada() {
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void osRegistosSoAceitamAcrescimos() {
        for (var tabela : java.util.List.of("licenca_revisao", "registo_acesso"))
            for (var sql : java.util.List.of("DELETE FROM " + tabela, "TRUNCATE " + tabela))
                assertThatThrownBy(() -> bd.execute(sql)).hasMessageContaining("só aceita acréscimos");
    }

    @Test
    void oRestoDaApiExigeSessao() throws Exception {
        assertThat(pedir("/api/v1/qualquer-coisa").statusCode()).isEqualTo(401);
    }

    private java.net.http.HttpResponse<String> pedir(String caminho) throws Exception {
        return mz.gestpro.arranque.ClienteFixado.pedir(dados, porto, caminho);
    }
}
