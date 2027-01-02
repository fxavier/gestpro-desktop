package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import mz.gestpro.nucleo.Origem;
import mz.gestpro.nucleo.Pacote;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.support.GenericApplicationContext;

/** Uma factura de teste não pode voltar a sair como verdadeira, nem um pacote de teste emitir nas séries verdadeiras. */
@ExtendWith(OutputCaptureExtension.class)
class OrigemTest extends CenarioDeReposicao {
    /** Nulo: o que o .jar diz. */
    private Boolean deTeste;
    private String buildInfo;

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        if (deTeste != null) servidor.registerBean("pacoteDoTeste", Pacote.class, () -> new Pacote(deTeste), d -> d.setPrimary(true));
    }

    @Override
    protected Map<String, Object> propriedades() {
        return buildInfo == null ? Map.of() : Map.of("spring.info.build.location", buildInfo);
    }

    private void recusa(boolean pacoteDeTeste) {
        parar();
        deTeste = pacoteDeTeste;
        assertThatThrownBy(this::arrancar).hasRootCauseInstanceOf(Origem.Outra.class);
    }

    private List<?> linhas(String tabela) {
        return naBase(b -> b.fetchValues("SELECT t::text FROM " + tabela + " t ORDER BY 1"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void comOsDadosDoOutroTipoNaoArrancaDizPorqueENaoMexeEmNada(boolean dadosDeTeste, CapturedOutput saida) {
        deTeste = dadosDeTeste;
        nascer();
        var antes = List.of(linhas("serie_documento"), linhas("utilizador"), linhas("flyway_schema_history"), linhas("origem"));
        int ate = saida.getAll().length();

        recusa(!dadosDeTeste);

        var registo = saida.getAll().substring(ate);
        var razao = registo.substring(registo.indexOf("APPLICATION FAILED TO START"));
        assertThat(razao).contains("Nada foi apagado").contains(dadosDeTeste ? "foram criados por um PACOTE DE TESTE" : "Este é um PACOTE DE TESTE")
            .contains(dadosDeTeste ? "apague também os dados de teste" : "Volte a instalar o GestPro normal");
        assertThat(razao.lines()).as("os scripts do serviço só mostram as últimas 30 linhas").hasSizeLessThan(20);
        assertThat(razao).doesNotContain("\tat ");
        assertThat(List.of(linhas("serie_documento"), linhas("utilizador"), linhas("flyway_schema_history"), linhas("origem"))).isEqualTo(antes);

        deTeste = dadosDeTeste;
        arrancar();
        assertThat(entrar("admin")).as("com o pacote certo continua tudo").isNotBlank();
    }

    /** A do cenário nasceu com o .jar tal como está. */
    @Test
    void asInstalacoesDeAntesSaoNormais() {
        parar();
        naBase(b -> {
            voltarAV23(b);
            b.execute("DROP TABLE origem");
            return b.execute("DELETE FROM flyway_schema_history WHERE version::int >= 23");
        });
        var migracoes = linhas("flyway_schema_history");
        recusa(true);
        assertThat(linhas("flyway_schema_history")).as("recusa-se antes de migrar").isEqualTo(migracoes);
        deTeste = false;
        arrancar();
        assertThat(linhas("origem").toString()).isEqualTo("[(t,f)]");
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000001");
    }

    /** Uma instalação que parou antes de criar o administrador ainda não tem dados de ninguém. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void umaBaseSemContasFicaDoTipoDeQuemAAbre(boolean comTabelas) {
        parar();
        base = novaBase("");
        if (comTabelas) {
            arrancar();
            parar();
            naBase(b -> {
                voltarAV23(b);
                b.execute("DROP TABLE origem");
                return b.execute("DELETE FROM flyway_schema_history WHERE version::int >= 23");
            });
        }
        deTeste = true;
        arrancar();
        assertThat(linhas("origem").toString()).isEqualTo("[(t,t)]");
    }

    /** Nem por engano: quem lhe pegar com a conta do servidor também não a muda. */
    @Test
    void aOrigemNuncaMuda() {
        for (var sql : List.of("UPDATE origem SET teste = NOT teste", "DELETE FROM origem", "TRUNCATE origem"))
            assertThatThrownBy(() -> naBase(b -> b.execute(sql))).as(sql).hasMessageContaining("só aceita acréscimos");
        assertThatThrownBy(() -> naBase(b -> b.execute("INSERT INTO origem (teste) VALUES (true)"))).hasMessageContaining("origem_pkey");
    }

    @Test
    void umaPropriedadeNaoFazDeUmPacoteNormalUmDeTeste() throws Exception {
        var falso = Files.writeString(pasta.resolve("build-info.properties"), "build.version=9.9.9\nbuild.teste=true\n");
        parar();
        buildInfo = falso.toUri().toString();
        arrancar();
        assertThat(pedir("GET", "/saude", null, null).texto("versao")).as("a propriedade chegou ao Spring, mas a marca não").isEqualTo("9.9.9");
        assertThat(peca(Pacote.class).deTeste()).isFalse();
    }
}
