package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.INSTALACAO_EM_LEITURA;
import static mz.gestpro.contratos.CodigoErro.LIMITE_DE_ARMAZENS;
import static mz.gestpro.contratos.CodigoErro.LIMITE_DE_POSTOS;
import static mz.gestpro.contratos.CodigoErro.LIMITE_DE_UTILIZADORES;
import static mz.gestpro.contratos.CodigoErro.MODULO_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.PERIODO_PROVISORIO_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.PERIODO_PROVISORIO_JA_USADO;
import static mz.gestpro.contratos.CodigoErro.RELOGIO_RECUADO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.zip.ZipInputStream;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.licenciamento.Emissor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O Período provisório (ADR 0002), sempre pelo caminho verdadeiro: uma cópia feita pela API, reposta pela ferramenta noutra
 * pasta de dados, com outra chave de Instalação.
 */
@ExtendWith(OutputCaptureExtension.class)
class PeriodoProvisorioTest extends CenarioDeCopias {
    private static final String CAMINHO = "/licenca/periodo-provisorio";
    private static final Duration DIA = Duration.ofDays(1);
    /** A Licença do cenário vale 200 dias. */
    private static final Instant FIM_DA_TOLERANCIA = INICIO.plus(DIA.multipliedBy(215));

    private IdentidadeDaInstalacao antiga;
    private Path copia;
    /** O de recuperação, que abre a cópia. */
    private String codigo;
    private int novas;

    @BeforeEach
    void umaCopiaDoComputadorAntigo() {
        antiga = instalacao;
        codigo = codigoDeRecuperacao();
        activarCopias();
        emitir(2);
        copia = copia();
    }

    /** Com a cópia reposta e o servidor a correr. As séries ficam por decidir. */
    private void mudarDeComputador() {
        computadorNovo();
        repor(copia);
        assertThat(instalacao.id()).isNotEqualTo(antiga.id());
    }

    private void repor(Path qual) {
        var r = ferramentaRepor(qual);
        assertThat(r.codigo()).as(r.texto()).isZero();
        voltar();
    }

    private void voltar() {
        arrancar();
        admin = entrar("admin");
    }

    private Saida ferramentaRepor(Path qual, String... opcoes) {
        parar();
        return semParar(qual, opcoes);
    }

    private Saida semParar(Path qual, String... opcoes) {
        var argumentos = new java.util.ArrayList<>(List.of("repor", qual.toString()));
        argumentos.addAll(List.of(opcoes));
        return ferramenta(codigo + "\n", argumentos.toArray(String[]::new));
    }

    /** A cópia seguinte do computador antigo, já com esta Revisão. */
    private Path copiaComRevisao(int revisao) {
        var ficheiro = emissor.licenca(antiga, revisao, relogio.agora, INICIO.plus(DIA.multipliedBy(200)), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
        return copia();
    }

    private Path anterior() {
        return Path.of(dados, "licenca", "anterior.lic");
    }

    private void prontoAIniciar() {
        mudarDeComputador();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }

    private R iniciar() {
        return pedir("POST", CAMINHO, admin, null);
    }

    private Instant iniciado() {
        var r = iniciar();
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return ate(r);
    }

    private static Instant ate(R r) {
        return Instant.parse(r.corpo().get("periodoProvisorio").get("ate").asString());
    }

    /** Entra de novo, porque mexer no relógio acaba com as sessões. */
    private R licenca() {
        admin = entrar("admin");
        var r = pedir("GET", "/licenca", admin, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r;
    }

    private String situacaoDaLicenca() {
        return licenca().texto("situacao");
    }

    private void passar(Duration tempo) {
        relogio.agora = relogio.agora.plus(tempo);
        admin = entrar("admin");
    }

    private void importarADestaInstalacao() {
        var ficheiro = emissor.licenca(instalacao, ++novas, relogio.agora, relogio.agora.plus(DIA.multipliedBy(100)), this::alterarLicenca);
        var r = pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.texto("situacao")).isEqualTo("VALIDA");
    }

    @Test
    void daReposicaoALicencaNova() {
        mudarDeComputador();
        var l = licenca();
        assertThat(l.texto("situacao")).isEqualTo("LEITURA");
        assertThat(l.texto("motivo")).isEqualTo("SEM_FICHEIRO");
        assertThat(l.corpo().get("periodoProvisorio").get("porIniciar").asBoolean()).isTrue();
        assertThat(ate(l)).isEqualTo(relogio.agora.plus(DIA.multipliedBy(7)));
        assertThat(pedir("GET", "/empresa", admin, null).texto("nome")).as("o titular é o mesmo").isEqualTo("Exemplo, Lda.");
        assertThat(emitir(fatura()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(iniciar().codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(contar("periodo_provisorio")).isZero();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(situacaoDaLicenca()).as("decidir não chega").isEqualTo("LEITURA");

        var inicio = relogio.agora;
        var r = iniciar();
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        assertThat(r.corpo()).isEqualTo(licenca().corpo());
        assertThat(r.texto("situacao")).isEqualTo("PROVISORIA");
        assertThat(r.corpo().has("motivo")).isFalse();
        assertThat(r.texto("cliente")).isEqualTo("Exemplo, Lda.");
        assertThat(r.corpo().get("diasRestantes").asInt()).isEqualTo(7);
        assertThat(r.corpo().get("periodoProvisorio").get("porIniciar").asBoolean()).isFalse();
        assertThat(ate(r)).isEqualTo(inicio.plus(DIA.multipliedBy(7)));
        assertThat(pedir("GET", "/modulos", admin, null).corpo().valueStream().filter(m -> m.get("licenciado").asBoolean()).map(m -> m.get("codigo").asString()))
            .containsExactlyInAnyOrder("NUCLEO", "FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS");
        var auditado = naBase(b -> b.fetchOne("SELECT depois::text, autor = (SELECT id FROM utilizador WHERE nome_utilizador = 'admin') FROM registo_auditoria WHERE entidade = 'periodo_provisorio' AND operacao = 'INICIAR'"));
        assertThat(auditado.get(0, String.class)).contains(ate(r).toString());
        assertThat(auditado.get(1, Boolean.class)).isTrue();
        assertThatThrownBy(() -> naBase(b -> b.execute("DELETE FROM periodo_provisorio"))).isInstanceOf(org.jooq.exception.DataAccessException.class);

        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        assertThat(pedir("POST", CAMINHO, entrarComo("OPERADOR"), null).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(iniciar().codigo()).as("uma só vez").isEqualTo(PERIODO_PROVISORIO_JA_USADO);

        parar();
        arrancar();
        relogio.agora = inicio.plus(DIA.multipliedBy(7));
        admin = entrar("admin");
        assertThat(situacaoDaLicenca()).as("o último instante ainda conta").isEqualTo("PROVISORIA");
        assertThat(numero(fatura())).endsWith("/000002");
        relogio.agora = relogio.agora.plusSeconds(1);
        l = licenca();
        assertThat(l.texto("situacao")).isEqualTo("LEITURA");
        assertThat(l.corpo().has("diasRestantes")).isFalse();
        assertThat(l.corpo().get("periodoProvisorio").get("porIniciar").asBoolean()).isFalse();
        assertThat(ate(l)).isEqualTo(inicio.plus(DIA.multipliedBy(7)));
        assertThat(emitir(fatura()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_JA_USADO);

        importarADestaInstalacao();
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        assertThat(numero(fatura())).endsWith("/000003");
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
        assertThat(integridade().get("falhas")).isEmpty();
    }

    @Test
    void importarALicencaDestaInstalacaoTerminaOENaoVoltaSeOFicheiroSePerder() throws Exception {
        prontoAIniciar();
        iniciado();
        importarADestaInstalacao();
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        Files.delete(Path.of(dados, "licenca", "licenca.lic"));
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
    }

    @Test
    void atrasarORelogioNaoAlongaEContinuaAImpedirAEmissao() {
        prontoAIniciar();
        var inicio = relogio.agora;
        var fim = iniciado();
        relogio.agora = inicio.minus(DIA.multipliedBy(3));
        admin = entrar("admin");
        var l = licenca();
        assertThat(l.texto("situacao")).isEqualTo("PROVISORIA");
        assertThat(l.corpo().get("relogioRecuado").asBoolean()).isTrue();
        assertThat(l.corpo().get("diasRestantes").asInt()).isEqualTo(7);
        assertThat(ate(l)).isEqualTo(fim);
        assertThat(emitir(fatura()).codigo()).isEqualTo(RELOGIO_RECUADO);

        relogio.agora = inicio.plus(DIA.multipliedBy(5));
        admin = entrar("admin");
        assertThat(licenca().corpo().get("diasRestantes").asInt()).isEqualTo(2);
        relogio.agora = inicio;
        assertThat(licenca().corpo().get("diasRestantes").asInt()).as("os dias gastos não voltam").isEqualTo(2);
        relogio.agora = fim.plusSeconds(61);
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
        relogio.agora = inicio.plus(DIA);
        assertThat(situacaoDaLicenca()).as("nem o período acabado").isEqualTo("LEITURA");
    }

    @Test
    void contaDesdeOUltimoInstanteVistoMesmoIniciadoComORelogioAtrasado() {
        prontoAIniciar();
        passar(DIA.multipliedBy(2));
        var visto = relogio.agora;
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
        relogio.agora = visto.minus(DIA);
        assertThat(iniciado()).isEqualTo(visto.plus(DIA.multipliedBy(7)));
        assertThat(emitir(fatura()).codigo()).isEqualTo(RELOGIO_RECUADO);
        relogio.agora = visto;
        numero(fatura());
    }

    /** O início fica visto logo, sem esperar pelo minuto: recuar segundos não o pode pôr no futuro. */
    @Test
    void recuarUnsSegundosLogoAseguirNaoOInterrompe() {
        prontoAIniciar();
        passar(Duration.ofMinutes(2));
        licenca(); // gravou-se agora: a seguir só daqui a um minuto
        relogio.agora = relogio.agora.plusSeconds(30);
        iniciado();
        relogio.agora = relogio.agora.minusSeconds(20);
        assertThat(situacaoDaLicenca()).isEqualTo("PROVISORIA");
    }

    /** Só um ficheiro nosso faz recuar o último instante visto. Sem isto, um início num futuro errado dava meses. */
    @Test
    void umDesbloqueioParaAntesDoInicioNaoOAlonga() {
        prontoAIniciar();
        passar(DIA.multipliedBy(90)); // o relógio estava errado
        iniciado();
        relogio.agora = relogio.agora.minus(DIA.multipliedBy(90));
        assertThat(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, relogio.agora))).estado()).isEqualTo(204);
        admin = entrar("admin");
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_JA_USADO);
    }

    @Test
    void nuncaPassaDoFimDaToleranciaDaLicenca() {
        prontoAIniciar();
        relogio.agora = FIM_DA_TOLERANCIA.minus(DIA.multipliedBy(2));
        admin = entrar("admin");
        assertThat(iniciado()).isEqualTo(FIM_DA_TOLERANCIA);
        assertThat(licenca().corpo().get("diasRestantes").asInt()).isEqualTo(2);
        numero(fatura());
        relogio.agora = FIM_DA_TOLERANCIA;
        assertThat(situacaoDaLicenca()).isEqualTo("PROVISORIA");
        relogio.agora = FIM_DA_TOLERANCIA.plusSeconds(1);
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
    }

    @Test
    void umaLicencaForaDaToleranciaNaoODaNemComORelogioAtrasado() {
        prontoAIniciar();
        relogio.agora = FIM_DA_TOLERANCIA.plusSeconds(1);
        admin = entrar("admin");
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
        relogio.agora = INICIO.plus(DIA);
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
        assertThat(contar("periodo_provisorio")).isZero();
    }

    @Test
    void umaLicencaMexidaOuQueABaseNaoConheceNaoODa() throws Exception {
        prontoAIniciar();
        var ficheiro = Path.of(dados, "licenca", "anterior.lic");
        var boa = Files.readString(ficheiro);
        var partes = boa.split("\\.");
        var outroConteudo = emissor.licenca(antiga, 1, INICIO, INICIO.plus(DIA.multipliedBy(3000)), c -> {});
        Consumer<Map<String, Object>> nada = c -> {};
        var recusadas = Map.of(
            "vazia", "",
            "conteúdo trocado com a assinatura da boa", partes[0] + "." + outroConteudo.split("\\.")[1] + "." + partes[2],
            "sem assinatura", partes[0] + "." + partes[1] + ".",
            "assinada por outra chave", new Emissor().licenca(antiga, 1, INICIO, INICIO.plus(DIA.multipliedBy(200)), nada),
            "nossa, mas outra com a mesma Revisão", outroConteudo,
            "nossa, de uma Instalação que esta base não conhece", emissor.licenca(outraInstalacao(), 1, INICIO, INICIO.plus(DIA.multipliedBy(200)), nada));
        recusadas.forEach((caso, texto) -> {
            escrever(ficheiro, texto.getBytes(StandardCharsets.UTF_8));
            assertThat(licenca().corpo().has("periodoProvisorio")).as(caso).isFalse();
            assertThat(iniciar().codigo()).as(caso).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
        });
        assertThat(contar("periodo_provisorio")).isZero();

        escrever(ficheiro, boa.getBytes(StandardCharsets.UTF_8));
        iniciado();
        escrever(ficheiro, outroConteudo.getBytes(StandardCharsets.UTF_8));
        assertThat(situacaoDaLicenca()).as("trocada a meio").isEqualTo("LEITURA");
        assertThat(emitir(fatura()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
    }

    private static IdentidadeDaInstalacao outraInstalacao() {
        return new IdentidadeDaInstalacao() {
            @Override
            public String id() {
                return "GP-7F3K-92QX";
            }

            @Override
            public byte[] chavePublica() {
                return new byte[44];
            }
        };
    }

    /** Perder a chave também deixa a Licença a ser de outra Instalação, mas aí não houve reposição nenhuma. */
    @Test
    void semReposicaoNaoSePodeIniciar() throws Exception {
        assertThat(iniciar().codigo()).as("com a Licença própria em vigor").isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
        parar();
        Files.delete(Path.of(dados, "chave-instalacao.pem"));
        arrancar();
        admin = entrar("admin");
        assertThat(instalacao.id()).isNotEqualTo(antiga.id());
        assertThat(licenca().texto("motivo")).isEqualTo("FICHEIRO_RECUSADO");
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
    }

    /** Os PDF vêm de uma cópia de depois da renovação, e a base reposta, de antes dela, ainda não conhece essa Licença. */
    @Test
    void noMesmoComputadorALicencaRenovadaTambemEDestaInstalacao() {
        var segunda = copiaComRevisao(2);
        assertThat(ferramentaRepor(copia).codigo()).isZero();
        assertThat(semParar(segunda, "--so-documentos")).isEqualTo(new Saida(0, ""));
        assertThat(anterior()).doesNotExist();
        voltar();
        assertThat(situacaoDaLicenca()).isEqualTo("VALIDA");
    }

    @Test
    void reporNoMesmoComputadorNaoDaPeriodo() {
        var r = ferramentaRepor(copia);
        assertThat(r.codigo()).isZero();
        assertThat(r.texto()).as("nada se promete").doesNotContain("Período provisório");
        assertThat(anterior()).as("a desta Instalação não é de outra").doesNotExist();
        assertThat(semParar(copia, "--so-documentos")).isEqualTo(new Saida(0, ""));
        voltar();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(situacaoDaLicenca()).isEqualTo("VALIDA");
        assertThat(licenca().corpo().has("periodoProvisorio")).isFalse();
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
    }

    @Test
    void deVariosPedidosAoMesmoTempoSoUmInicia() throws Exception {
        prontoAIniciar();
        var respostas = aoMesmoTempo(8, i -> iniciar());
        assertThat(respostas).filteredOn(r -> r.estado() == 201).hasSize(1);
        assertThat(respostas).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(PERIODO_PROVISORIO_JA_USADO);
        assertThat(contar("periodo_provisorio")).isEqualTo(1);
    }

    @Test
    void iniciarEImportarAoMesmoTempoAcabaSempreNaLicencaNova() throws Exception {
        prontoAIniciar();
        var ficheiro = emissor.licenca(instalacao, 1, relogio.agora, relogio.agora.plus(DIA.multipliedBy(100)), this::alterarLicenca);
        var respostas = aoMesmoTempo(6, i -> i % 2 == 0 ? pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)) : iniciar());
        for (int i = 0; i < 6; i++)
            if (i % 2 == 0) assertThat(respostas.get(i).estado()).as("%s", respostas.get(i).corpo()).isEqualTo(200);
            else if (respostas.get(i).estado() != 201) assertThat(respostas.get(i).codigo()).isIn(PERIODO_PROVISORIO_INDISPONIVEL, PERIODO_PROVISORIO_JA_USADO);
        assertThat(situacaoDaLicenca()).isEqualTo("VALIDA");
        assertThat(contar("periodo_provisorio")).isLessThanOrEqualTo(1);
    }

    /** Uma Revisão com limites e sem o POS; a edição diz outra coisa, e ninguém a lê. */
    @Test
    void valemOsModulosEOsLimitesDaLicencaAnterior() {
        var limitada = emissor.licenca(antiga, 2, relogio.agora, INICIO.plus(DIA.multipliedBy(200)), c -> {
            c.put("edicao", "COMPLETA");
            c.put("modulos", List.of("FATURACAO", "INVENTARIO", "CAIXA"));
            c.put("limites", Map.of("utilizadores", 2, "postos", 3, "armazens", 1));
        });
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", limitada)).estado()).isEqualTo(200);
        copia = copia();
        prontoAIniciar();
        assertThat(emparelharOutro().codigo()).as("em Leitura, um Posto").isEqualTo(LIMITE_DE_POSTOS);
        var r = iniciar();
        assertThat(r.corpo().get("revisao").asInt()).isEqualTo(2);
        assertThat(r.corpo().get("limites").toString()).isEqualTo("{\"utilizadores\":2,\"postos\":3,\"armazens\":1}");

        assertThat(emparelharOutro().estado()).isEqualTo(201);
        assertThat(emparelharOutro().estado()).isEqualTo(201);
        assertThat(emparelharOutro().codigo()).isEqualTo(LIMITE_DE_POSTOS);
        assertThat(utilizador().estado()).isEqualTo(201);
        assertThat(utilizador().codigo()).isEqualTo(LIMITE_DE_UTILIZADORES);
        assertThat(armazem().estado()).isEqualTo(201);
        assertThat(armazem().codigo()).isEqualTo(LIMITE_DE_ARMAZENS);
        assertThat(licenca().corpo().get("excedida").asBoolean()).isFalse();

        var terminal = pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T1", "nome", "Balcão"));
        assertThat(terminal.estado()).as("%s", terminal.corpo()).isEqualTo(201);
        assertThat(pedir("PUT", "/terminais-pos/" + terminal.texto("id") + "/posto", admin, Map.of("posto", postoDe(admin))).estado()).isEqualTo(204);
        var caixa = pedir("POST", "/caixa/sessoes", admin, Map.of("id", UUID.randomUUID(), "terminal", terminal.texto("id"), "fundoInicial", "100"));
        assertThat(caixa.estado()).as("%s", caixa.corpo()).isEqualTo(201);
        assertThat(pedir("GET", "/pos/vendas", admin, null).codigo()).isEqualTo(MODULO_INDISPONIVEL);
    }

    private R emparelharOutro() {
        return pedirDe(PostosDeTeste.novoSegredo(), "POST", "/postos", null, Map.of("codigo", codigoDeEmparelhamento(admin), "nome", "Balcão " + unico()));
    }

    private R utilizador() {
        return pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", "u" + unico(), "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR")));
    }

    private R armazem() {
        return pedir("POST", "/armazens", admin, Map.of("codigo", "A" + unico(), "nome", "Loja"));
    }

    /** O que o período gastou está na base: uma cópia feita depois dele leva-o consigo. */
    @Test
    void umaCopiaFeitaDuranteOPeriodoNaoODaOutraVez() {
        prontoAIniciar();
        var fim = iniciado();
        parar();
        destino = pasta.resolve("destino-novo");
        arrancar();
        activarCopias();
        var depois = copia();
        repor(depois);
        assertThat(situacaoDaLicenca()).as("continua o mesmo").isEqualTo("PROVISORIA");
        assertThat(ate(licenca())).isEqualTo(fim);
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_JA_USADO);
    }

    @Test
    void soOsDocumentosDeOutraCopiaNaoTocamNaLicencaDeUmPeriodoADecorrer() throws Exception {
        var segunda = copiaComRevisao(2);
        computadorNovo();
        repor(segunda);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        iniciado();
        var certa = Files.readString(anterior());

        var r = semParar(copia, "--so-documentos");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(r.texto()).contains("A Licença desta cópia não é a última que esta base conhece do computador anterior").contains("ficou a que havia");
        assertThat(Files.readString(anterior())).isEqualTo(certa);
        assertThat(situacaoDaLicenca()).isEqualTo("PROVISORIA");
        numero(fatura());

        // Sem nenhuma, a errada continua a não servir, e isso não é um sucesso.
        Files.delete(anterior());
        r = semParar(copia, "--so-documentos");
        assertThat(r.codigo()).as(r.texto()).isEqualTo(9);
        assertThat(r.texto()).contains("Falta a Licença do computador anterior");
        assertThat(anterior()).doesNotExist();
        assertThat(semParar(segunda, "--so-documentos").codigo()).isZero();
        assertThat(Files.readString(anterior())).isEqualTo(certa);
        assertThat(situacaoDaLicenca()).isEqualTo("PROVISORIA");
    }

    @Test
    void seALicencaNaoSeGravarDizSeERepeteSeSoParaEla() throws Exception {
        computadorNovo();
        var pastaDaLicenca = Path.of(dados, "licenca");
        Files.deleteIfExists(pastaDaLicenca);
        Files.writeString(pastaDaLicenca, "um ficheiro no lugar da pasta");
        var r = ferramentaRepor(copia);
        assertThat(r.codigo()).as(r.texto()).isEqualTo(9);
        assertThat(r.texto()).contains("está reposta", "Falta a Licença do computador anterior", "--so-documentos").doesNotContain("por iniciar");
        assertThat(contar("fatura")).as("a base ficou reposta").isEqualTo(2);
        r = semParar(copia, "--so-documentos");
        assertThat(r.codigo()).as(r.texto()).isEqualTo(9);
        assertThat(r.texto()).contains("Falta a Licença do computador anterior");

        Files.delete(pastaDaLicenca);
        r = semParar(copia, "--so-documentos");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(r.texto()).contains("por iniciar");
        voltar();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        iniciado();
        numero(fatura());
    }

    @Test
    void reporDepoisUmaCopiaComRevisaoMaisRecenteTrocaALicenca() {
        var segunda = copiaComRevisao(2);
        mudarDeComputador();
        passar(Duration.ofMinutes(1)); // cada salvaguarda tem a sua data
        repor(segunda);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        iniciado();
        assertThat(licenca().corpo().get("revisao").asInt()).isEqualTo(2);
    }

    /** Do primeiro para o segundo, que teve Licença sua, e para o terceiro: vale a do segundo. */
    @Test
    void aoTerceiroComputadorValeALicencaDoSegundo() throws Exception {
        prontoAIniciar();
        importarADestaInstalacao();
        var segundo = instalacao.id();
        parar();
        destino = pasta.resolve("destino-novo");
        voltar();
        activarCopias();
        var doSegundo = copia();
        apagarAsOutrasBases(); // no fim só se apagam as do último computador
        computadorNovo();
        repor(doSegundo);
        var certa = Files.readString(anterior());
        assertThat(semParar(copia, "--so-documentos").texto()).contains("ficou a que havia");
        assertThat(Files.readString(anterior())).isEqualTo(certa);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        iniciado();
        String doPeriodo = naBase(b -> b.fetchOne("SELECT instalacao_anterior FROM periodo_provisorio").get(0, String.class));
        assertThat(doPeriodo).isEqualTo(segundo);
    }

    @Test
    void oDiagnosticoEOsRegistosDizemPorqueNaoHaPeriodo(CapturedOutput registos) throws Exception {
        prontoAIniciar();
        assertThat(diagnosticoDaLicenca().get("periodoProvisorio").get("porIniciar").asBoolean()).isTrue();
        var fim = iniciado();
        assertThat(diagnosticoDaLicenca().get("situacao").asString()).isEqualTo("PROVISORIA");
        assertThat(Instant.parse(diagnosticoDaLicenca().get("periodoProvisorio").get("ate").asString())).isEqualTo(fim);

        var boa = ler(anterior());
        var outra = emissor.licenca(antiga, 1, INICIO, INICIO.plus(DIA.multipliedBy(3000)), c -> {});
        escrever(anterior(), outra.getBytes(StandardCharsets.UTF_8));
        licenca();
        licenca();
        assertThat(registos.getOut()).containsOnlyOnce("não dá Período provisório: REVISAO_EM_CONFLITO").doesNotContain(outra, "Exemplo, Lda.");
        assertThat(diagnosticoDaLicenca().has("periodoProvisorio")).isFalse();

        Files.delete(anterior());
        Files.createDirectory(anterior());
        licenca();
        licenca();
        assertThat(registos.getOut()).containsOnlyOnce("não dá Período provisório: não se consegue ler");
        Files.delete(anterior());
        escrever(anterior(), boa);
        assertThat(situacaoDaLicenca()).isEqualTo("PROVISORIA");
    }

    private JsonNode diagnosticoDaLicenca() throws Exception {
        admin = entrar("admin");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(pedirBytes("/diagnostico", admin).corpo()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) if (e.getName().equals("licenca.json")) return JsonMapper.shared().readTree(zip.readAllBytes());
        }
        throw new AssertionError("falta licenca.json");
    }

    /**
     * LIMITE conhecido, escrito em docs/contratos/servidor.md: repor outra vez uma cópia de antes do período apaga a marca de que
     * se usou, e dá mais sete dias. Com o relógio certo, o fim da Tolerância da Licença trava-o. Se se decidir impedir isto, este teste muda.
     */
    @Test
    void reporOutraVezAMesmaCopiaDaOutroPeriodoAteAoFimDaToleranciaSeORelogioEstiverCerto() {
        prontoAIniciar();
        iniciado();
        passar(DIA.multipliedBy(8));
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");

        repor(copia);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(iniciado()).isEqualTo(relogio.agora.plus(DIA.multipliedBy(7)));
        numero(fatura());

        relogio.agora = FIM_DA_TOLERANCIA.plusSeconds(1);
        repor(copia);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(iniciar().codigo()).isEqualTo(PERIODO_PROVISORIO_INDISPONIVEL);
    }

    /**
     * LIMITE conhecido, aceite para o piloto: o último instante visto também está na base, e recua com ela. Com o relógio atrasado,
     * nem o fim da Tolerância trava. Fica para a fase 3; nessa altura este teste muda.
     */
    @Test
    void comORelogioAtrasadoUmaNovaReposicaoPassaPorCimaDoFimDaTolerancia() {
        prontoAIniciar();
        iniciado();
        relogio.agora = FIM_DA_TOLERANCIA.plus(DIA);
        assertThat(situacaoDaLicenca()).isEqualTo("LEITURA");
        relogio.agora = INICIO.plus(DIA.multipliedBy(30));
        assertThat(situacaoDaLicenca()).as("na mesma base, atrasar não serve").isEqualTo("LEITURA");

        repor(copia);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        iniciado();
        numero(fatura());
    }
}
