package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** O destino mostrou que o registo local está atrasado. Depois disso, nada do que se faça à pen torna a dar um número já usado. */
class DestinoQueDesmentiuTest extends CenarioDeCopias {
    private enum Pen { A_MESMA, NOVA, SEM_PEN, TIRADO_DA_CONFIGURACAO, CORROMPIDO, GRANDE_DEMAIS, MAIS_ANTIGA }

    /** O que estava no disco antes de cada caso. */
    private String modelo;
    private byte[] registo;
    private byte[] noDestino;
    private byte[] noDestinoAntigo;

    @BeforeEach
    void comCopias() {
        activarCopias();
        emitir(2);
        ate(() -> ultimo() == 2);
    }

    private Path noDestino(String nome) {
        return destino.resolve(nome);
    }

    private int ultimo() {
        var ficheiro = noDestino(Destino.REGISTO);
        return Files.notExists(ficheiro) ? 0 : JsonMapper.shared().readTree(ler(ficheiro)).get("registo").get("series").get("FAT/2027").get("ultimo").asInt();
    }

    private void ligar() {
        arrancar();
        admin = entrar("admin");
    }

    /** Saíram cinco facturas, e a base volta às duas primeiras. */
    private void recuar(boolean reposta, boolean desmentido) throws Exception {
        String base2 = null;
        Path copia = null;
        if (reposta) {
            copia = copia();
            emitir(1);
            ate(() -> ultimo() == 3);
        } else base2 = copiar();
        registo = ler(ficheiroDoRegisto());
        noDestinoAntigo = ler(noDestino(Destino.REGISTO));
        emitir(5 - ultimo());
        ate(() -> ultimo() == 5);
        noDestino = ler(noDestino(Destino.REGISTO));
        parar();
        if (!desmentido) {
            registo = ler(ficheiroDoRegisto());
            if (!reposta) { // divergente sem o destino ter dito nada: o ficheiro é de outra história
                var outro = (ObjectNode) JsonMapper.shared().readTree(registo);
                outro.put("historia", UUID.randomUUID().toString());
                registo = JsonMapper.shared().writeValueAsBytes(outro);
            }
        }
        escrever(ficheiroDoRegisto(), registo);
        if (reposta) {
            assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
            for (var b : basesComecadasPor(base)) if (!b.equals(base)) comoAdministrador("DROP DATABASE \"" + b + "\" WITH (FORCE)");
        } else base = novaBase(base2);
        if (desmentido) {
            ligar();
            assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
            parar();
        }
        modelo = base;
    }

    private void por(Pen pen) throws Exception {
        base = novaBase(modelo);
        escrever(ficheiroDoRegisto(), registo);
        DiscoDoDestino.apagarPasta(destino);
        semDestino = pen == Pen.TIRADO_DA_CONFIGURACAO;
        if (pen == Pen.SEM_PEN) return;
        assertThat(ferramenta("", "destino", destino.toString()).codigo()).isZero();
        var grande = Arrays.copyOf(noDestino, (1 << 20) + 1);
        Arrays.fill(grande, noDestino.length, grande.length, (byte) ' '); // JSON válido
        var conteudo = switch (pen) {
            case A_MESMA -> noDestino;
            case CORROMPIDO -> "{\"registo\":".getBytes(StandardCharsets.UTF_8);
            case GRANDE_DEMAIS -> grande;
            case MAIS_ANTIGA -> noDestinoAntigo;
            default -> null;
        };
        if (conteudo != null) escrever(noDestino(Destino.REGISTO), conteudo);
    }

    @ParameterizedTest
    @CsvSource({"REPOSICAO,true", "REPOSICAO,false", "REGISTO_DIVERGENTE,true", "REGISTO_DIVERGENTE,false"})
    void nenhumNumeroSaiDuasVezesEHaSempreUmaSaida(String motivo, boolean desmentido) throws Exception {
        recuar(motivo.equals("REPOSICAO"), desmentido);
        for (var qual : Pen.values()) {
            por(qual);
            ligar();
            var s = situacao();
            assertThat(s.get("motivo").asString()).as("%s", qual).isEqualTo(motivo);
            assertThat(s.has("destinoIlegivel")).as("%s", qual).isEqualTo(qual == Pen.CORROMPIDO || qual == Pen.GRANDE_DEMAIS);
            boolean prova = motivo.equals("REPOSICAO") && !desmentido;
            assertThat(s.get("podeContinuar").asBoolean()).as("%s", qual).isEqualTo(prova);
            assertThat(s.path("soEncerrar").asString("")).as("%s", qual).isEqualTo(prova ? "" : desmentido ? "DESMENTIDO" : "SEM_PROVA");
            var r = decidir("CONTINUAR");
            if (prova) {
                assertThat(r.estado()).as("%s", qual).isEqualTo(204);
                assertThat(numero(fatura())).as("%s", qual).isEqualTo("FAT/2027/000006");
            } else {
                assertThat(r.codigo()).as("%s", qual).isEqualTo(SEM_PROVA);
                assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
                assertThat(decidir("ENCERRAR").estado()).as("%s", qual).isEqualTo(204);
                assertThat(numero(fatura())).as("%s", qual).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
            }
            parar();
        }
    }

    /** A pen só chegou depois de arrancar, e quem a ouviu primeiro foi a decisão, que se recusou. */
    @Test
    void aRecusaNaoDesfazOQueSeOuviu() throws Exception {
        recuarSemPen();
        var fora = pasta.resolve("fora");
        Files.move(fora, destino);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        Files.move(destino, fora);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThatThrownBy(() -> naBase(b -> b.execute("UPDATE restauro SET desmentido_em = NULL"))).hasMessageContaining("uma só vez");
        assertThatThrownBy(() -> naBase(b -> b.execute("UPDATE restauro SET desmentido_em = now()"))).hasMessageContaining("uma só vez");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }

    /** Só respondeu à primeira leitura, a do arranque: ninguém mais o torna a ouvir. */
    @Test
    void oQueSeOuviuAoArrancarFicaEscrito() throws Exception {
        recuar(false, true);
        base = novaBase(modelo); // já com o desmentido
        naBase(b -> {
            b.execute("SET session_replication_role = replica"); // como se este fosse o primeiro arranque
            return b.execute("DELETE FROM restauro");
        });
        escrever(ficheiroDoRegisto(), registo);
        Files.delete(mostrado());
        var leituras = new java.util.concurrent.atomic.AtomicInteger();
        var solta = new java.util.concurrent.CountDownLatch(1);
        pen.aoLer = () -> {
            if (leituras.incrementAndGet() == 1) return;
            try {
                solta.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        try {
            arrancar();
            assertThat(mostrado()).exists();
            assertThat(naBase(b -> b.fetchValue("SELECT desmentido_em IS NOT NULL FROM restauro")).toString()).isEqualTo("true");
            assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        } finally {
            pen.aoLer = () -> {};
            solta.countDown();
        }
    }

    private void recuarSemPen() throws Exception {
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        Files.move(destino, pasta.resolve("fora"));
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    /** Repor segunda vez troca a base onde isso ficou escrito. */
    @Test
    void reporOutraVezNaoOApaga() throws Exception {
        var copia = copia();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        escrever(ficheiroDoRegisto(), antigo);
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        parar();
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        Files.delete(mostrado()); // a marca da base também chega, sozinha
        relogio.agora = relogio.agora.plusSeconds(60);
        assertThat(ferramenta("", "repor", fora.resolve(copia.getFileName()).toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }

    private Path mostrado() {
        return Path.of(dados, "series", "mostrado.json");
    }

    /** Saíram cinco, a base e o registo voltaram a duas, o destino disse-o e a pen saiu. Fica parado. Devolve a cópia das duas. */
    private Path desmentidoESemPen() throws Exception {
        var copia = copia();
        registo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        noDestino = ler(ficheiroDoRegisto()); // o verdadeiro
        parar();
        escrever(ficheiroDoRegisto(), registo);
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        parar();
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        relogio.agora = relogio.agora.plusSeconds(60);
        return fora.resolve(copia.getFileName());
    }

    private void soEncerrar() {
        assertThat(situacao().get("situacao").asString()).isEqualTo("POR_CONFIRMAR");
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        // O ficheiro continua lá, como se o processo tivesse morrido logo a seguir à decisão: não obriga a outra.
        parar();
        ligar();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(numero(fatura())).endsWith("/000002");
    }

    /** A marca da base vai-se com a base. */
    @ParameterizedTest
    @CsvSource({"DROP TABLE restauro CASCADE", "DROP DATABASE"})
    void trocarUmaBaseQueNaoSeLeNaoOApaga(String avaria) throws Exception {
        var copia = desmentidoESemPen();
        if (avaria.equals("DROP DATABASE")) comoAdministrador("DROP DATABASE \"" + base + "\" WITH (FORCE)");
        else naBase(b -> b.execute(avaria));
        var r = ferramenta("", "repor", copia.toString());
        assertThat(r.codigo()).as(r.texto()).isZero();
        ligar();
        soEncerrar();
    }

    /** O registo local faltava quando o destino falou, e volta depois, antigo e sem a pen. */
    @Test
    void comORegistoEmFaltaTambemSeGuardaOQueODestinoMostrou() throws Exception {
        var copia = copiar();
        registo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        Files.delete(ficheiroDoRegisto());
        reporAMao(copia);
        admin = entrar("admin");
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_EM_FALTA");
        parar();
        Files.move(destino, pasta.resolve("fora"));
        escrever(ficheiroDoRegisto(), registo);
        ligar();
        soEncerrar();
    }

    /** O registo em falta, só por si, não desmente: com ele de volta, continua-se. Mas o que o destino disse fica guardado. */
    @Test
    void oRegistoEmFaltaNaoDesmente() throws Exception {
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        registo = ler(ficheiroDoRegisto());
        Files.delete(ficheiroDoRegisto());
        ligar();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        parar();
        var emCinco = novaBase(base);
        escrever(ficheiroDoRegisto(), registo);
        ligar();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000006");

        parar();
        Files.move(destino, pasta.resolve("fora"));
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);
        admin = entrar("admin");
        assertThat(emCinco).isNotEqualTo(base);
        soEncerrar();
    }

    /** Morreu entre o ficheiro e o COMMIT: a base não sabe de nada, e a pen já não está. */
    @Test
    void morrerEntreOFicheiroEACommitNaoOPerde() throws Exception {
        desmentidoESemPen();
        naBase(b -> {
            b.execute("SET session_replication_role = replica");
            return b.execute("DELETE FROM restauro");
        });
        ligar();
        assertThat(naBase(b -> b.fetchValue("SELECT desmentido_em IS NOT NULL FROM restauro")).toString()).isEqualTo("true");
        soEncerrar();
    }

    /** Se nem o ficheiro se consegue gravar, nada fica a meio, e não se numera. */
    @Test
    void semDiscoParaOGuardarNaoSeNumera() throws Exception {
        var copia = copiar();
        registo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        escrever(ficheiroDoRegisto(), registo);
        disco.falha = () -> true;
        reporAMao(copia);
        admin = entrar("admin");
        assertThat(emitir(fatura()).codigo()).isEqualTo(mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(mostrado()).doesNotExist();
        assertThat(contar("restauro")).isZero();
        disco.falha = () -> false;
        soEncerrar();
    }

    /** Já com tudo o que o destino mostrou, na base ou só no registo, deixa de contar sem ninguém o apagar. */
    @ParameterizedTest
    @CsvSource({"recente", "antiga"})
    void comORegistoCertoContinuaSe(String qual) throws Exception {
        var antiga = copia();
        emitir(3);
        ate(() -> ultimo() == 5);
        var recente = copia();
        var nas5 = ler(ficheiroDoRegisto());
        parar();
        var antigo = (ObjectNode) JsonMapper.shared().readTree(nas5);
        var fat = (ObjectNode) antigo.get("series").get("FAT/2027");
        fat.put("ultimo", 4);
        escrever(ficheiroDoRegisto(), JsonMapper.shared().writeValueAsBytes(antigo));
        ligar(); // e o destino desmente-o
        assertThat(mostrado()).exists();
        parar();
        escrever(ficheiroDoRegisto(), nas5);
        comoAdministrador("DROP DATABASE \"" + base + "\" WITH (FORCE)");
        relogio.agora = relogio.agora.plusSeconds(60);
        assertThat(ferramenta("", "repor", (qual.equals("recente") ? recente : antiga).toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000006");
    }

    /** Encerrou-se com prova, na mesma história: dessa série já não sai nenhum número. */
    @Test
    void umaSerieEncerradaJaNaoConta() throws Exception {
        var copia = copia();
        parar();
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        var json = JsonMapper.shared();
        var visto = (ObjectNode) json.readTree(ler(ficheiroDoRegisto()));
        ((ObjectNode) visto.get("series").get("FAT/2027")).put("ultimo", 9);
        escrever(mostrado(), json.writeValueAsBytes(java.util.Map.of("versao", 1, "instalacao", instalacao.id(), "registos", java.util.List.of(visto))));
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"''", "{\"versao\":", "{\"versao\":2,\"registos\":[]}", "null"})
    void umFicheiroQueNaoSePercebeNaoValeComoNadaMostrado(String conteudo) throws Exception {
        parar();
        Files.writeString(mostrado(), conteudo);
        ligar();
        soEncerrar();
    }

    /** Entre o ficheiro e a marca, com o servidor a andar: a venda também olha para ele. */
    @ParameterizedTest
    @CsvSource({"FAT/2027,5,false,true", "FAT/2027,2,true,true", "FAT/2026,0,false,true", "FAT/2027,2,false,false", "FAT/2027,1,false,false"})
    void aVendaConfereOQueODestinoMostrou(String serie, int numero, boolean outroDocumento, boolean desmente) throws Exception {
        var json = JsonMapper.shared();
        var visto = (ObjectNode) json.readTree(ler(ficheiroDoRegisto()));
        var fat = (ObjectNode) visto.get("series").get("FAT/2027").deepCopy();
        if (numero == 1) for (var h : new String[][] {{"hash", "hash"}, {"hashCompleto", "hash_completo"}})
            fat.put(h[0], naBase(b -> b.fetchValue("SELECT " + h[1] + " FROM fatura WHERE sequencia = 1")).toString());
        fat.put("ultimo", numero);
        if (outroDocumento) fat.put("hash", "0".repeat(64));
        ((ObjectNode) visto.get("series")).removeAll().set(serie, fat);
        escrever(mostrado(), json.writeValueAsBytes(java.util.Map.of("versao", 1, "instalacao", instalacao.id(), "registos", java.util.List.of(visto))));
        if (desmente) {
            assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
            soEncerrar();
        } else assertThat(numero(fatura())).isEqualTo("FAT/2027/000003");
    }

    /** Um erro de leitura passa: não se decide nada por causa dele. */
    @Test
    void umErroDeLeituraDoFicheiroNaoDesmente() throws Exception {
        parar();
        Files.createDirectory(mostrado());
        ligar();
        assertThat(emitir(fatura()).codigo()).isEqualTo(mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL);
        Files.delete(mostrado());
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000003");
        assertThat(contar("restauro")).isZero();
    }
}
