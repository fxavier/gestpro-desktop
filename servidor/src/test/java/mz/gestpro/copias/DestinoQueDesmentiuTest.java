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
        relogio.agora = relogio.agora.plusSeconds(60);
        assertThat(ferramenta("", "repor", fora.resolve(copia.getFileName()).toString()).codigo()).isZero();
        ligar();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
    }
}
