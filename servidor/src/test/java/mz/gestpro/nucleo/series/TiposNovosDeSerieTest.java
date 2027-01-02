package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.Series.Tipo;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Um tipo de série que um programa novo traz, numa base que um anterior já repôs ou encerrou. Aqui não se passa pelas
 * operações de Compras: numera-se pelo serviço {@link Series}, numa transacção do teste.
 */
class TiposNovosDeSerieTest extends CenarioDeReposicao {
    private static final List<String> NOVOS = List.of("REQ", "RFQ", "PC", "CP", "PAG");

    @Test
    void umTipoNovoDepoisDeEncerrarNaoNasceComOPrefixoSimples() throws Exception {
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000001");
        assertThat(numerar(Tipo.PEDIDO_COMPRA)).as("numa base que nunca encerrou").isEqualTo("PC/2027/000001");

        // Um computador novo, com a cópia que um programa de antes destes tipos deixou.
        parar();
        semOsTiposNovos();
        Files.delete(ficheiroDoRegisto());

        // Encerra-se como esse programa: o de hoje abre também os tipos que ele não conhecia, e por isso tiram-se outra vez, da base e do registo.
        arrancar();
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        parar();
        semOsTiposNovos();
        tirarDoRegisto();
        var sufixo = naBase(b -> b.fetchValue("SELECT substr(prefixo, 4) FROM serie_documento WHERE tipo = 'FATURA' AND ano = 2027 AND encerrada_em IS NULL")).toString();
        assertThat(sufixo).matches("-[2-9A-HJ-NP-Z]{4}");
        assertThat(naBase(b -> b.fetch("SELECT 1 FROM serie_documento WHERE tipo = 'PEDIDO_COMPRA'")).size()).isZero();

        arrancar();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(numerar(Tipo.PEDIDO_COMPRA)).isEqualTo("PC" + sufixo + "/2027/000001");
        assertThat(numerar(Tipo.CONTA_PAGAR, "2026-12-20T10:00:00Z")).as("também no ano anterior").isEqualTo("CP" + sufixo + "/2026/000001");
        assertThat(numero(fatura())).isEqualTo("FAT" + sufixo + "/2027/000001");
    }

    /** A cópia é de antes destes tipos e não conhece a série, mas o registo que ficou neste computador conhece-a. */
    @Test
    void umaCopiaDeAntesDestesTiposNaoVoltaADarUmNumeroQueORegistoConhece() {
        emitir(1);
        var copia = copiar();
        assertThat(numerar(Tipo.CONTA_PAGAR)).isEqualTo("CP/2027/000001");
        assertThat(noRegisto("CP/2027")).isEqualTo(1);
        repor(deAntes(copia));

        assertThatThrownBy(() -> numerar(Tipo.CONTA_PAGAR)).hasMessage(SERIES_POR_CONFIRMAR.name());
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numerar(Tipo.CONTA_PAGAR)).isEqualTo("CP/2027/000002");

        repor(copia);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numerar(Tipo.CONTA_PAGAR)).matches("CP-[2-9A-HJ-NP-Z]{4}/2027/000001");
    }

    private String deAntes(String copia) {
        parar();
        var actual = base;
        base = copia;
        semOsTiposNovos();
        base = actual;
        return copia;
    }

    private void semOsTiposNovos() {
        naBase(b -> {
            voltarAV23(b);
            return null;
        });
    }

    private void tirarDoRegisto() {
        try {
            var tudo = (ObjectNode) JsonMapper.shared().readTree(Files.readAllBytes(ficheiroDoRegisto()));
            var series = (ObjectNode) tudo.get("series");
            series.propertyNames().stream().filter(n -> NOVOS.contains(n.split("[-/]")[0])).toList().forEach(series::remove);
            Files.write(ficheiroDoRegisto(), JsonMapper.shared().writeValueAsBytes(tudo));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String numerar(Tipo tipo) {
        return numerar(tipo, relogio.agora.toString());
    }

    private String numerar(Tipo tipo, String data) {
        return new TransactionTemplate(peca(PlatformTransactionManager.class)).execute(t -> peca(Series.class).numerar(tipo, em(data)).texto());
    }
}
