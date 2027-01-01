package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** O Registo externo de séries também vai para o destino. Não prova, mas desmente (desenho, C.3; prova 3). */
class RegistoNoDestinoTest extends CenarioDeCopias {
    @BeforeEach
    void comCopias() {
        activarCopias();
    }

    private Path noDestinoORegisto() {
        return destino.resolve(Destino.REGISTO);
    }

    /** O último número que o destino conhece, ou zero. */
    private int ultimo() {
        if (Files.notExists(noDestinoORegisto())) return 0;
        var series = JsonMapper.shared().readTree(ler(noDestinoORegisto())).get("registo").get("series");
        return series.has("FAT/2027") ? series.get("FAT/2027").get("ultimo").asInt() : 0;
    }

    private String linha() {
        return situacao().get("series").valueStream().filter(l -> l.get("serie").asString().equals("FAT/2027")).findFirst().orElseThrow().toString();
    }

    @Test
    void cadaDocumentoActualizaACopiaEVeSeAoLado() {
        emitir(3);
        ate(() -> ultimo() == 3);
        assertThat(linha()).isEqualTo("{\"serie\":\"FAT/2027\",\"encerrada\":false,\"base\":3,\"registo\":3,\"destino\":3}");
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    @Test
    void semAPenVendeSeEQuandoElaVoltaACopiaApanhaOQueFalta() throws Exception {
        emitir(1);
        ate(() -> ultimo() == 1);
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        assertThat(emitir(2)).last().isEqualTo("FAT/2027/000003");
        assertThat(destino).as("nada se escreve onde a pen estava").doesNotExist();
        Files.move(fora, destino);
        assertThat(ultimo()).isEqualTo(1);
        peca(Vigia.class).verificar();
        ate(() -> ultimo() == 3);
    }

    /** Quem instala só tem esta data para saber que o serviço, e não a ferramenta, escreve numa pasta já usada. */
    @Test
    void aoArrancarComODestinoIgualSoMudaADataDoRegisto() throws Exception {
        emitir(1);
        ate(() -> ultimo() == 1);
        parar();
        var conteudo = ler(noDestinoORegisto());
        var antiga = FileTime.from(Instant.parse("2020-01-01T00:00:00Z"));
        Files.setLastModifiedTime(noDestinoORegisto(), antiga);
        arrancar();
        ate(() -> !data().equals(antiga));
        assertThat(ler(noDestinoORegisto())).isEqualTo(conteudo);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void seNaoConseguirMudarADataODestinoContaComoInacessivel(CapturedOutput registos) throws Exception {
        emitir(1);
        ate(() -> ultimo() == 1);
        parar();
        var antiga = FileTime.from(Instant.parse("2020-01-01T00:00:00Z"));
        Files.setLastModifiedTime(noDestinoORegisto(), antiga);
        pen.soDeLeitura = true;
        arrancar();
        ate(() -> registos.getAll().contains("não se copiou para o destino: DESTINO_INACESSIVEL"));
        assertThat(data()).isEqualTo(antiga);
        pen.soDeLeitura = false;
        peca(CopiadorDoRegisto.class).acordar();
        ate(() -> !data().equals(antiga));
    }

    private FileTime data() {
        try {
            return Files.getLastModifiedTime(noDestinoORegisto());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Um disco pendurado: a escrita no destino não volta, e vende-se na mesma. */
    @Test
    void umDestinoQueNaoRespondeNaoAtrasaAVenda() throws Exception {
        emitir(1);
        ate(() -> ultimo() == 1);
        var preso = new CountDownLatch(1);
        var solta = new CountDownLatch(1);
        pen.aoAbrir = () -> {
            preso.countDown();
            try {
                solta.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        try {
            emitir(1);
            assertThat(preso.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(emitir(3)).last().isEqualTo("FAT/2027/000005");
            assertThat(ultimo()).isEqualTo(1);
        } finally {
            pen.aoAbrir = () -> {};
            solta.countDown();
        }
        ate(() -> ultimo() == 5);
    }

    /** O disco inteiro voltou atrás (uma imagem, por exemplo): a base e o registo concordam um com o outro, e mentem os dois. */
    @Test
    void seODestinoEstaAFrenteORegistoLocalDeixaDeProvar() throws Exception {
        emitir(2);
        ate(() -> ultimo() == 2);
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);

        assertThat(emitir(fatura()).codigo()).as("o 3 já saiu").isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(linha()).isEqualTo("{\"serie\":\"FAT/2027\",\"encerrada\":false,\"base\":2,\"registo\":2,\"destino\":5}");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        peca(Vigia.class).verificar();
        assertThat(ultimo()).as("enquanto se decide, o destino guarda o que sabe").isEqualTo(5);

        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        ate(() -> new String(ler(noDestinoORegisto()), java.nio.charset.StandardCharsets.UTF_8).contains("FAT-"));
        parar();
        arrancar();
        assertThat(situacao().get("situacao").asString()).as("não volta a alarmar").isEqualTo("EM_DIA");
    }

    /** O destino conta uma história que esta base não conhece: encerra-se uma vez, e não outra a cada arranque. */
    @Test
    void depoisDeEncerrarContraOutraHistoriaODestinoNaoVoltaAAlarmar() throws Exception {
        emitir(2);
        ate(() -> ultimo() == 2);
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        parar();
        Files.delete(ficheiroDoRegisto());
        arrancar();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        numero(fatura());
        ate(() -> historiaNoDestino().equals(historia()));
        parar();
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);

        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        numero(fatura());
        ate(() -> historiaNoDestino().equals(historia()));
        parar();
        arrancar();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    private String historia() {
        return JsonMapper.shared().readTree(ler(ficheiroDoRegisto())).get("historia").asString();
    }

    private String historiaNoDestino() {
        return JsonMapper.shared().readTree(ler(noDestinoORegisto())).get("registo").get("historia").asString();
    }

    /** A pen estava fora ao arrancar, e já se numerou por cima: bloqueia assim que ela volta. */
    @Test
    void sePenVoltaComUmRegistoMaisRecenteBloqueiaNessaAltura() throws Exception {
        emitir(2);
        ate(() -> ultimo() == 2);
        var copia = copiar();
        var antigo = ler(ficheiroDoRegisto());
        emitir(3);
        ate(() -> ultimo() == 5);
        parar();
        var fora = pasta.resolve("fora");
        Files.move(destino, fora);
        escrever(ficheiroDoRegisto(), antigo);
        reporAMao(copia);
        assertThat(numero(fatura())).as("sem a pen, nada aqui o podia saber").isEqualTo("FAT/2027/000003");
        Files.move(fora, destino);
        peca(Vigia.class).verificar();
        ate(() -> situacao().get("situacao").asString().equals("POR_CONFIRMAR"));
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
    }

    /** Prova 3: nem copiado tal e qual, nem desembrulhado, o do destino serve de prova. */
    @Test
    void aCopiaDoDestinoNaoServeDeProva() throws Exception {
        emitir(2);
        ate(() -> ultimo() == 2);
        var copia = copia();
        emitir(1);
        ate(() -> ultimo() == 3);
        parar();
        escrever(ficheiroDoRegisto(), ler(noDestinoORegisto()));
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isZero();
        arrancar();
        admin = entrar("admin");
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        parar();
        Files.delete(ficheiroDoRegisto());
        arrancar();
        assertThat(decidir("CONTINUAR").codigo()).as("nem na falta dele").isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    /** Uma pen com lixo, ou de outra Instalação, não pode parar a loja. */
    @Test
    void umRegistoEstragadoNoDestinoNaoBloqueia() {
        emitir(1);
        ate(() -> ultimo() == 1);
        parar();
        for (var lixo : List.of("não é json", "{}", "{\"registo\":{\"versao\":1,\"instalacao\":\"GP-OUTRA\",\"historia\":\"6f0f3f3e-6c0c-4c57-9f0e-5a1a3b1b2c3d\",\"series\":{}}}")) {
            escrever(noDestinoORegisto(), lixo.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            arrancar();
            assertThat(situacao().get("situacao").asString()).as(lixo).isEqualTo("EM_DIA");
            assertThat(emitir(fatura()).estado()).isEqualTo(201);
            parar();
        }
    }
}
