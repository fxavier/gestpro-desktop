package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import mz.gestpro.arranque.InstalacaoParada;
import mz.gestpro.faturacao.PdfsGuardados;
import mz.gestpro.licenciamento.LicencasNaBase;
import mz.gestpro.nucleo.Pacote;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.GenericApplicationContext;

/** Uma cópia de dados de teste não se repõe com um pacote normal, nem uma verdadeira com um de teste. */
class CopiaDeOutroTipoTest extends CenarioDeCopias {
    private boolean deTeste;

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        super.pecas(servidor);
        servidor.registerBean("pacoteDoTeste", Pacote.class, () -> new Pacote(deTeste), d -> d.setPrimary(true));
    }

    @BeforeEach
    void comCopias() {
        activarCopias();
    }

    /** O servidor do cenário nasceu normal. */
    private void nascerDeTeste() {
        deTeste = true;
        destino = pasta.resolve("destino-de-teste");
        nascer();
        activarCopias();
    }

    private Restauro.Resultado repor(Path copia, boolean pacoteDeTeste, String codigo) throws Restauro.Parado {
        return repor(copia, pacoteDeTeste, true, codigo);
    }

    private Restauro.Resultado repor(Path copia, boolean pacoteDeTeste, boolean salvaguardar, String codigo) throws Restauro.Parado {
        var i = InstalacaoParada.abrir(Path.of(dados));
        var servidor = new Ligacao(ambiente().get("GESTPRO_BD_URL"), CONTA, SENHA_DA_CONTA);
        var admin = new Ligacao(servidor.url(), ambiente().get("GESTPRO_BD_ADMIN_UTILIZADOR"), ambiente().get("GESTPRO_BD_ADMIN_PALAVRA_PASSE"));
        return new Restauro(servidor, admin, i.dados(), i.ficheiros(), i.identidade().id(), new ProgramasDoPostgres(postgres()), new PdfsGuardados(), new LicencasNaBase(), relogio,
            new Pacote(pacoteDeTeste), p -> {}).repor(copia, salvaguardar, () -> codigo);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void numComputadorNovoRecusaSeAntesDeTrocarAsBases(boolean copiaDeTeste) throws Exception {
        if (copiaDeTeste) nascerDeTeste();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        deTeste = !copiaDeTeste;
        computadorNovo();
        assertThatThrownBy(() -> repor(copia, !copiaDeTeste, codigo)).isInstanceOfSatisfying(Restauro.Parado.class, e -> {
            assertThat(e.motivo).isEqualTo(Restauro.Motivo.OUTRO_TIPO);
            assertThat(e).hasMessageContaining("Nada foi alterado").hasMessageContaining(copiaDeTeste ? "Esta cópia é de dados de teste" : "Esta cópia é de dados verdadeiros");
            // Trocar só de pacote não chega: a base que este arrancou ficou do tipo dele. E ninguém apaga dados verdadeiros por causa de uma cópia de teste.
            if (copiaDeTeste) assertThat(e).hasMessageContaining("use o pacote de teste noutro computador").hasMessageNotContaining("apague");
            else assertThat(e).hasMessageContaining("remova o GestPro, apague também os dados de teste e instale o GestPro normal");
        });
        assertThat(basesComecadasPor(base)).containsExactly(base);
        assertThat(contar("utilizador")).as("a que havia, vazia").isZero();
        arrancar();
        parar();

        deTeste = copiaDeTeste;
        computadorNovo();
        assertThat(repor(copia, copiaDeTeste, codigo).anterior()).as("com o pacote certo repõe-se").isNotNull();
        arrancar();
        assertThat(entrar("admin")).isNotBlank();
    }

    /** Senão, o registo de séries dos dados de teste provava números que as séries verdadeiras nunca deram. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void porCimaDeDadosDoOutroTipoNemSeComeca(boolean dadosDeTeste) {
        if (dadosDeTeste) nascerDeTeste();
        var copia = copia();
        parar();
        assertThatThrownBy(() -> repor(copia, !dadosDeTeste, "")).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.OUTRO_TIPO))
            .hasMessageContaining("os dados deste computador são " + (dadosDeTeste ? "de teste" : "verdadeiros")).hasMessageContaining("Nada foi alterado");
        assertThat(Path.of(dados, "salvaguardas")).doesNotExist();
        assertThat(basesComecadasPor(base)).containsExactly(base);
        if (dadosDeTeste) assertThat(ferramenta("", "repor", copia.toString()).codigo()).as("e a ferramenta usa a marca do .jar").isEqualTo(12);
    }

    private void comoAntesDaV23() {
        naBase(b -> {
            voltarAV23(b);
            b.execute("DROP TABLE origem");
            return b.execute("DELETE FROM flyway_schema_history WHERE version::int >= 23");
        });
    }

    /** Essa base ainda não diz de que tipo é, e quem a repõe é o primeiro a pegar-lhe: nenhum servidor a migrou. */
    @Test
    void umaCopiaDeTesteNaoSePoePorCimaDeDadosVerdadeirosDeAntesDaV23() {
        nascerDeTeste();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        deTeste = false;
        nascer();
        parar();
        comoAntesDaV23();
        assertThatThrownBy(() -> repor(copia, true, codigo)).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.OUTRO_TIPO))
            .hasMessageContaining("os dados deste computador são verdadeiros").hasMessageContaining("Nada foi alterado");
        assertThat(Path.of(dados, "salvaguardas")).doesNotExist();
        assertThat(basesComecadasPor(base)).containsExactly(base);
        arrancar();
        assertThat(entrar("admin")).as("com o pacote normal continua tudo").isNotBlank();
    }

    /** Sem contas não há dados de ninguém: o computador acabou de se instalar. */
    @Test
    void numaBaseDeAntesDaV23MasSemContasRepoeSe() throws Exception {
        nascerDeTeste();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        computadorNovo();
        comoAntesDaV23();
        assertThat(repor(copia, true, codigo).anterior()).isNotNull();
        arrancar();
        assertThat(entrar("admin")).isNotBlank();
    }

    private void semSeDeixarLer() {
        naBase(b -> b.execute("REVOKE ALL ON origem FROM " + CONTA));
    }

    /** Senão, a base de teste ficava com o registo de séries dos dados verdadeiros. */
    @Test
    void umPacoteDeTesteNaoTrocaUmaBaseQueNaoConsegueLer() {
        nascerDeTeste();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        deTeste = false;
        nascer();
        parar();
        semSeDeixarLer();
        assertThatThrownBy(() -> repor(copia, true, false, codigo)).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.OUTRO_TIPO))
            .hasMessageContaining("não se consegue ver se os dados deste computador são verdadeiros").hasMessageContaining("Nada foi alterado");
        assertThat(basesComecadasPor(base)).containsExactly(base);
    }

    /** É para isso que se repõe. */
    @Test
    void umPacoteNormalRepoePorCimaDeUmaBaseQueNaoConsegueLer() throws Exception {
        var copia = copia();
        parar();
        semSeDeixarLer();
        assertThat(repor(copia, false, false, "").anterior()).isNotNull();
        arrancar();
        assertThat(entrar("admin")).isNotBlank();
    }

    /** Perdeu-se a base, mas as séries e os PDF que ficaram na pasta de dados são verdadeiros. */
    @Test
    void semBaseNaoSeMandaApagarOQueNaoSeSabeSeEDeTeste() {
        var copia = copia();
        parar();
        comoAdministrador("DROP DATABASE " + base);
        assertThatThrownBy(() -> repor(copia, true, "")).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.OUTRO_TIPO))
            .hasMessageContaining("Esta cópia é de dados verdadeiros").hasMessageContaining("instale o GestPro normal, sem apagar nada deste computador").hasMessageNotContaining("apague");
        assertThat(basesComecadasPor(base)).isEmpty();
    }
}
