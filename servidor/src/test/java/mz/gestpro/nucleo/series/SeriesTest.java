package mz.gestpro.nucleo.series;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TipoDaLicenca;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@TesteDoServidor
// Apaga as séries: não partilha a base com quem emite. Cinquenta fios esperam por dez ligações: num disco ocupado passavam os 3 s de sempre.
@TestPropertySource(properties = {"teste.contexto=series", "spring.datasource.hikari.connection-timeout=30000"})
class SeriesTest {
    /** Sem Licença não se abria a primeira série. */
    @TestConfiguration
    static class ComLicenca {
        @Bean
        @Primary
        TipoDaLicenca deProducao() {
            return () -> Optional.of(TipoDaLicenca.Tipo.PRODUCAO);
        }
    }

    @Autowired Series series;
    @Autowired DSLContext bd;
    @Autowired Clock clock;
    @Autowired Ficheiros ficheiros;
    @Autowired RegistoDeSeries registo;
    @Autowired PlatformTransactionManager gestor;

    int ano;

    @BeforeEach
    void semSeries() {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica"); // a base não deixa apagar séries
            t.dsl().execute("DELETE FROM serie_documento");
            t.dsl().execute("DELETE FROM registo_externo");
        });
        // Sem séries nem registo, como numa Instalação nova: de outro modo as séries apagadas eram uma base que recuou.
        ficheiros.apagar(RegistoDeSeries.FICHEIRO);
        new TransactionTemplate(gestor).executeWithoutResult(t -> registo.aoArrancar(null));
        ano = Maputo.dia(clock.instant()).getYear();
    }

    @Test
    void umaSerieNaoSeApagaNemAndaParaTras() {
        numerar(em("06-15"));
        numerar(em("06-16"));
        for (var sql : new String[] {"UPDATE serie_documento SET proximo_numero = proximo_numero - 1", "UPDATE serie_documento SET ultima_data = ultima_data - 1",
            "UPDATE serie_documento SET ultima_data = NULL", "UPDATE serie_documento SET ano = ano + 1", "DELETE FROM serie_documento", "TRUNCATE serie_documento CASCADE"})
            assertThatThrownBy(() -> bd.execute(sql)).as(sql).hasMessageContaining("série");
        assertThat(numerar(em("06-16"))).endsWith("/000003");
    }

    @Test
    void aPrimeiraEmissaoDoAnoCriaASerieEComecaEmUm() {
        assertThat(numerar(em("06-15"))).isEqualTo("VND/" + ano + "/000001");
        assertThat(numerar(em("06-15"))).isEqualTo("VND/" + ano + "/000002");
    }

    @Test
    void aSerieDoAnoSeguinteNasceSozinhaEAsOutrasNao() {
        assertThat(numerar(Instant.parse((ano + 1) + "-01-02T10:00:00Z"))).isEqualTo("VND/" + (ano + 1) + "/000001");
        for (var outro : new int[] {ano - 1, ano + 2})
            assertThatThrownBy(() -> numerar(Instant.parse(outro + "-06-15T10:00:00Z"))).isInstanceOf(Recusa.class).hasMessage("SERIE_NAO_ENCONTRADA");
    }

    /** A factura de um fornecedor chega com a data dela. A última guardada é a maior: a base não a deixa recuar. */
    @ParameterizedTest
    @EnumSource(names = {"REQUISICAO_COMPRA", "COTACAO_RFQ", "PEDIDO_COMPRA", "CONTA_PAGAR", "PAGAMENTO"})
    void osDeComprasAceitamUmaDataAnteriorAUltimaENascemNoAnoAnterior(Series.Tipo tipo) {
        numerar(tipo, em("06-16"));
        assertThat(numerar(tipo, em("06-10"))).isEqualTo(tipo.prefixo() + "/" + ano + "/000002");
        assertThat(bd.fetchValue("SELECT ultima_data::text FROM serie_documento WHERE tipo = '" + tipo + "'")).isEqualTo(ano + "-06-16");
        assertThat(registo.ler().series().get(tipo.prefixo() + "/" + ano).ultimo()).as("sem hash, e mesmo assim válido no registo").isEqualTo(2);

        assertThat(numerar(tipo, Instant.parse((ano - 1) + "-12-20T10:00:00Z"))).isEqualTo(tipo.prefixo() + "/" + (ano - 1) + "/000001");
        for (var outro : new int[] {ano - 2, ano + 2})
            assertThatThrownBy(() -> numerar(tipo, Instant.parse(outro + "-06-15T10:00:00Z"))).hasMessage("SERIE_NAO_ENCONTRADA");
    }

    @ParameterizedTest
    @EnumSource(names = {"FATURA", "FATURA_RECIBO", "NOTA_CREDITO", "NOTA_DEBITO", "VENDA", "SESSAO_CAIXA", "CONTAGEM_STOCK"})
    void osOutrosNaoRecuamNemNascemNoAnoAnterior(Series.Tipo tipo) {
        new TransactionTemplate(gestor).executeWithoutResult(t -> {
            var n = series.numerar(tipo, em("06-16"));
            if (tipo.comCadeia()) series.selar(n.serie(), "0".repeat(64), "1".repeat(64));
        });
        assertThatThrownBy(() -> numerar(tipo, em("06-15"))).hasMessage("DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE");
        assertThatThrownBy(() -> numerar(tipo, Instant.parse((ano - 1) + "-12-20T10:00:00Z"))).hasMessage("SERIE_NAO_ENCONTRADA");
    }

    @Test
    void oAnoEODiaSaoOsDeMaputo() {
        assertThat(numerar(Instant.parse(ano + "-12-31T22:30:00Z"))).startsWith("VND/" + (ano + 1));
        numerar(em("06-15"));
        // 22:30 UTC do dia 14 já é dia 15 em Maputo; 21:30 ainda é dia 14.
        numerar(Instant.parse(ano + "-06-14T22:30:00Z"));
        assertThatThrownBy(() -> numerar(Instant.parse(ano + "-06-14T21:30:00Z"))).hasMessage("DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE");
        assertThat(numerar(em("06-15"))).as("a recusa não gastou número").endsWith("/000003");
    }

    @Test
    void umaTransaccaoDesfeitaDevolveONumeroEADataDoUltimo() {
        numerar(em("06-15"));
        new TransactionTemplate(gestor).executeWithoutResult(t -> {
            series.numerar(Series.Tipo.VENDA, em("06-20"));
            t.setRollbackOnly();
        });
        assertThat(numerar(em("06-16"))).endsWith("/000002");
        assertThat(series.estados(Series.Tipo.VENDA)).singleElement().satisfies(e -> {
            assertThat(e.ano()).isEqualTo(ano);
            assertThat(e.ultimo()).isEqualTo(2);
        });
    }

    /** Uma venda numera duas séries. Ao numerar a segunda, a primeira já se vê na base, mas ainda se pode desfazer. */
    @Test
    void oQueATransaccaoNumerouNaoVaiParaORegistoAntesDoCommit() {
        numerar(em("06-15"));
        new TransactionTemplate(gestor).executeWithoutResult(t -> {
            series.numerar(Series.Tipo.VENDA, em("06-15"));
            series.numerar(Series.Tipo.NOTA_DEBITO, em("06-15"));
            series.numerar(Series.Tipo.NOTA_CREDITO, em("06-15"));
            t.setRollbackOnly();
        });
        assertThat(registo.ler().series()).hasEntrySatisfying("VND/" + ano, e -> assertThat(e.ultimo()).isEqualTo(1)).doesNotContainKeys("ND/" + ano, "NC/" + ano);
        assertThat(numerar(em("06-15"))).endsWith("/000002");
    }

    @Test
    void cinquentaAoMesmoTempoSemFalhasNemRepetidosMesmoComUmaEmCadaCincoDesfeita() throws Exception {
        try (var executor = Executors.newFixedThreadPool(50)) {
            var tarefas = new ArrayList<Callable<String>>();
            for (int i = 0; i < 50; i++) {
                boolean falha = i % 5 == 0;
                tarefas.add(() -> new TransactionTemplate(gestor).execute(t -> {
                    var numero = series.numerar(Series.Tipo.VENDA, em("06-15")).texto();
                    if (falha) t.setRollbackOnly();
                    return falha ? "" : numero;
                }));
            }
            var numeros = new ArrayList<String>();
            for (var f : executor.invokeAll(tarefas, 60, java.util.concurrent.TimeUnit.SECONDS)) if (!f.get().isEmpty()) numeros.add(f.get());
            assertThat(numeros).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 40).mapToObj(n -> "VND/%d/%06d".formatted(ano, n)).toList());
        }
    }

    /** O registo só pode ficar um número atrás: dois da mesma série num só COMMIT pareciam, depois de um corte, um registo antigo. */
    @Test
    void umaTransaccaoNaoNumeraDuasVezesNaMesmaSerie() {
        assertThatThrownBy(() -> new TransactionTemplate(gestor).execute(t -> {
            series.numerar(Series.Tipo.VENDA, em("06-15"));
            return series.numerar(Series.Tipo.VENDA, em("06-15"));
        })).isInstanceOf(IllegalStateException.class);
        assertThat(numerar(em("06-15"))).endsWith("/000001");
    }

    @Test
    void semTransaccaoNaoSeNumera() {
        assertThatThrownBy(() -> series.numerar(Series.Tipo.VENDA, em("06-15"))).isInstanceOf(IllegalTransactionStateException.class);
    }

    private Instant em(String mesEDia) {
        return Instant.parse(ano + "-" + mesEDia + "T10:00:00Z");
    }

    /** Vendas, que não têm cadeia: uma fatura numerada sem documento nem hash deixava de valer como prova no registo. */
    private String numerar(Instant data) {
        return numerar(Series.Tipo.VENDA, data);
    }

    private String numerar(Series.Tipo tipo, Instant data) {
        return new TransactionTemplate(gestor).execute(t -> series.numerar(tipo, data).texto());
    }
}
