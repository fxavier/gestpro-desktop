package mz.gestpro.licenciamento;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.contratos.DireitoAosModulos.Situacao.*;
import static mz.gestpro.contratos.Modulo.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TitularDaInstalacao;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Limites;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Motivo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

class LicencaDaInstalacaoTest extends CenarioDeLicenciamento {
    @Autowired DireitoAosModulos direito;

    @Test
    void semFicheiroEstaEmLeituraDeImediato() {
        assertThat(direito.actual()).isEqualTo(new DireitoAosModulos.Direito(LEITURA, Set.of(), OptionalInt.empty(), OptionalInt.empty(), OptionalInt.of(1)));
        assertThat(licenca.consultar().motivo()).contains(Motivo.SEM_FICHEIRO);
        assertThat(licenca.consultar().licenca()).isEmpty();
        assertThat(licenca.consultar().diasRestantes()).isEmpty();
    }

    @Test
    void importarDaODireitoSemReiniciar() {
        licenca.importar(emitir(1));
        assertThat(direito.actual()).isEqualTo(new DireitoAosModulos.Direito(VALIDA, Set.of(FATURACAO, INVENTARIO, CAIXA, VENDAS_POS), OptionalInt.of(5), OptionalInt.empty(), OptionalInt.of(3)));
    }

    @Test
    void aInformacaoTrazTudoOQueAApiMostra() {
        var importada = licenca.importar(emitir(7));
        assertThat(importada).isEqualTo(licenca.consultar());
        assertThat(importada.motivo()).isEmpty();
        assertThat(importada.relogioRecuado()).isFalse();
        assertThat(importada.licenca()).contains(new InformacaoDaLicenca.Dados(7, "Exemplo, Lda.", FIM, FIM.plus(DIA.multipliedBy(15)), new Limites(5, 3, null)));
    }

    @Test
    void oTitularEODaLicencaMesmoDepoisDeExpirar() {
        assertThat(licenca.titular()).isEmpty();
        licenca.importar(emitir(1));
        assertThat(licenca.titular()).contains(new TitularDaInstalacao.Titular("Exemplo, Lda.", "400000000"));
        agora.instante = FIM.plus(DIA.multipliedBy(16));
        assertThat(licenca.titular()).contains(new TitularDaInstalacao.Titular("Exemplo, Lda.", "400000000"));
    }

    @Test
    void oDireitoTrazOLimiteDeArmazens() {
        licenca.importar(emitir(1, c -> {
            var limites = new java.util.HashMap<String, Object>();
            for (var l : List.of("utilizadores", "postos")) limites.put(l, null);
            limites.put("armazens", 2);
            c.put("limites", limites);
        }));
        assertThat(direito.actual().armazens()).hasValue(2);
        assertThat(direito.actual().utilizadores()).isEmpty();
    }

    @Test
    void semLimiteDeUtilizadoresODireitoNaoTrazLimite() {
        licenca.importar(emitir(1, c -> {
            var limites = new java.util.HashMap<String, Object>();
            for (var l : List.of("utilizadores", "postos", "armazens")) limites.put(l, null);
            c.put("limites", limites);
        }));
        assertThat(direito.actual().utilizadores()).isEmpty();
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
    }

    @Test
    void aSituacaoMudaNosInstantesExactos() {
        licenca.importar(emitir(1));
        var fimDaTolerancia = FIM.plus(Duration.ofHours(15 * 24));
        agora.instante = FIM;
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
        agora.instante = FIM.plusNanos(1);
        assertThat(direito.actual().situacao()).isEqualTo(TOLERANCIA);
        assertThat(direito.actual().modulos()).hasSize(4);
        agora.instante = fimDaTolerancia;
        assertThat(direito.actual().situacao()).isEqualTo(TOLERANCIA);
        agora.instante = fimDaTolerancia.plusNanos(1);
        assertThat(direito.actual()).isEqualTo(new DireitoAosModulos.Direito(LEITURA, Set.of(), OptionalInt.empty(), OptionalInt.empty(), OptionalInt.of(3)));
    }

    @Test
    void osDiasRestantesPermitemAvisarAos30Aos15Aos7ETodosOsDiasDaTolerancia() {
        licenca.importar(emitir(1));
        for (int dias : List.of(30, 15, 7, 1)) {
            agora.instante = FIM.minus(DIA.multipliedBy(dias)).minusNanos(1);
            assertThat(licenca.consultar().diasRestantes()).hasValue(dias + 1);
            agora.instante = FIM.minus(DIA.multipliedBy(dias));
            assertThat(licenca.consultar().diasRestantes()).hasValue(dias);
        }
        agora.instante = FIM;
        assertThat(licenca.consultar().diasRestantes()).hasValue(0);
        for (int dia = 0; dia < 15; dia++) {
            agora.instante = FIM.plus(DIA.multipliedBy(dia)).plusSeconds(1);
            assertThat(licenca.consultar().situacao()).isEqualTo(TOLERANCIA);
            assertThat(licenca.consultar().diasRestantes()).hasValue(15 - dia);
        }
    }

    @Test
    void depoisDeExpirarContinuaAMostrarALicencaMasSemDias() {
        licenca.importar(emitir(1));
        agora.instante = FIM.plus(DIA.multipliedBy(16));
        var info = licenca.consultar();
        assertThat(info.situacao()).isEqualTo(LEITURA);
        assertThat(info.motivo()).isEmpty();
        assertThat(info.licenca()).isPresent();
        assertThat(info.diasRestantes()).isEmpty();
    }

    @Test
    void umaLicencaExpiradaImportaSeEUmaRenovacaoRepoeTudo() {
        agora.instante = FIM.plus(DIA.multipliedBy(20));
        assertThat(licenca.importar(emitir(1)).situacao()).isEqualTo(LEITURA);
        licenca.importar(emissor.licenca(instalacao, 2, agora.instante, agora.instante.plus(DIA), c -> {}));
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
    }

    @Test
    void umaRevisaoSuperiorSubstituiPorInteiroEUmaInferiorERecusada() {
        var primeira = emitir(1);
        licenca.importar(primeira);
        licenca.importar(emitirCom(2, List.of(RH)));
        assertThat(direito.actual().modulos()).containsExactly(RH);

        recusa(() -> licenca.importar(primeira), REVISAO_INFERIOR);
        assertThat(direito.actual().modulos()).containsExactly(RH);
    }

    @Test
    void aMesmaLicencaOutraVezRepoeOFicheiroApagado() {
        var jws = emitir(3);
        licenca.importar(jws);
        ficheiros.apagar(LicencaDaInstalacao.FICHEIRO);
        assertThat(licenca.consultar().motivo()).contains(Motivo.SEM_FICHEIRO);
        licenca.importar("\n " + jws + "\r\n");
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
    }

    @Test
    void aMesmaRevisaoComOutroConteudoERecusada() {
        licenca.importar(emitir(3));
        recusa(() -> licenca.importar(emitirCom(3, List.of(RH))), REVISAO_EM_CONFLITO);
        assertThat(direito.actual().modulos()).hasSize(4);
    }

    /** A maior Revisão está na base: apagar o ficheiro não deixa voltar atrás. */
    @Test
    void apagarOFicheiroNaoPermiteVoltarAUmaRevisaoAnterior() {
        licenca.importar(emitir(5));
        ficheiros.apagar(LicencaDaInstalacao.FICHEIRO);
        recusa(() -> licenca.importar(emitir(4)), REVISAO_INFERIOR);
    }

    @Test
    void trocarOFicheiroPorUmAnteriorOuAlteradoDaLeitura() {
        var primeira = emitir(1);
        licenca.importar(primeira);
        licenca.importar(emitir(2));
        for (var conteudo : List.of(primeira, "lixo", "")) {
            ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, conteudo.getBytes(US_ASCII));
            assertThat(direito.actual().situacao()).isEqualTo(LEITURA);
            assertThat(licenca.consultar().motivo()).contains(Motivo.FICHEIRO_RECUSADO);
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aRecusaDoFicheiroFicaNosRegistosUmaVezComOCodigo(CapturedOutput registos) {
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, "lixo".getBytes(US_ASCII));
        for (int i = 0; i < 3; i++) direito.actual();
        assertThat(registos.getOut()).containsOnlyOnce("Licença guardada recusada: LICENCA_ILEGIVEL");
        licenca.importar(emitir(1));
        direito.actual();
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, "lixo".getBytes(US_ASCII));
        direito.actual();
        assertThat(registos.getOut().split("recusada: LICENCA_ILEGIVEL", -1)).hasSize(3);
    }

    @Test
    void comOutraChaveDaInstalacaoALicencaDeixaDeServirEAContagemRecomeca() {
        licenca.importar(emitir(9));
        instalacao.actual = instalacaoQualquer();
        assertThat(licenca.consultar().motivo()).contains(Motivo.FICHEIRO_RECUSADO);
        licenca.importar(emitir(1));
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
    }

    /** O ficheiro já está gravado quando o COMMIT falha: conta, e a Revisão entra na base ao verificá-lo. */
    @Test
    void seOCommitFalharARevisaoDoFicheiroERegistadaAoVerificar() {
        licenca.importar(emitir(1));
        semCommit(() -> licenca.importar(emitir(2)));
        assertThat(licenca.consultar().licenca().orElseThrow().revisao()).isEqualTo(2);

        ficheiros.apagar(LicencaDaInstalacao.FICHEIRO);
        recusa(() -> licenca.importar(emitir(1)), REVISAO_INFERIOR);
    }

    /** Verificar dentro de uma transacção que depois se desfaz não pode deixar a Revisão por registar. */
    @Test
    void verificarNumaTransaccaoDesfeitaNaoPerdeARevisao() {
        semCommit(() -> licenca.importar(emitir(2)));
        semCommit(() -> direito.actual());
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
        recusa(() -> licenca.importar(emitir(1)), REVISAO_INFERIOR);
    }

    @Test
    void consultarNaTransaccaoDaImportacaoVeALicencaNova() {
        emTransaccao(() -> {
            licenca.importar(emitir(1));
            assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
        });
    }

    /** Dois ficheiros válidos trocados à mão: o que vale é sempre o que lá está agora, comparado com a base. */
    @Test
    void reporAMaoUmaLicencaJaVerificadaMasSubstituidaNaoAFazValer() {
        var primeira = emitir(1);
        licenca.importar(primeira);
        assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
        emTransaccao(() -> licenca.importar(emitir(2)));
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, primeira.getBytes(US_ASCII));
        assertThat(direito.actual().situacao()).isEqualTo(LEITURA);
    }

    @Test
    void umaRecusaAoVerificarOFicheiroNaoEstragaATransaccaoDeQuemPergunta() {
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, "lixo".getBytes(US_ASCII));
        emTransaccao(() -> assertThat(direito.actual().situacao()).isEqualTo(LEITURA));
    }

    @Test
    void importacoesSimultaneasDeixamAMaiorRevisao() throws Exception {
        var ficheirosEmitidos = IntStream.rangeClosed(1, 8).mapToObj(this::emitir).toList();
        aoMesmoTempo(ficheirosEmitidos.stream().<Callable<Boolean>>map(f -> () -> aceite(f)).toList());
        assertThat(licenca.consultar().licenca().orElseThrow().revisao()).isEqualTo(8);
    }

    @Test
    void duasLicencasDiferentesComAMesmaRevisaoAoMesmoTempoSoUmaEAceite() throws Exception {
        for (int revisao = 1; revisao <= 5; revisao++) {
            var a = emitir(revisao);
            var b = emitirCom(revisao, List.of(RH));
            assertThat(aoMesmoTempo(List.of(() -> aceite(a), () -> aceite(b)))).containsExactlyInAnyOrder(true, false);
            assertThat(direito.actual().situacao()).isEqualTo(VALIDA);
        }
    }

    /** Quem consulta a meio de uma importação vê a anterior ou a nova, nunca Leitura. */
    @Test
    void consultarDuranteUmaImportacaoNuncaDaLeitura() throws Exception {
        licenca.importar(emitir(1));
        for (int revisao = 2; revisao <= 15; revisao++) {
            var nova = emitir(revisao);
            var consultas = new java.util.ArrayList<Callable<Boolean>>(List.of(() -> aceite(nova)));
            for (int i = 0; i < 4; i++) consultas.add(() -> IntStream.range(0, 10).allMatch(n -> direito.actual().situacao() == VALIDA));
            assertThat(aoMesmoTempo(consultas)).containsOnly(true);
        }
    }

    private boolean aceite(String ficheiro) {
        try {
            licenca.importar(ficheiro);
            return true;
        } catch (Recusa e) {
            return false;
        }
    }

    static List<Boolean> aoMesmoTempo(List<Callable<Boolean>> tarefas) throws Exception {
        var partida = new CyclicBarrier(tarefas.size());
        try (var executor = Executors.newFixedThreadPool(tarefas.size())) {
            var resultados = new java.util.ArrayList<Boolean>();
            for (var f : executor.invokeAll(tarefas.stream().<Callable<Boolean>>map(t -> () -> { partida.await(); return t.call(); }).toList()))
                resultados.add(f.get());
            return resultados;
        }
    }

    static void recusa(Runnable accao, CodigoErro codigo) {
        assertThatThrownBy(accao::run).isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(codigo));
    }
}
