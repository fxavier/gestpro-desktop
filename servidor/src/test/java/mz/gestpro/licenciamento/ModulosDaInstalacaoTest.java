package mz.gestpro.licenciamento;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.contratos.Modulo.*;
import static mz.gestpro.licenciamento.EstadoDoModulo.*;
import static mz.gestpro.licenciamento.LicencaDaInstalacaoTest.recusa;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.licenciamento.ModulosDaInstalacao.ModuloDaInstalacao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ModulosDaInstalacaoTest extends CenarioDeLicenciamento {
    static final List<Modulo> TODOS = java.util.Arrays.stream(Modulo.values()).filter(m -> m != NUCLEO).toList();

    /** Religa tudo pelo próprio serviço, pela ordem das dependências. */
    @AfterEach
    void religar() {
        instalacaoNova(); // repõe também o último instante visto, com um desbloqueio
        licenca.importar(emitirCom(1, TODOS));
        TODOS.forEach(modulos::ligar);
        assertThat(estados().values()).containsOnly(ACTIVO);
    }

    @Test
    void semLicencaSoONucleoEstaActivoELicenciado() {
        assertThat(modulos.listar()).extracting(ModuloDaInstalacao::codigo).containsExactly(Modulo.values());
        assertThat(modulos.listar()).filteredOn(m -> m.estado() == ACTIVO).extracting(ModuloDaInstalacao::codigo).containsExactly(NUCLEO);
        assertThat(modulos.listar()).filteredOn(ModuloDaInstalacao::licenciado).extracting(ModuloDaInstalacao::codigo).containsExactly(NUCLEO);
    }

    @Test
    void osModulosMudamComALicencaSemReiniciar() {
        licenca.importar(emitirCom(1, List.of(FATURACAO)));
        assertThat(estados()).containsEntry(FATURACAO, ACTIVO).containsEntry(RH, INDISPONIVEL);
        licenca.importar(emitirCom(2, List.of(RH)));
        assertThat(estados()).containsEntry(FATURACAO, INDISPONIVEL).containsEntry(RH, ACTIVO);
    }

    @Test
    void umModuloLicenciadoSemAsDependenciasFicaInactivoMasLicenciado() {
        licenca.importar(emitirCom(1, List.of(COMPRAS)));
        assertThat(modulos.listar()).contains(new ModuloDaInstalacao(COMPRAS, INDISPONIVEL, true), new ModuloDaInstalacao(INVENTARIO, INDISPONIVEL, false));
    }

    @Test
    void depoisDaToleranciaOQueFoiUsadoFicaEmLeituraComAsSuasDependencias() {
        licenca.importar(emitirCom(1, TODOS));
        usados.add(VENDAS_POS);
        agora.instante = FIM.plus(DIA.multipliedBy(16));
        assertThat(estados()).containsEntry(NUCLEO, ACTIVO).containsEntry(VENDAS_POS, LEITURA).containsEntry(CAIXA, LEITURA)
            .containsEntry(FATURACAO, LEITURA).containsEntry(INVENTARIO, LEITURA).containsEntry(RH, INDISPONIVEL).containsEntry(ATIVOS, INDISPONIVEL);
    }

    @Test
    void desligarELigar() {
        licenca.importar(emitirCom(1, TODOS));
        modulos.desligar(RH, AUTOR);
        modulos.desligar(RH, AUTOR);
        assertThat(estados()).containsEntry(RH, DESLIGADO);
        assertThat(modulos.listar()).contains(new ModuloDaInstalacao(RH, DESLIGADO, true));
        modulos.ligar(RH);
        modulos.ligar(RH);
        assertThat(estados()).containsEntry(RH, ACTIVO);
    }

    @Test
    void naoSeDesligaUmModuloDeQueOutroActivoPrecisa() {
        licenca.importar(emitirCom(1, List.of(INVENTARIO, COMPRAS)));
        recusa(() -> modulos.desligar(INVENTARIO, AUTOR), MODULO_COM_DEPENDENTES);
        assertThat(estados()).containsEntry(INVENTARIO, ACTIVO);
        modulos.desligar(COMPRAS, AUTOR);
        modulos.desligar(INVENTARIO, AUTOR);
        assertThat(estados()).containsEntry(INVENTARIO, DESLIGADO);
        recusa(() -> modulos.ligar(COMPRAS), MODULO_DEPENDENCIA_INACTIVA);
        assertThat(estados()).containsEntry(COMPRAS, DESLIGADO);
    }

    @Test
    void exigirActivoRecusaComOCodigoDeCadaEstado() {
        licenca.importar(emitirCom(1, List.of(FATURACAO, CAIXA)));
        modulos.desligar(CAIXA, AUTOR);
        usados.add(RH);
        for (var m : List.of(NUCLEO, FATURACAO)) modulos.exigirActivo(m);
        recusa(() -> modulos.exigirActivo(CAIXA), MODULO_DESLIGADO);
        recusa(() -> modulos.exigirActivo(RH), MODULO_EM_LEITURA);
        recusa(() -> modulos.exigirActivo(TICKETS), MODULO_INDISPONIVEL);
    }

    @Test
    void oNucleoNaoSeDesliga() {
        recusa(() -> modulos.desligar(NUCLEO, AUTOR), NUCLEO_NAO_SE_DESLIGA);
        modulos.ligar(NUCLEO);
        assertThat(estados()).containsEntry(NUCLEO, ACTIVO);
    }

    @Test
    void ligarUmModuloForaDaLicencaERecusado() {
        licenca.importar(emitirCom(1, List.of(FATURACAO)));
        recusa(() -> modulos.ligar(RH), MODULO_SEM_DIREITO);
    }

    /** Desligar o Inventário e ligar Compras ao mesmo tempo: nunca passam os dois. */
    @Test
    void ligarEDesligarEmSimultaneoNuncaDeixaUmActivoSemDependencia() throws Exception {
        licenca.importar(emitirCom(1, List.of(INVENTARIO, COMPRAS)));
        for (int i = 0; i < 20; i++) {
            modulos.ligar(INVENTARIO);
            modulos.desligar(COMPRAS, AUTOR);
            var resultados = LicencaDaInstalacaoTest.aoMesmoTempo(List.of(() -> aceite(() -> modulos.desligar(INVENTARIO, AUTOR)), () -> aceite(() -> modulos.ligar(COMPRAS))));
            assertThat(resultados).containsExactlyInAnyOrder(true, false);
        }
    }

    private static boolean aceite(Runnable accao) {
        try {
            accao.run();
            return true;
        } catch (mz.gestpro.contratos.Recusa e) {
            return false;
        }
    }

    private Map<Modulo, EstadoDoModulo> estados() {
        return modulos.estados();
    }
}
