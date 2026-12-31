package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prova 12: uma cópia só é boa depois de reposta. E o que se guarda delas. */
class TesteDoRestauroTest extends CenarioDeCopias {
    @BeforeEach
    void comCopias() {
        activarCopias();
    }

    private void baseDeProva() {
        comoAdministrador("CREATE DATABASE " + base + "_prova OWNER " + CONTA);
    }

    /** A vigia testa a última cópia boa. Nulo se passou. */
    private String testar() {
        relogio.agora = relogio.agora.plus(Duration.ofHours(25)); // um teste que falhou só se repete no dia seguinte
        peca(Vigia.class).verificar();
        admin = entrar("admin");
        var teste = estado().get("ultimoTeste");
        return teste.has("erro") ? teste.get("erro").asString() : null;
    }

    /** O teste, contra uma cópia já escolhida, sem a vigia fazer antes outra. */
    private String testar(String nome) {
        var teste = new TesteDeRestauro(peca(Ligacao.class), peca(ProgramasDoPostgres.class), ficheiros, new mz.gestpro.faturacao.PdfsGuardados());
        try {
            teste.testar(new Destino(destino, instalacao.id()), nome);
            return null;
        } catch (ErroDeCopia.Falha e) {
            return e.erro.name();
        }
    }

    @Test
    void passaNumaCopiaBoaEDeixaABaseDeProvaVazia() {
        emitir(2);
        var nome = copia().getFileName().toString();
        assertThat(testar(nome)).as("nas instalações antigas não há base de prova: diz-se, e não se cria").isEqualTo("TESTE_SEM_BASE_DE_PROVA");
        baseDeProva();
        assertThat(testar()).isNull();
        assertThat(testar(nome)).isNull();
        var normal = base;
        base = normal + "_prova";
        int tabelas = naBase(b -> b.fetchCount(org.jooq.impl.DSL.table("pg_tables"), org.jooq.impl.DSL.condition("schemaname = 'public'")));
        assertThat(tabelas).as("os dados do cliente não ficam em duplicado").isZero();
        base = normal;
    }

    @Test
    void falhaComUmOctetoTrocadoMesmoQueOManifestoTambemMinta() throws Exception {
        baseDeProva();
        emitir(1);
        var copia = copia();
        var cifrada = copia.resolve("base.cms");
        var antes = CopiaGuardada.resumo(cifrada);
        trocarUmOcteto(cifrada);
        assertThat(testar(copia.getFileName().toString())).isEqualTo("COPIA_NAO_CONFERE");
        var manifesto = copia.resolve(Manifesto.NOME);
        Files.writeString(manifesto, Files.readString(manifesto).replace(antes, CopiaGuardada.resumo(cifrada)));
        assertThat(testar(copia.getFileName().toString())).isEqualTo("TESTE_NAO_ABRE");
    }

    @Test
    void falhaSeUmLancamentoNaoEstiverEquilibrado() {
        baseDeProva();
        emitir(1);
        naBase(b -> {
            b.execute("ALTER TABLE partida DISABLE TRIGGER ALL");
            b.execute("UPDATE partida SET valor = valor + 1 WHERE ordem = 1");
            return b.execute("ALTER TABLE partida ENABLE TRIGGER ALL");
        });
        assertThat(testar(copia().getFileName().toString())).isEqualTo("TESTE_NAO_BATE_CERTO");
    }

    /** As contagens e as séries são as do retrato: uma cópia de outro momento não passa por esta. */
    @Test
    void falhaSeAsContagensOuAsSeriesNaoForemAsDaCopia() throws Exception {
        baseDeProva();
        emitir(2);
        var copia = copia();
        var nome = copia.getFileName().toString();
        var manifesto = copia.resolve(Manifesto.NOME);
        var certo = Files.readString(manifesto);
        assertThat(certo).contains("\"fatura\":2,");
        Files.writeString(manifesto, certo.replace("\"fatura\":2,", "\"fatura\":3,"));
        assertThat(testar(nome)).isEqualTo("TESTE_NAO_BATE_CERTO");

        var series = copia.resolve("registo-series.json");
        var antes = CopiaGuardada.resumo(series);
        Files.writeString(series, Files.readString(series).replace("\"ultimo\":2", "\"ultimo\":3"));
        Files.writeString(manifesto, certo.replace(antes, CopiaGuardada.resumo(series)));
        assertThat(testar(nome)).isEqualTo("TESTE_NAO_BATE_CERTO");
        Files.writeString(series, Files.readString(series).replace("\"ultimo\":3", "\"ultimo\":2"));
        Files.writeString(manifesto, certo);
        assertThat(testar(nome)).isNull();
    }

    @Test
    void semEspacoNaoSeRepoe() {
        baseDeProva();
        var nome = copia().getFileName().toString();
        long tamanho = naBase(b -> ((Number) b.fetchValue("SELECT pg_database_size(current_database())")).longValue());
        // A base escreve-se nela e no diário do PostgreSQL, e os 200 MB sem os quais não se emite têm de sobrar.
        disco.livre = 2 * tamanho + (299L << 20);
        assertThat(testar(nome)).isEqualTo("TESTE_SEM_ESPACO");
        disco.livre = 2 * tamanho + (310L << 20);
        assertThat(testar(nome)).isNull();
    }

    @Test
    void umPdfEstragadoNoDestinoDizSeEVoltaACopiarSe() throws Exception {
        baseDeProva();
        var id = emitir(fatura()).texto("id");
        assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200);
        var copia = copia();
        var pdf = destino.resolve("documentos").resolve(CopiaGuardada.abrir(copia).manifesto().documentos()).resolve("faturas/" + id + ".pdf.cms");
        trocarUmOcteto(pdf);
        assertThat(testar(copia.getFileName().toString())).isEqualTo("TESTE_DOCUMENTO_ESTRAGADO");
        assertThat(pdf).doesNotExist();
        assertThat(testar(copia().getFileName().toString())).isNull();
        assertThat(pdf).exists();
        Files.delete(pdf);
        assertThat(testar(noDestino().getFirst())).as("a cópia dizia que o levava").isEqualTo("TESTE_DOCUMENTO_ESTRAGADO");
    }

    /** Com o relógio adiantado fizeram-se trinta. Depois de o acertar, as verdadeiras não podem perder para elas. */
    @Test
    void asCopiasDeDataFuturaContamAParte() throws Exception {
        var d = new Destino(destino, instalacao.id());
        var modelo = Files.readAllBytes(copia().resolve(Manifesto.NOME));
        DiscoDoDestino.apagarPasta(destino.resolve(noDestino().getFirst()));
        for (int i = 0; i < 71; i++) {
            var quando = i < 31 ? Instant.parse("2031-01-01T00:00:00Z").plus(Duration.ofHours(4L * i)) : Instant.parse("2027-02-10T00:00:00Z").plus(Duration.ofHours(4L * (i - 31)));
            Files.write(Files.createDirectory(destino.resolve(Destino.nome(quando))).resolve(Manifesto.NOME), modelo);
            d.aplicarRetencao(Set.of(Destino.nome(quando)), quando);
        }
        assertThat(noDestino().stream().filter(n -> n.startsWith("2027"))).hasSize(31);
    }

    /** A última que passou o teste pode ser a única que presta: a vigia nunca a apaga. */
    @Test
    void aVigiaGuardaAUltimaTestadaPorMaisCopiasQueSeFacam() throws Exception {
        baseDeProva();
        var modelo = Files.readAllBytes(copia().resolve(Manifesto.NOME));
        assertThat(testar()).isNull();
        var testada = estado().get("ultimoTeste").get("pasta").asString();
        for (int i = 1; i <= 40; i++) {
            relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
            Files.write(Files.createDirectory(destino.resolve(Destino.nome(relogio.agora))).resolve(Manifesto.NOME), modelo);
        }
        copia();
        assertThat(noDestino()).contains(testada).hasSize(32); // e a primeira do mês
    }

    /** O destino de quatro em quatro horas durante dois anos. */
    @Test
    void ficamAsTrintaMaisRecentesAPrimeiraDeCadaMesEAUltimaTestada() throws Exception {
        var d = new Destino(destino, instalacao.id());
        var modelo = Files.readAllBytes(copia().resolve(Manifesto.NOME));
        DiscoDoDestino.apagarPasta(destino.resolve(noDestino().getFirst()));
        for (var i = Instant.parse("2025-01-01T01:00:00Z"); i.isBefore(Instant.parse("2027-01-01T00:00:00Z")); i = i.plus(Duration.ofHours(12))) {
            var pasta = Files.createDirectory(destino.resolve(Destino.nome(i)));
            Files.write(pasta.resolve(Manifesto.NOME), modelo);
        }
        var alheia = Files.createDirectory(destino.resolve("fotografias"));
        d.aplicarRetencao(Set.of("2025-03-05T130000Z"), Instant.parse("2027-01-01T00:00:00Z"));
        var ficaram = noDestino();
        assertThat(ficaram).hasSize(30 + 12 + 1).contains("2025-03-05T130000Z", "2026-01-01T010000Z", "2026-02-01T010000Z", "2026-12-01T010000Z", "2026-12-31T130000Z", "2026-12-17T010000Z")
            .doesNotContain("2025-12-01T010000Z", "2026-02-01T130000Z", "2026-12-16T130000Z");
        assertThat(alheia).as("só se apaga o que é nosso").exists();
        d.aplicarRetencao(Set.of("2025-03-05T130000Z"), Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(noDestino()).isEqualTo(ficaram);
        assertThat(List.of(destino.toFile().list())).noneMatch(n -> n.endsWith(".parte"));
    }
}
