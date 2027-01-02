package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.LICENCA_EM_FALTA;
import static mz.gestpro.contratos.CodigoErro.NATUREZA_DIFERENTE;
import static mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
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
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.Series.Tipo;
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
        aceite(decidir(decisao));
        assertThat(fixada()).isTrue();
        assertThat(emitir(fatura()).codigo()).isEqualTo(NATUREZA_DIFERENTE);
        importar(ENSAIO);
        assertThat(numero(fatura())).matches(decisao.equals("CONTINUAR") ? "ENS-FAT/2027/000002" : "ENS-FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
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

    /** Um computador que foi de ensaio guarda-as no Registo, já encerradas. */
    @Test
    void asSeriesDeEnsaioEncerradasDoRegistoNaoContam() {
        var vazia = copiar();
        emitir(1);
        var normal = copiar();
        var janela = PostosDeTeste.principal(dados);
        var conhecido = cliente;

        instalar(ENSAIO);
        assertThat(numero(fatura())).isEqualTo("ENS-FAT/2027/000001");
        reporDe(normal, janela);
        cliente = conhecido;
        assertThat(emitir(fatura()).codigo()).isIn(SERIES_POR_CONFIRMAR, NATUREZA_DIFERENTE);
        importar(NORMAL);
        aceite(decidir("ENCERRAR"));
        assertThat(registo().get("ENS-FAT/2027").get("encerrada").asBoolean()).isTrue();
        assertThat(registo().properties()).anyMatch(s -> s.getKey().matches("FAT-[2-9A-HJ-NP-Z]{4}/2027") && !s.getValue().get("encerrada").asBoolean());

        reporDe(vazia, janela);
        assertThat(fixada()).isNull();
        importar(ENSAIO);
        aceite(decidir("ENCERRAR"));
        assertThat(fixada()).as("mandam as normais, que estão abertas").isFalse();
        importar(NORMAL);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }
}
