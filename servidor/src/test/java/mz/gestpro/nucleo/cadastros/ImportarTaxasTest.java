package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.nucleo.EmissorDeTaxas.linha;
import static mz.gestpro.nucleo.EmissorDeTaxas.tabela;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mz.gestpro.CenarioDaApi;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Pela API, com pacotes a sério: cada teste importa o número seguinte. Nenhum muda uma taxa antes de 2029. */
@TestPropertySource(properties = "teste.contexto=importar-taxas")
@ExtendWith(OutputCaptureExtension.class)
class ImportarTaxasTest extends CenarioDaApi {
    @Autowired EmissorDeTaxas taxas;
    @Autowired DSLContext bd;
    @Autowired TaxasDeIvaNaBase naBase;
    @MockitoSpyBean Auditoria auditoria;

    private R importar(String testemunho, String ficheiro) {
        return pedir("PUT", "/taxas", testemunho, Map.of("ficheiro", ficheiro));
    }

    private R consultar() {
        return pedir("GET", "/taxas", admin, null);
    }

    private int seguinte() {
        return consultar().corpo().get("numero").asInt() + 1;
    }

    /** A tabela actual com a taxa normal que não tem fim fechada no fim de um ano, a partir de 2029, e outra desde o seguinte. */
    private List<Map<String, Object>> comMudanca() {
        var tabela = new ArrayList<Map<String, Object>>();
        for (var l : consultar().corpo().get("iva")) {
            var linha = linha(l.get("categoria").asString(), l.get("taxa").asString(), l.get("desde").asString(), l.has("ate") ? l.get("ate").asString() : null);
            if (l.get("categoria").asString().equals("NORMAL") && !l.has("ate")) {
                int ano = Math.max(2029, Integer.parseInt(l.get("desde").asString().substring(0, 4)));
                linha.put("ate", ano + "-12-31");
                tabela.add(linha("NORMAL", "0.17", ano + 1 + "-01-01", null));
            }
            tabela.add(linha);
        }
        return tabela;
    }

    private List<Object> estado() {
        return List.of(consultar().corpo(), contar("pacote_taxas"), contar("taxa_iva"), contar("registo_auditoria"));
    }

    /** O que a importação responde: as taxas em uso e, nesta base sem documentos, nenhum afectado. */
    private JsonNode importada() {
        return ((ObjectNode) consultar().corpo()).put("documentosAfectados", 0);
    }

    private int contar(String tabela) {
        return bd.fetchCount(org.jooq.impl.DSL.table(tabela));
    }

    @Test
    void qualquerSessaoConsultaOPacote() {
        assertThat(pedir("GET", "/taxas", null, null).codigo()).isEqualTo(SESSAO_INVALIDA);
        var operador = entrarComo("OPERADOR");
        var lidas = pedir("GET", "/taxas", operador, null);
        assertThat(lidas.estado()).isEqualTo(200);
        assertThat(lidas.corpo().propertyNames()).containsExactlyInAnyOrder("numero", "emitidoEm", "iva");
    }

    @Test
    void importaRegistaNaAuditoriaERepetirNaoAlteraNada(CapturedOutput registos) {
        var numero = seguinte();
        var ficheiro = taxas.pacote(numero, comMudanca());
        var r = importar(admin, "\n " + ficheiro + "\r\n");
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo()).isEqualTo(importada());
        assertThat(r.texto("emitidoEm")).isEqualTo("2027-01-10T08:00:00Z");
        assertThat(r.corpo().get("iva").toString()).contains("\"ate\":\"", "{\"categoria\":\"NORMAL\",\"taxa\":\"0.17\",\"desde\":\"");
        var auditado = bd.fetch("SELECT operacao || ' ' || antes::text || ' ' || depois::text || ' ' || (SELECT nome_utilizador FROM utilizador WHERE id = autor) FROM registo_auditoria "
            + "WHERE entidade = 'pacote_taxas' AND entidade_id = '" + numero + "'").getValues(0, String.class);
        assertThat(auditado).containsExactly("IMPORTAR {\"numero\": " + (numero - 1) + "} {\"numero\": " + numero + ", \"documentosAfectados\": 0} admin");

        var antes = estado();
        assertThat(importar(admin, ficheiro).corpo()).isEqualTo(r.corpo());
        assertThat(estado()).isEqualTo(antes);
        assertThat(registos.getAll()).doesNotContain(ficheiro.split("\\.")[1].substring(0, 40));
    }

    /** Como a renovação automática as há-de importar: sem ninguém a pedir. */
    @Test
    void semAutorFicaRegistadaComoDoProprioServidor() {
        int numero = seguinte();
        naBase.importar(taxas.pacote(numero, comMudanca()), null);
        assertThat(bd.fetchValue("SELECT aplicado_por FROM pacote_taxas WHERE numero = " + numero)).isNull();
        var facto = pedir("GET", "/auditoria?entidade=pacote_taxas&entidadeId=" + numero, admin, null).corpo().get("itens").get(0);
        assertThat(facto.get("operacao").asString()).isEqualTo("IMPORTAR");
        assertThat(facto.has("autor")).isFalse();
    }

    @Test
    void exigeAPermissaoEUmFicheiro() {
        var ficheiro = taxas.pacote(seguinte(), List.of());
        for (var papel : List.of("OPERADOR", "LEITURA", "GESTOR")) assertThat(importar(entrarComo(papel), ficheiro).codigo()).as(papel).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("PUT", "/taxas", null, Map.of("ficheiro", ficheiro)).codigo()).isEqualTo(SESSAO_INVALIDA);
        recusaOCampo("PUT", "/taxas", com(Map.of(), "ficheiro", null), "ficheiro");
        recusaOCampo("PUT", "/taxas", Map.of("ficheiro", "a".repeat(20_001)), "ficheiro");
        assertThat(importar(admin, ficheiro).codigo()).isEqualTo(TAXAS_ILEGIVEIS);
        assertThat(importar(admin, emissor.assinar(EmissorDeTaxas.TIPO, EmissorDeTaxas.conteudo(seguinte(), tabela(null)))).codigo()).as("a chave das licenças").isEqualTo(ASSINATURA_INVALIDA);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", taxas.assinar("gestpro-licenca+jws", Map.of()))).codigo()).as("a chave das taxas").isEqualTo(ASSINATURA_INVALIDA);
    }

    /** O registo de auditoria é a última coisa que se grava: tudo o resto já lá está quando falha. */
    @Test
    void umaFalhaAMeioNaoMudaNada() {
        var numero = seguinte();
        var ficheiro = taxas.pacote(numero, comMudanca());
        var antes = estado();
        // O próprio espião, e não o proxy das transacções que o envolve.
        Auditoria espiao = AopTestUtils.getUltimateTargetObject(auditoria);
        doThrow(new IllegalStateException("avaria")).when(espiao).registar(eq("pacote_taxas"), any(), any(), any(), any(), any());
        assertThat(importar(admin, ficheiro).codigo()).isEqualTo(ERRO_INTERNO);
        assertThat(estado()).isEqualTo(antes);
        reset(espiao);
        assertThat(importar(admin, ficheiro).estado()).isEqualTo(200);
    }

    @Test
    void oMesmoPacoteVariasVezesAoMesmoTempoEntraUmaSoVez() throws Exception {
        var ficheiro = taxas.pacote(seguinte(), comMudanca());
        int pacotes = contar("pacote_taxas"), auditados = contar("registo_auditoria");
        assertThat(aoMesmoTempo(8, i -> importar(admin, ficheiro))).allSatisfy(r -> assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200));
        assertThat(List.of(contar("pacote_taxas"), contar("registo_auditoria"))).containsExactly(pacotes + 1, auditados + 1);
    }

    @Test
    void doisPacotesDiferentesAoMesmoTempoDaoOMesmoQueUmDepoisDoOutro() throws Exception {
        for (int vez = 0; vez < 5; vez++) {
            var numero = seguinte();
            var tabela = comMudanca();
            // O mesmo número com outra data: um entra, o outro está em conflito.
            var outro = taxas.assinar(EmissorDeTaxas.TIPO, com(EmissorDeTaxas.conteudo(numero, tabela), "emitidoEm", "2027-01-11T08:00:00Z"));
            var iguais = List.of(taxas.pacote(numero, tabela), outro);
            assertThat(aoMesmoTempo(2, i -> importar(admin, iguais.get(i)))).extracting(R::codigo).containsExactlyInAnyOrder(null, PACOTE_EM_CONFLITO);

            var seguidos = List.of(taxas.pacote(numero + 1, comMudanca()), taxas.pacote(numero + 2, comMudanca()));
            var r = aoMesmoTempo(2, i -> importar(admin, seguidos.get(i)));
            assertThat(r.get(1).codigo()).isNull();
            assertThat(r.get(0).codigo()).isIn(null, PACOTE_ANTERIOR);
            assertThat(r.get(1).corpo()).isEqualTo(importada());
        }
    }

    /** Sem licença válida importa-se na mesma, e a Instalação continua em Leitura. */
    @Test
    void importaSeEmLeitura() {
        relogio.agora = INICIO.plus(Duration.ofDays(216));
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(pedir("POST", "/produtos", admin, ProdutosTest.produto()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(importar(admin, taxas.pacote(seguinte(), comMudanca())).estado()).isEqualTo(200);
    }
}
