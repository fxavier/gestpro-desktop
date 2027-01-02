package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.LICENCA_EM_FALTA;
import static mz.gestpro.contratos.CodigoErro.NATUREZA_DIFERENTE;
import static mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.Series.Tipo;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Quando é que uma base fica de ensaio, e que depois nunca muda (docs/contratos/servidor.md, «Séries de ensaio»). */
class BaseDeEnsaioTest extends CenarioDeReposicao {
    private static final String NORMAL = "PRODUCAO", ENSAIO = "DEMONSTRACAO";

    /** O da Licença com que se instala. Nulo se não houver nenhuma. */
    private String tipo = NORMAL;
    private int revisao = 500;

    @Override
    protected boolean comLicenca() {
        return tipo != null;
    }

    @Override
    protected void alterarLicenca(Map<String, Object> licenca) {
        super.alterarLicenca(licenca);
        licenca.put("tipo", tipo);
    }

    /** Outra Instalação, do princípio, com uma Licença deste tipo ou sem nenhuma. */
    private void instalar(String tipo) {
        this.tipo = tipo;
        cliente = null;
        nascer();
        if (tipo != null) preencher();
    }

    private void preencher() {
        aceite(pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")));
        cliente = pedir("POST", "/clientes", admin, Map.of("nome", "Mercearia Central", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30)).texto("id");
        assertThat(cliente).isNotNull();
    }

    private void importar(String tipo) {
        this.tipo = tipo;
        var ficheiro = emissor.licenca(instalacao, ++revisao, relogio.agora, relogio.agora.plus(Duration.ofDays(200)), this::alterarLicenca);
        aceite(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)));
        if (cliente == null) preencher();
    }

    private Map<String, Object> papel(String numero) {
        return Map.of("id", UUID.randomUUID(), "numero", numero, "cliente", cliente, "dataEmissao", "2027-01-10", "dataVencimento", "2027-02-09", "total", "116.00",
            "linhas", List.of(Map.of("descricao", "Areia", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16")));
    }

    private R registarPapel(String numero) {
        return pedir("POST", "/faturas/contingencia", admin, papel(numero));
    }

    /** O que a base diz de si. Nulo se ainda não se fixou. */
    private Boolean fixada() {
        return naBase(b -> b.fetchOptional("SELECT ensaio FROM natureza").map(r -> r.get(0, Boolean.class)).orElse(null));
    }

    private boolean ensaioNaSaude() {
        return pedirDe(null, "GET", "/saude", null, null).corpo().get("ensaio").asBoolean();
    }

    private void aceite(R r) {
        assertThat(r.estado()).as("%s", r.corpo()).isBetween(200, 299);
    }

    private <T> T numTransaccao(Supplier<T> fazer) {
        return new TransactionTemplate(peca(PlatformTransactionManager.class)).execute(t -> fazer.get());
    }

    /** Muda de base sem mudar de computador, com a janela de onde a cópia veio. */
    private void reporDe(String copia, String segredo) {
        PostosDeTeste.principal(dados, segredo);
        repor(copia);
        admin = entrar("admin");
    }

    @Test
    void todosOsTiposNascemComAMarcaETambemDepoisDeEncerrar() {
        instalar(ENSAIO);
        // As que se encadeiam, só com um documento verdadeiro. As outras duas estão em DocumentosDeEnsaioTest.
        assertThat(numero(fatura())).isEqualTo("ENS-FAT/2027/000001");
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).texto("numero")).isEqualTo("ENS-ND/2027/000001");
        for (var t : Tipo.values())
            if (!t.comCadeia()) assertThat(this.<String>numTransaccao(() -> peca(Series.class).numerar(t, relogio.agora).texto())).isEqualTo("ENS-" + t.prefixo() + "/2027/000001");
        assertThat(fixada()).isTrue();
        assertThat(noRegisto("ENS-FAT/2027")).isEqualTo(1);

        var copia = copiar();
        semRegisto();
        repor(copia);
        aceite(decidir("ENCERRAR"));
        var abertas = naBase(b -> b.fetch("SELECT prefixo FROM serie_documento WHERE encerrada_em IS NULL AND ano = 2027").getValues(0, String.class));
        assertThat(abertas).hasSize(Tipo.values().length).allMatch(p -> p.matches("ENS-[A-Z]+-[2-9A-HJ-NP-Z]{4}"));
        assertThat(numero(fatura())).matches("ENS-FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        relogio.agora = em("2028-01-10T09:00:00Z");
        acertarRelogio(relogio.agora);
        assertThat(numero(fatura())).as("o ano que nasce depois").matches("ENS-FAT-[2-9A-HJ-NP-Z]{4}/2028/000001");
        assertThat(integridade().get("falhas")).isEmpty();
    }

    private void semRegisto() {
        try {
            Files.delete(ficheiroDoRegisto());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void aSaudeSegueALicencaAteAPrimeiraSerieEDepoisABase() throws Exception {
        instalar(null);
        assertThat(ensaioNaSaude()).as("sem Licença").isFalse();
        importar(ENSAIO);
        assertThat(ensaioNaSaude()).as("com a de demonstração, antes da primeira série").isTrue();
        importar(NORMAL);
        assertThat(ensaioNaSaude()).as("ainda se pode trocar").isFalse();
        assertThat(fixada()).as("consultar não fixa").isNull();
        importar(ENSAIO);
        numero(fatura());
        importar(NORMAL);
        assertThat(ensaioNaSaude()).as("com a outra Licença, depois da primeira série").isTrue();
        Files.delete(java.nio.file.Path.of(dados, "licenca", "licenca.lic"));
        assertThat(ensaioNaSaude()).as("sem Licença, depois da primeira série").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void depoisDeFixadaALicencaDaOutraNaoEmiteNemEncerraEORestoContinua(String primeira) {
        instalar(primeira);
        var f = emitir(fatura());
        aceite(f);
        importar(primeira.equals(NORMAL) ? ENSAIO : NORMAL);
        assertThat(emitir(fatura()).codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).codigo()).as("outro tipo, cuja série ainda não há").isEqualTo(NATUREZA_DIFERENTE);
        assertThat(registarPapel("A/1").codigo()).isEqualTo(NATUREZA_DIFERENTE);
        aceite(pedir("GET", "/faturas/" + f.texto("id"), admin, null));
        assertThat(pedirBytes("/faturas/" + f.texto("id") + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(pedirBytes("/exportacao", admin).estado()).isEqualTo(200);
        assertThat(contar("fatura")).isEqualTo(1);
        assertThat(fixada()).isEqualTo(primeira.equals(ENSAIO));

        var copia = copiar();
        semRegisto();
        repor(copia);
        assertThat(decidir("ENCERRAR").codigo()).isEqualTo(NATUREZA_DIFERENTE);
        importar(primeira);
        aceite(decidir("ENCERRAR"));
        assertThat(numero(fatura()).startsWith("ENS-")).isEqualTo(primeira.equals(ENSAIO));
    }

    @Test
    void umaPrimeiraEmissaoQueFalhaNaoAFixa() {
        instalar(ENSAIO);
        disco.livre = 0;
        assertThat(emitir(fatura()).codigo()).as("já com a série criada").isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        disco.livre = Long.MAX_VALUE;
        assertThat(fixada()).isNull();
        naBase(b -> b.execute("""
            CREATE FUNCTION falhar_no_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'falha de teste'; END $$;
            CREATE CONSTRAINT TRIGGER falha_de_teste AFTER INSERT ON fatura DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION falhar_no_commit()"""));
        assertThat(emitir(fatura()).codigo()).as("no COMMIT").isEqualTo(CodigoErro.ERRO_INTERNO);
        assertThat(registarPapel("A/1").codigo()).isEqualTo(CodigoErro.ERRO_INTERNO);
        assertThat(fixada()).isNull();
        naBase(b -> b.execute("DROP TRIGGER falha_de_teste ON fatura"));
        importar(NORMAL);
        assertThat(numero(fatura())).as("a seguinte decide outra vez").isEqualTo("FAT/2027/000001");
        assertThat(fixada()).isFalse();
    }

    @Test
    void asPrimeirasEmissoesAoMesmoTempoFixamNaUmaSoVezESemImpasse() throws Exception {
        instalar(ENSAIO);
        var respostas = aoMesmoTempo(9, i -> switch (i % 3) {
            case 0 -> emitir(fatura());
            case 1 -> pedir("POST", "/notas-debito", admin, notaDeDebito());
            default -> registarPapel("A/" + i);
        });
        assertThat(respostas).allSatisfy(this::aceite);
        assertThat(contar("natureza")).isEqualTo(1);
        assertThat(fixada()).isTrue();
        assertThat(respostas.stream().map(r -> r.texto("numero")).filter(n -> !n.startsWith("A/"))).hasSize(6).doesNotHaveDuplicates().allMatch(n -> n.startsWith("ENS-"));
    }

    /** O pior caso, sem depender da sorte: a primeira ainda vai buscar outra série depois de a segunda já estar à espera dela. */
    @ParameterizedTest
    @CsvSource({"true, CONTAGEM_STOCK", "false, CONTAGEM_STOCK", "true, SESSAO_CAIXA", "false, SESSAO_CAIXA"}) // a segunda série da primeira, ou outra
    void aSegundaEsperaPelaPrimeiraEUmaDelasAFixa(boolean aPrimeiraAcaba, Tipo daSegunda) throws Exception {
        instalar(ENSAIO);
        var series = peca(Series.class);
        var numerou = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        var primeira = CompletableFuture.supplyAsync(() -> new TransactionTemplate(peca(PlatformTransactionManager.class)).execute(t -> {
            series.numerar(Tipo.VENDA, relogio.agora);
            numerou.countDown();
            esperar(continuar);
            if (!aPrimeiraAcaba) t.setRollbackOnly();
            return series.numerar(Tipo.SESSAO_CAIXA, relogio.agora).texto();
        }));
        esperar(numerou);
        var segunda = CompletableFuture.supplyAsync(() -> numTransaccao(() -> series.numerar(daSegunda, relogio.agora).texto()));
        ateAlguemEsperar();
        continuar.countDown();
        assertThat(primeira.get(20, TimeUnit.SECONDS)).isEqualTo("ENS-CXS/2027/000001");
        assertThat(segunda.get(20, TimeUnit.SECONDS)).isEqualTo("ENS-" + daSegunda.prefixo() + "/2027/00000" + (aPrimeiraAcaba && daSegunda == Tipo.SESSAO_CAIXA ? 2 : 1));
        assertThat(contar("natureza")).isEqualTo(1);
    }

    private void ateAlguemEsperar() {
        var prazo = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (naBase(b -> b.fetchSingle("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").get(0, int.class)) == 0)
            assertThat(System.nanoTime()).as("a segunda espera").isLessThan(prazo);
    }

    /** Quem decide as séries toma a tabela e depois a natureza. Quem emite tem de ir pela mesma ordem, também num ano em que já não nascem séries. */
    @ParameterizedTest
    @CsvSource({"2027, true", "2027, false", "2026, true", "2026, false"})
    void emitirEEncerrarAoMesmoTempoNumaBasePorFixar(int ano, boolean aEmissaoPrimeiro) throws Exception {
        instalar(ENSAIO);
        repor(copiar());
        admin = entrar("admin");
        Supplier<R> emissao = () -> emitir(com(fatura(), "dataEmissao", ano + "-01-15T08:00:00Z", "dataVencimento", "2027-02-09T08:00:00Z"));
        var emitida = cruzarComEncerrar(emissao, aEmissaoPrimeiro);
        if (ano == 2026) assertThat(emitida.codigo()).isIn(SERIES_POR_CONFIRMAR, CodigoErro.SERIE_NAO_ENCONTRADA);
        else if (aEmissaoPrimeiro) assertThat(emitida.codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        else aceite(emitida);
        assertThat(contar("natureza")).isEqualTo(1);
        assertThat(fixada()).isTrue();
    }

    /** O papel não numera, mas gravá-lo também precisa da tabela das séries, por causa da chave estrangeira. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void umPapelEEncerrarAoMesmoTempoNumaBasePorFixar(boolean oPapelPrimeiro) throws Exception {
        instalar(ENSAIO);
        var banco = pedir("POST", "/contas-bancarias", admin, Map.of("nome", "Banco", "tipo", "BANCO", "conta", "121")).texto("id");
        repor(copiar());
        admin = entrar("admin");
        var papel = com(papel("A/1"), "recebimentos",
            List.of(Map.of("id", UUID.randomUUID(), "valor", "50", "meio", "TRANSFERENCIA", "contaBancaria", banco, "recebidoEm", relogio.agora)));
        aceite(cruzarComEncerrar(() -> pedir("POST", "/faturas/contingencia", admin, papel), oPapelPrimeiro));
        assertThat(contar("recebimento")).isEqualTo(1);
        assertThat(contar("natureza")).isEqualTo(1);
        assertThat(fixada()).isTrue();
    }

    /** Pára o primeiro logo depois de fixar a natureza, até o outro estar à espera de uma tranca. Encerrar tem de se aceitar; devolve a outra resposta. */
    private R cruzarComEncerrar(Supplier<R> pedido, boolean oPedidoPrimeiro) throws Exception {
        var fixou = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        aoFixar = () -> {
            fixou.countDown();
            esperar(continuar);
        };
        Supplier<R> decisao = () -> decidir("ENCERRAR");
        var primeiro = CompletableFuture.supplyAsync(oPedidoPrimeiro ? pedido : decisao);
        esperar(fixou);
        var segundo = CompletableFuture.supplyAsync(oPedidoPrimeiro ? decisao : pedido);
        ateAlguemEsperar();
        continuar.countDown();
        var r = (oPedidoPrimeiro ? primeiro : segundo).get(20, TimeUnit.SECONDS);
        aceite((oPedidoPrimeiro ? segundo : primeiro).get(20, TimeUnit.SECONDS));
        return r;
    }

    /** Corre uma só vez, no fio de quem fixou a natureza e com a transacção dele aberta. */
    private volatile Runnable aoFixar;

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        servidor.registerBean("escutaDaNatureza", DefaultExecuteListenerProvider.class, () -> new DefaultExecuteListenerProvider(new ExecuteListener() {
            @Override
            public void executeEnd(ExecuteContext c) {
                var fazer = aoFixar;
                if (fazer == null || c.sql() == null || !c.sql().startsWith("insert into \"natureza\"")) return;
                aoFixar = null;
                fazer.run();
            }
        }));
    }

    private static void esperar(CountDownLatch sinal) {
        try {
            assertThat(sinal.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void umPapelNumaBaseSemSeriesTambemAFixa(String licenca) {
        instalar(licenca);
        // Um número destes é só o do papel: nem numa base normal a torna de ensaio.
        aceite(registarPapel("ENS-123"));
        assertThat(contar("serie_documento")).isZero();
        assertThat(fixada()).isEqualTo(licenca.equals(ENSAIO));
        importar(licenca.equals(NORMAL) ? ENSAIO : NORMAL);
        assertThat(ensaioNaSaude()).isEqualTo(licenca.equals(ENSAIO));
        assertThat(registarPapel("ENS-124").codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(emitir(fatura()).codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(contar("fatura")).isEqualTo(1);
    }

    @Test
    void encerrarNumaBaseVaziaSemLicencaRecusaSeEDepoisDeAImportarAceitaSe() {
        instalar(null);
        var vazia = copiar();
        repor(vazia);
        assertThat(decidir("ENCERRAR").codigo()).isEqualTo(LICENCA_EM_FALTA);
        assertThat(contar("serie_documento")).isZero();
        assertThat(fixada()).isNull();
        assertThat(situacao().get("situacao").asString()).as("continua por decidir").isEqualTo("POR_CONFIRMAR");
        importar(ENSAIO);
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).isTrue();
        assertThat(numero(fatura())).matches("ENS-FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    /** Passada a Tolerância está tudo em Leitura, mas continua a ser a Licença que diz de que natureza é. */
    @Test
    void umaLicencaExpiradaTambemDecide() {
        instalar(ENSAIO);
        var vazia = copiar();
        relogio.agora = relogio.agora.plus(Duration.ofDays(300));
        repor(vazia);
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(ensaioNaSaude()).isTrue();
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void umaBaseNormalComSeriesEncerraSeNumComputadorNovoSemLicencaNenhuma(boolean deAntesDaV26) {
        emitir(2);
        var copia = copiar();
        if (deAntesDaV26) {
            parar();
            var actual = base;
            base = copia;
            naBase(b -> {
                voltarAV23(b);
                return null;
            });
            base = actual;
        }
        computadorNovo();
        repor(copia);
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).texto("motivo")).isEqualTo("SEM_FICHEIRO");
        assertThat(fixada()).isFalse();
        aceite(decidir("ENCERRAR"));
        assertThat(ensaioNaSaude()).isFalse();
        importar(NORMAL);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    /** O que se fez antes de haver séries de ensaio é verdadeiro, seja qual for a Licença que se importe depois. */
    @ParameterizedTest
    @CsvSource({"23, false", "23, true", "32, false", "32, true"})
    void umaBaseAntigaEmQueJaSeRegistouAlgumaCoisaENormal(int versao, boolean soPapel) {
        aceite(soPapel ? registarPapel("A/1") : emitir(fatura()));
        parar();
        naBase(b -> {
            if (versao == 23) voltarAV23(b);
            else b.transaction(t -> {
                t.dsl().execute("SET LOCAL session_replication_role = replica"); // só aceita acréscimos
                t.dsl().execute("DELETE FROM natureza");
                t.dsl().execute("DELETE FROM flyway_schema_history WHERE version::int > 32");
            });
            return null;
        });
        arrancar();
        admin = entrar("admin");
        assertThat(contar("serie_documento") == 0).isEqualTo(soPapel);
        assertThat(fixada()).isFalse();
        importar(ENSAIO);
        assertThat(ensaioNaSaude()).isFalse();
        assertThat(emitir(fatura()).codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(registarPapel("A/2").codigo()).isEqualTo(NATUREZA_DIFERENTE);
    }

    /** O número já saiu assim: uma Licença trocada não o muda. */
    @ParameterizedTest
    @ValueSource(strings = {"CONTINUAR", "ENCERRAR"})
    void asSeriesAbertasDoRegistoMandamMaisDoQueALicenca(String decisao) {
        instalar(ENSAIO);
        var vazia = copiar();
        assertThat(numero(fatura())).isEqualTo("ENS-FAT/2027/000001");
        repor(vazia);
        assertThat(fixada()).isNull();
        importar(NORMAL);
        assertThat(ensaioNaSaude()).as("já se sabe o que vai ser").isTrue();
        aceite(decidir(decisao));
        assertThat(fixada()).isTrue();
        assertThat(emitir(fatura()).codigo()).isEqualTo(NATUREZA_DIFERENTE);
        importar(ENSAIO);
        assertThat(numero(fatura())).matches(decisao.equals("CONTINUAR") ? "ENS-FAT/2027/000002" : "ENS-FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    /** Para trabalhar a sério não chega apagar a base: é precisa também uma pasta de dados nova, e com ela outra Licença. */
    @Test
    void soOutraInstalacaoPassaDoEnsaioAoTrabalhoASerio() throws Exception {
        instalar(ENSAIO);
        numero(fatura());
        var antiga = instalacao.id();
        baseVazia();
        cliente = null;
        importar(NORMAL);
        assertThat(instalacao.id()).isEqualTo(antiga);
        assertThat(ensaioNaSaude()).isTrue();
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).isTrue();
        assertThat(emitida()).isEqualTo("NATUREZA_DIFERENTE");

        instalar(NORMAL);
        assertThat(instalacao.id()).as("pede outra Licença").isNotEqualTo(antiga);
        assertThat(emitida()).isEqualTo("FAT/2027/000001 sem marca");
    }

    /** Sem isto, o papel fixava a base pela Licença, e CONTINUAR trazia-lhe depois séries da outra natureza. */
    @Test
    void umPapelAntesDeDecidirTambemSegueAsSeriesAbertasDoRegisto() {
        instalar(ENSAIO);
        var vazia = copiar();
        numero(fatura());
        repor(vazia);
        importar(NORMAL);
        assertThat(registarPapel("A/1").codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(fixada()).isNull();
        importar(ENSAIO);
        aceite(registarPapel("A/1"));
        assertThat(fixada()).isTrue();
        aceite(decidir("CONTINUAR"));
        assertThat(numero(fatura())).isEqualTo("ENS-FAT/2027/000002");
    }

    /** Para quem só lê, um ficheiro que não se consegue ler não é um erro: a faixa fica a da Licença. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void comORegistoIlegivelASaudeRespondePelaLicenca(String daLicenca) {
        instalar(outra(daLicenca));
        var vazia = copiar();
        numero(fatura());
        repor(vazia);
        importar(daLicenca);
        assertThat(ensaioNaSaude()).as("pelo Registo").isNotEqualTo(daLicenca.equals(ENSAIO));
        disco.leituraFalha = () -> true;
        var r = pedirDe(null, "GET", "/saude", null, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(r.corpo().get("ensaio").asBoolean()).isEqualTo(daLicenca.equals(ENSAIO));
        assertThat(decidir("ENCERRAR").codigo()).as("quem decide não adivinha").isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(fixada()).isNull();
    }

    private static String outra(String tipo) {
        return tipo.equals(NORMAL) ? ENSAIO : NORMAL;
    }

    /** O princípio do prefixo de uma factura numa base deste tipo. */
    private static String fat(String tipo) {
        return tipo.equals(ENSAIO) ? "ENS-FAT" : "FAT";
    }

    /** Sem o Registo à vista, um papel fixou a base pela Licença; quando o ficheiro volta, tem lá séries da outra natureza, com números. */
    private void comSeriesDaOutraNoRegisto(String daBase) throws Exception {
        comSeriesDaOutraNoRegisto(daBase, () -> assertThat(numero(fatura())).isEqualTo(fat(outra(daBase)) + "/2027/000001"));
    }

    private void comSeriesDaOutraNoRegisto(String daBase, Runnable emitir) throws Exception {
        instalar(outra(daBase));
        var vazia = copiar();
        emitir.run();
        repor(vazia);
        admin = entrar("admin");
        importar(daBase);
        var fora = pasta.resolve("registo-fora.json");
        Files.move(ficheiroDoRegisto(), fora);
        aceite(registarPapel("A/1"));
        assertThat(fixada()).isEqualTo(daBase.equals(ENSAIO));
        Files.move(fora, ficheiroDoRegisto(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** O que saiu: o número e se o PDF tem a marca; ou o código da recusa. */
    private String emitida() throws Exception {
        var r = emitir(fatura());
        if (r.estado() != 201) return String.valueOf(r.codigo());
        try (var d = Loader.loadPDF(pedirBytes("/faturas/" + r.texto("id") + "/pdf", admin).corpo())) {
            return r.texto("numero") + (new PDFTextStripper().getText(d).contains(NaturezaDaBase.MARCA) ? " com marca" : " sem marca");
        }
    }

    /** A seguir a encerrar: outra série, da natureza da base, e o PDF a condizer. */
    private void saiCerto(String daBase) throws Exception {
        assertThat(emitida()).matches(fat(daBase) + "-[2-9A-HJ-NP-Z]{4}/2027/000001 " + (daBase.equals(ENSAIO) ? "com" : "sem") + " marca");
        var abertas = naBase(b -> b.fetch("SELECT prefixo FROM serie_documento WHERE encerrada_em IS NULL").getValues(0, String.class));
        assertThat(abertas).isNotEmpty().allMatch(p -> p.startsWith("ENS-") == daBase.equals(ENSAIO));
    }

    private void soSePodeEncerrar() {
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(situacao().path("soEncerrar").asString("")).isEqualTo("OUTRA_NATUREZA");
        var series = contar("serie_documento");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(NATUREZA_DIFERENTE);
        assertThat(contar("serie_documento")).isEqualTo(series);
        assertThat(situacao().get("situacao").asString()).isEqualTo("POR_CONFIRMAR");
    }

    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void umaSerieDaOutraNaturezaNuncaDaNumero(String daBase) throws Exception {
        comSeriesDaOutraNoRegisto(daBase);
        decidir("CONTINUAR"); // recusado ou não, o que se segue tem de valer
        assertThat(emitida()).isIn("NATUREZA_DIFERENTE", "SERIES_POR_CONFIRMAR");
        assertThat(contar("fatura")).as("só o papel").isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void comSeriesDaOutraNaturezaNoRegistoSoSeEncerra(String daBase) throws Exception {
        comSeriesDaOutraNoRegisto(daBase);
        soSePodeEncerrar();
        aceite(decidir("ENCERRAR"));
        assertThat(registo().get(fat(outra(daBase)) + "/2027").get("encerrada").asBoolean()).isTrue();
        assertThat(contar("serie_lacuna")).as("o número que já saiu").isEqualTo(1);
        saiCerto(daBase);
    }

    /** Sai com data de daqui a dois meses, e acerta-se depois o relógio. */
    private void emitirComORelogioAdiantado() {
        var hoje = relogio.agora;
        relogio.agora = hoje.plus(Duration.ofDays(60));
        admin = entrar("admin");
        aceite(emitir(com(fatura(), "dataEmissao", relogio.agora, "dataVencimento", relogio.agora.plus(Duration.ofDays(30)))));
        relogio.agora = hoje;
    }

    /** As datas de um ensaio não são as desta base: a que nascia ficava dois meses sem emitir, e sem saída. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void asDatasDaOutraNaturezaNaoPrendemAsSeriesQueNascem(String daBase) throws Exception {
        comSeriesDaOutraNoRegisto(daBase, this::emitirComORelogioAdiantado);
        aceite(decidir("ENCERRAR"));
        saiCerto(daBase);
    }

    /** O mesmo com as que se abriram com o relógio adiantado: encerrar outra vez tem de as soltar. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void asDatasDaOutraNaturezaNaoImpedemDeEncerrarOutraVez(String daBase) throws Exception {
        comSeriesDaOutraNoRegisto(daBase, this::emitirComORelogioAdiantado);
        var hoje = relogio.agora;
        relogio.agora = hoje.plus(Duration.ofDays(70));
        admin = entrar("admin");
        aceite(decidir("ENCERRAR"));
        relogio.agora = hoje;
        admin = entrar("admin");
        aceite(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, hoje))));
        importar(daBase);
        assertThat(situacao().path("soEncerrar").asString("")).isEqualTo("RELOGIO_ADIANTADO");
        aceite(decidir("ENCERRAR"));
        saiCerto(daBase);
    }

    /** Uma base normal com documentos, num computador onde se ensaiou. Do que é dela, a data do último continua a valer. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void umaBaseComDocumentosVoltaAEmitirNumComputadorQueFoiDeEnsaio(boolean doAnoAnterior) throws Exception {
        instalar(NORMAL);
        emitir(2);
        var copia = copiar();
        var janela = PostosDeTeste.principal(dados);
        var conhecido = cliente;

        instalar(ENSAIO);
        var emitidaEm = relogio.agora;
        if (doAnoAnterior) {
            relogio.agora = em("2028-01-20T09:00:00Z");
            admin = entrar("admin");
            importar(ENSAIO);
        }
        emitirComORelogioAdiantado();
        reporDe(copia, janela);
        cliente = conhecido;
        importar(NORMAL);
        aceite(decidir("ENCERRAR"));
        if (doAnoAnterior) { // o último ano que se conhece é o desta base, e não o do ensaio
            assertThat(emitir(com(fatura(), "dataEmissao", emitidaEm.minus(Duration.ofDays(1)))).codigo()).isEqualTo(CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
            assertThat(numero(com(fatura(), "dataEmissao", "2027-12-28T09:00:00Z"))).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        }
        assertThat(emitida()).matches("FAT-[2-9A-HJ-NP-Z]{4}/" + (doAnoAnterior ? 2028 : 2027) + "/000001 sem marca");
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** A última defesa. Nenhum caminho do programa deixa a base assim, e por isso troca-se a natureza à mão. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void umaSerieQueNaoCondizComABaseNaoNumeraMesmoComTudoEmDia(String daBase) throws Exception {
        instalar(outra(daBase));
        numero(fatura());
        naBase(b -> {
            b.transaction(t -> {
                t.dsl().execute("SET LOCAL session_replication_role = replica"); // só aceita acréscimos
                t.dsl().execute("UPDATE natureza SET ensaio = NOT ensaio");
            });
            return null;
        });
        importar(daBase);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(emitida()).isEqualTo("NATUREZA_DIFERENTE");
        assertThat(contar("fatura")).isEqualTo(1);
    }

    /** Encerrar abre séries de todos os tipos: uma base que nunca emitiu ficava da natureza delas para sempre. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void asAbertasDoRegistoQueNuncaDeramNumerosNaoContam(String daLicenca) throws Exception {
        instalar(outra(daLicenca));
        var vazia = copiar();
        repor(vazia);
        aceite(decidir("ENCERRAR"));
        assertThat(registo().properties()).isNotEmpty().allMatch(s -> s.getValue().get("ultimo").asInt() == 0 && !s.getValue().get("encerrada").asBoolean());
        repor(vazia);
        importar(daLicenca);
        assertThat(ensaioNaSaude()).isEqualTo(daLicenca.equals(ENSAIO));
        soSePodeEncerrar();
        assertThat(fixada()).isNull();
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).isEqualTo(daLicenca.equals(ENSAIO));
        saiCerto(daLicenca);
    }

    /** Trazê-las sem se saber de que natureza é a base deixava-a presa, se a Licença que viesse depois fosse da outra. */
    @Test
    void continuarComAbertasSemNumerosESemLicencaPedeAPrimeiro() throws Exception {
        instalar(ENSAIO);
        var vazia = copiar();
        repor(vazia);
        aceite(decidir("ENCERRAR"));
        repor(vazia);
        Files.delete(Path.of(dados, "licenca", "licenca.lic"));
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(LICENCA_EM_FALTA);
        assertThat(contar("serie_documento")).isZero();
        importar(ENSAIO);
        aceite(decidir("CONTINUAR"));
        saiCerto(ENSAIO);
    }

    /** Nenhum caminho do programa grava um Registo assim; compõe-se à mão, como quem junta dois ficheiros. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void comAbertasDasDuasNaturezasComNumerosDecideALicencaESoAoEncerrar(String daLicenca) throws Exception {
        instalar(NORMAL);
        var vazia = copiar();
        numero(fatura());
        var tudo = (ObjectNode) JsonMapper.shared().readTree(Files.readAllBytes(ficheiroDoRegisto()));
        var series = (ObjectNode) tudo.get("series");
        series.set("ENS-FAT/2027", series.get("FAT/2027").deepCopy());
        Files.write(ficheiroDoRegisto(), JsonMapper.shared().writeValueAsBytes(tudo));
        repor(vazia);
        importar(daLicenca);
        assertThat(ensaioNaSaude()).isEqualTo(daLicenca.equals(ENSAIO));
        soSePodeEncerrar();
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).isEqualTo(daLicenca.equals(ENSAIO));
        saiCerto(daLicenca);
    }

    /** Um computador que já foi da outra natureza guarda-as no Registo, já encerradas. */
    @ParameterizedTest
    @ValueSource(strings = {NORMAL, ENSAIO})
    void asSeriesEncerradasDoRegistoNaoContam(String aberta) throws Exception {
        instalar(aberta);
        var vazia = copiar();
        emitir(1);
        var comSeries = copiar();
        var janela = PostosDeTeste.principal(dados);
        var conhecido = cliente;

        instalar(outra(aberta));
        assertThat(numero(fatura())).isEqualTo(fat(outra(aberta)) + "/2027/000001");
        reporDe(comSeries, janela);
        cliente = conhecido;
        assertThat(emitir(fatura()).codigo()).isIn(SERIES_POR_CONFIRMAR, NATUREZA_DIFERENTE);
        importar(aberta);
        aceite(decidir("ENCERRAR"));
        saiCerto(aberta); // as que nunca deram números também não contavam
        assertThat(registo().get(fat(outra(aberta)) + "/2027").get("encerrada").asBoolean()).isTrue();

        reporDe(vazia, janela);
        assertThat(fixada()).isNull();
        importar(outra(aberta));
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).as("mandam as que estão abertas").isEqualTo(aberta.equals(ENSAIO));
        importar(aberta);
        saiCerto(aberta);
    }
}
