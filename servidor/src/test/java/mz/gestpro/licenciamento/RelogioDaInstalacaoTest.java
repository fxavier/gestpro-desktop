package mz.gestpro.licenciamento;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.contratos.DireitoAosModulos.Situacao.*;
import static mz.gestpro.licenciamento.LicencaDaInstalacaoTest.recusa;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** O último instante visto só se move por consultas, licenças e desbloqueios, como em produção. */
class RelogioDaInstalacaoTest extends CenarioDeLicenciamento {
    static final Duration CINCO_MINUTOS = Duration.ofMinutes(5);

    @Test
    void sohMaisDeCincoMinutosAtrasDoUltimoInstanteVistoEhRecuado() {
        agora.instante = INICIO.plus(DIA);
        licenca.actual();
        agora.instante = INICIO.plus(DIA).minus(CINCO_MINUTOS);
        assertThat(relogio.recuado()).isFalse();
        assertThatCode(relogio::exigirCertoParaEmitir).doesNotThrowAnyException();
        agora.instante = agora.instante.minusNanos(1);
        assertThat(relogio.recuado()).isTrue();
        recusa(relogio::exigirCertoParaEmitir, RELOGIO_RECUADO);
    }

    @Test
    void oUltimoInstanteNuncaRecuaSozinho() {
        agora.instante = INICIO.plus(DIA);
        licenca.actual();
        agora.instante = INICIO;
        licenca.actual();
        licenca.consultar();
        assertThat(relogio.recuado()).isTrue();
        assertThat(relogio.agora()).as("para o fecho do mês vale o que já se viu").isEqualTo(INICIO.plus(DIA));
        agora.instante = INICIO.plus(DIA);
        assertThat(relogio.recuado()).isFalse();
        agora.instante = INICIO.plus(DIA).plusSeconds(1);
        assertThat(relogio.agora()).isEqualTo(agora.instante);
    }

    @Test
    void comORelogioRecuadoSoAEmissaoPara() {
        licenca.importar(emitir(1));
        agora.instante = INICIO.plus(DIA);
        licenca.actual();
        agora.instante = INICIO.plus(DIA).minus(Duration.ofHours(1));
        assertThat(licenca.consultar().relogioRecuado()).isTrue();
        assertThat(licenca.actual().situacao()).isEqualTo(VALIDA);
        assertThat(licenca.actual().modulos()).hasSize(4);
        assertThat(licenca.importar(emitir(2)).licenca().orElseThrow().revisao()).isEqualTo(2);
    }

    @Test
    void atrasarORelogioNaoRessuscitaUmaLicencaExpirada() {
        licenca.importar(emitir(1));
        agora.instante = FIM.plus(DIA);
        licenca.actual();
        agora.instante = INICIO;
        assertThat(licenca.actual().situacao()).isEqualTo(TOLERANCIA);
        assertThat(licenca.consultar().diasRestantes()).hasValue(14);

        agora.instante = FIM.plus(DIA.multipliedBy(16));
        licenca.actual();
        agora.instante = INICIO;
        assertThat(licenca.actual().situacao()).isEqualTo(LEITURA);
        assertThat(licenca.actual().modulos()).isEmpty();
        assertThat(licenca.consultar().situacao()).isEqualTo(LEITURA);
        assertThat(licenca.importar(emitir(2)).situacao()).isEqualTo(LEITURA);
    }

    /** O custo aceite: um relógio que esteve em 2035 leva a Leitura, e só um desbloqueio a desfaz. */
    @Test
    void umUltimoInstanteErradoLevaALeituraEODesbloqueioRepoeSemReiniciar() {
        licenca.importar(emitir(1));
        agora.instante = Instant.parse("2035-01-01T00:00:00Z");
        licenca.actual();
        agora.instante = INICIO.plus(DIA);
        assertThat(licenca.actual().situacao()).isEqualTo(LEITURA);

        relogio.desbloquear(emissor.desbloqueio(instalacao, agora.instante));
        assertThat(licenca.actual().situacao()).isEqualTo(VALIDA);
        assertThat(licenca.actual().modulos()).hasSize(4);
        assertThat(licenca.consultar().relogioRecuado()).isFalse();
    }

    /** O intervalo entre escritas é de um minuto: até aí, o último instante fica o anterior. */
    @Test
    void naoGravaAntesDePassarUmMinuto() {
        agora.instante = INICIO.plusSeconds(60);
        licenca.actual();
        agora.instante = INICIO.minus(CINCO_MINUTOS);
        assertThat(relogio.recuado()).isFalse();

        agora.instante = INICIO.plusSeconds(61);
        licenca.actual();
        agora.instante = INICIO.minus(CINCO_MINUTOS);
        assertThat(relogio.recuado()).isTrue();
    }

    @Test
    void aDataDeEmissaoDeUmaLicencaAceiteContaComoInstanteVisto() {
        var emissao = INICIO.plus(DIA);
        licenca.importar(emissor.licenca(instalacao, 1, emissao, FIM, c -> {}));
        assertThat(relogio.recuado()).isTrue();
        agora.instante = emissao;
        assertThat(relogio.recuado()).isFalse();
    }

    @Test
    void umaLicencaRecusadaNaoContaComoInstanteVisto() {
        licenca.importar(emitir(2));
        recusa(() -> licenca.importar(emissor.licenca(instalacao, 1, INICIO.plus(DIA), FIM, c -> {})), REVISAO_INFERIOR);
        assertThat(relogio.recuado()).isFalse();
    }

    @Test
    void umDesbloqueioCorrigeUmUltimoInstanteErradoSemTocarNaLicenca() {
        licenca.importar(emitir(1));
        agora.instante = Instant.parse("2035-01-01T00:00:00Z");
        licenca.actual();
        agora.instante = INICIO.plus(DIA);
        assertThat(relogio.recuado()).isTrue();

        relogio.desbloquear(emissor.desbloqueio(instalacao, agora.instante));
        assertThat(relogio.recuado()).isFalse();
        assertThat(licenca.consultar().licenca().orElseThrow().revisao()).isEqualTo(1);
    }

    /** Depois do desbloqueio, a emitidaEm errada da licença em vigor não volta a contar. */
    @Test
    void oDesbloqueioVenceAEmitidaEmDaLicencaEmVigor() {
        var futura = emissor.licenca(instalacao, 1, Instant.parse("2035-01-01T00:00:00Z"), Instant.parse("2036-01-01T00:00:00Z"), c -> {});
        licenca.importar(futura);
        assertThat(relogio.recuado()).isTrue();
        relogio.desbloquear(emissor.desbloqueio(instalacao, INICIO));
        licenca.actual();
        licenca.importar(futura);
        assertThat(relogio.recuado()).isFalse();
    }

    @Test
    void cadaDesbloqueioServeUmaSoVez() {
        var ficheiro = emissor.desbloqueio(instalacao, INICIO);
        relogio.desbloquear(ficheiro);
        agora.instante = INICIO.plus(DIA);
        licenca.actual();
        recusa(() -> relogio.desbloquear(ficheiro), DESBLOQUEIO_JA_USADO);
        agora.instante = INICIO;
        assertThat(relogio.recuado()).isTrue();
    }

    @Test
    void umDesbloqueioDeOutraInstalacaoOuUmaLicencaNaoServem() {
        recusa(() -> relogio.desbloquear(emissor.desbloqueio(instalacaoQualquer(), INICIO)), OUTRA_INSTALACAO);
        recusa(() -> relogio.desbloquear(emitir(1)), CHAVE_DESCONHECIDA);
    }

    /** Uma consulta não pode ficar à espera de uma transacção de negócio que já mexeu no relógio. */
    @Test
    void gravarOInstanteNuncaEsperaPorOutraTransaccao() {
        agora.instante = INICIO.plus(DIA);
        emTransaccao(() -> {
            licenca.actual();
            assertThat(java.util.concurrent.CompletableFuture.supplyAsync(licenca::actual)).succeedsWithin(Duration.ofSeconds(5));
        });
    }
}
