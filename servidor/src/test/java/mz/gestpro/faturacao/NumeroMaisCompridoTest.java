package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import mz.gestpro.nucleo.Talao;
import mz.gestpro.nucleo.TalaoLido;
import mz.gestprobd.tables.records.NotaCreditoRecord;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Uma base de ensaio que já encerrou séries tem os números mais compridos que podem sair: têm de se ler inteiros no papel. */
class NumeroMaisCompridoTest {
    private static final List<LinhaDeFatura> LINHAS = List.of(LinhaDeFatura.calcular(null, "Arroz", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, new BigDecimal("0.16"), null));

    /** O segundo é o limite da coluna: `proximo_numero` é integer. */
    @ParameterizedTest
    @ValueSource(strings = {"ENS-FAT-7F3K/2027/000001", "ENS-FAT-7F3K/2027/2147483647"})
    void saiInteiroNumaSoLinha(String numero) throws Exception {
        for (var d : documentos(numero)) {
            var linhas = linhasDoPdf(PdfDaFatura.gerar(d));
            assertThat(linhas).as("PDF").filteredOn(l -> l.texto.equals("Nº " + numero)).hasSize(1);
            if (d.especie() != Especie.FATURA) assertThat(linhas).as("PDF").anyMatch(l -> l.texto.equals("Refere-se à factura " + numero));
            assertThat(linhas).as("dentro da folha").allMatch(l -> l.esquerda >= Papel.MARGEM - 0.5f && l.direita <= Papel.MARGEM + Papel.LARGURA + 0.5f);

            for (int colunas : List.of(32, 42, 48)) {
                var talao = TalaoLido.de(TalaoFiscal.compor(d, false, false, false, List.of(), new Talao.Impressora(colunas, new Talao.PaginaDeCodigo("windows-1252", 16))), "windows-1252");
                assertThat(talao.maiorLinha()).isEqualTo(colunas);
                assertThat(talao.linhas()).as("talão de %s", colunas).contains("Nº " + numero);
                if (d.especie() != Especie.FATURA) assertThat(talao.linhas()).as("talão de %s", colunas).filteredOn(l -> l.endsWith(numero)).hasSize(2);
            }
        }
    }

    private static List<Documento<?>> documentos(String numero) {
        var fatura = PdfDaFaturaTest.cabecalho();
        fatura.setNumero(numero);
        var nota = new NotaCreditoRecord();
        nota.from(fatura.intoMap());
        nota.setFaturaNumero(numero);
        nota.setMotivo("Devolução");
        var daFatura = PdfDaFaturaTest.documento(fatura, LINHAS);
        return Stream.<Documento<?>>of(daFatura, new Documento<>(nota, daFatura.registos())).toList();
    }

    private record Linha(String texto, float esquerda, float direita) {}

    private static List<Linha> linhasDoPdf(byte[] pdf) throws Exception {
        var linhas = new ArrayList<Linha>();
        try (var documento = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String texto, List<TextPosition> letras) {
                    var ultima = letras.getLast();
                    linhas.add(new Linha(texto.replace('\u00a0', ' ').strip(), letras.getFirst().getXDirAdj(), ultima.getXDirAdj() + ultima.getWidthDirAdj()));
                }
            }.getText(documento);
        }
        return linhas;
    }
}
