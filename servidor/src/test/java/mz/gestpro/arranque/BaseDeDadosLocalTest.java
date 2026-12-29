package mz.gestpro.arranque;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import mz.gestpro.GestProServidor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

class BaseDeDadosLocalTest {
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:postgresql://127.0.0.1:5432/gestpro", "jdbc:postgresql://127.0.0.1/gestpro", "jdbc:postgresql://127.8.9.10:1/g",
        "jdbc:postgresql://localhost:5432/gestpro", "jdbc:postgresql://[::1]:5432/gestpro",
        "jdbc:postgresql://localhost/gestpro?sslmode=disable&ApplicationName=GestPro&connectTimeout=5"})
    void aceitaUmPostgreSqlDestaMaquina(String url) {
        assertThat(BaseDeDadosLocal.eLocal(url)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "jdbc:postgresql:gestpro", "jdbc:postgresql:///gestpro", "jdbc:postgresql://192.168.1.10/gestpro",
        "jdbc:postgresql://servidor:5432/gestpro", "jdbc:postgresql://0.0.0.0/gestpro", "jdbc:postgresql://[::]/gestpro",
        "jdbc:postgresql://127.0.0.1.exemplo.mz/g", "jdbc:postgresql://localhost.exemplo.mz/g", "jdbc:postgresql://127.0.0.256/g",
        "jdbc:postgresql://127.1/g", "jdbc:postgresql://127.0.0.1,10.0.0.1/g", "jdbc:postgresql://127.0.0.1:5432,10.0.0.1:5432/g",
        "jdbc:postgresql://10.0.0.1@127.0.0.1/g", "jdbc:postgresql://127.0.0.1@10.0.0.1/g", "jdbc:postgresql://%31%30.0.0.1/g",
        "jdbc:postgresql://127.0.0.1/g?PGHOST=10.0.0.1", "jdbc:postgresql://127.0.0.1/g?service=remoto",
        "jdbc:postgresql://127.0.0.1/g?socketFactory=x.Y", "jdbc:postgresql://127.0.0.1/g?sslmode=disable&host=10.0.0.1",
        "jdbc:postgresql://127.0.0.1/g?%50GHOST=10.0.0.1", "jdbc:postgresql://127.0.0.1/g?loggerFile=x",
        "jdbc:pgsql://127.0.0.1/g", "jdbc:postgresql://127.0.0.1/g\n?PGHOST=10.0.0.1"})
    void recusaTudoOQueNaoSejaClaramenteLocal(String url) {
        assertThat(BaseDeDadosLocal.eLocal(url)).isFalse();
    }

    @Test
    void oServidorNaoArrancaComUmPostgreSqlRemoto() {
        assertThatThrownBy(() -> arrancar("--spring.datasource.url=jdbc:postgresql://192.0.2.1:5432/gestpro"))
            .hasStackTraceContaining("só arranca com um PostgreSQL desta máquina");
    }

    /** A verificação é sobre a ligação que vai mesmo ser usada, não só sobre spring.datasource.url. */
    @ParameterizedTest
    @ValueSource(strings = {
        "--spring.datasource.hikari.jdbc-url=jdbc:postgresql://192.0.2.1/g",
        "--spring.datasource.hikari.data-source-properties.PGHOST=192.0.2.1",
        "--spring.flyway.url=jdbc:postgresql://192.0.2.1/g"})
    void nemPorOutraPropriedade(String propriedade) {
        assertThatThrownBy(() -> arrancar("--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/g", propriedade))
            .hasStackTraceContaining("só arranca com um PostgreSQL desta máquina");
    }

    private void arrancar(String... propriedades) {
        var argumentos = new java.util.ArrayList<>(java.util.List.of("--server.port=0", "--gestpro.dados=" + temp.resolve("dados"),
            "--spring.datasource.username=x", "--spring.datasource.password=x"));
        argumentos.addAll(java.util.List.of(propriedades));
        new SpringApplicationBuilder(GestProServidor.class).run(argumentos.toArray(String[]::new)).close();
    }
}
