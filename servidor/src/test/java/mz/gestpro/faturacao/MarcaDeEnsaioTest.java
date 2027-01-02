package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.Talao;
import mz.gestpro.nucleo.TalaoLido;
import mz.gestprobd.tables.records.FaturaRecord;
import mz.gestprobd.tables.records.NotaCreditoRecord;
import mz.gestprobd.tables.records.NotaDebitoRecord;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

/** A marca no papel de um documento de ensaio, que se decide só pelo número: nem a base nem a Licença entram aqui. */
class MarcaDeEnsaioTest {
    private static final String MARCA = "SEM VALOR FISCAL: DOCUMENTO DE ENSAIO", OUTRAS = TalaoFiscal.DE_TESTE + " · " + TalaoFiscal.SEGUNDA_VIA;
    private static final LinhaDeFatura LINHA = LinhaDeFatura.calcular(null, "Arroz", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, new BigDecimal("0.16"), null);

    @Test
    void oPdfDeCadaEspecieLevaAEmTodasAsFolhasENoTitulo() throws Exception {
        for (var d : documentos("ENS-", Collections.nCopies(120, LINHA))) {
            var pdf = PdfDaFatura.gerar(d);
            assertThat(titulo(pdf)).isEqualTo(d.designacao() + " " + d.texto("numero") + " (" + MARCA + ")");
            var folhas = folhas(pdf);
            assertThat(folhas).as(d.tipo()).hasSizeGreaterThan(2).allSatisfy(linhas -> {
                var marca = unica(linhas, MARCA);
                assertThat(marca.esquerda).as("à esquerda").isCloseTo(Papel.MARGEM, org.assertj.core.data.Offset.offset(1f));
                assertThat(linhas).filteredOn(l -> l != marca).as("na margem de cima, onde não há mais nada").allMatch(l -> l.topo > marca.fundo);
            });
        }
    }

    @Test
    void asTresMarcasLeemSeEmCadaFolhaENaoSeSobrepoem() throws Exception {
        for (var d : documentos("ENS-", Collections.nCopies(120, LINHA))) {
            var pdf = Papel.marcar(PdfDaFatura.gerar(d), OUTRAS);
            assertThat(titulo(pdf)).endsWith(" (" + MARCA + ") (" + OUTRAS + ")");
            assertThat(folhas(pdf)).as(d.tipo()).hasSizeGreaterThan(2).allSatisfy(linhas -> {
                Linha ensaio = unica(linhas, MARCA), outras = unica(linhas, OUTRAS);
                assertThat(outras.esquerda - ensaio.direita).as("há espaço entre elas").isGreaterThan(8);
                assertThat(outras.direita).isLessThanOrEqualTo(Papel.MARGEM + Papel.LARGURA + 0.5f);
                assertThat(List.of(ensaio.corpo, outras.corpo)).as("o tamanho da letra").allMatch(c -> c >= 7);
                assertThat(linhas).filteredOn(l -> l != ensaio && l != outras).allMatch(l -> l.topo > Math.max(ensaio.fundo, outras.fundo));
            });
        }
    }

    @Test
    void soASegundaViaContinuaNoTamanhoDela() throws Exception {
        var ensaio = Papel.marcar(PdfDaFatura.gerar(documentos("ENS-", List.of(LINHA)).getFirst()), TalaoFiscal.SEGUNDA_VIA);
        var normal = Papel.marcar(PdfDaFatura.gerar(documentos("", List.of(LINHA)).getFirst()), TalaoFiscal.SEGUNDA_VIA);
        assertThat(unica(folhas(ensaio).getFirst(), TalaoFiscal.SEGUNDA_VIA)).isEqualTo(unica(folhas(normal).getFirst(), TalaoFiscal.SEGUNDA_VIA));
    }

    @Test
    void oTalaoDeCadaEspecieLevaAEmDestaqueNoTopoENoFim() {
        for (var d : documentos("ENS-", List.of(LINHA)))
            for (int colunas : List.of(32, 42, 48)) {
                var t = TalaoLido.de(TalaoFiscal.compor(d, true, true, false, List.of(), impressora(colunas)), "windows-1252");
                var marca = "[negrito]" + centrado("SEM VALOR FISCAL:", colunas) + "\n" + centrado("DOCUMENTO DE ENSAIO", colunas) + "\n[normal]";
                assertThat(t.legivel()).as("%s, %s", d.tipo(), colunas).startsWith("[início][página 16]" + marca).endsWith("\n" + marca + "[corte]");
                assertThat(t.linhas()).filteredOn(l -> l.strip().equals("DOCUMENTO DE ENSAIO")).hasSize(2);
                assertThat(t.maiorLinha()).isEqualTo(colunas);
            }
    }

    /** O número de um papel é o que lá está escrito: só os nossos é que dizem de que natureza são. */
    @Test
    void semMarcaNumDocumentoNormalNemNumPapelComUmNumeroQueComecaPorEns() throws Exception {
        var todos = new ArrayList<>(documentos("", List.of(LINHA)));
        var papel = PdfDaFaturaTest.cabecalho();
        papel.setNumero("ENS-123");
        papel.setSerie(null);
        todos.add(PdfDaFaturaTest.documento(papel, List.of(LINHA)));
        for (var d : todos) {
            var pdf = PdfDaFatura.gerar(d);
            assertThat(titulo(pdf)).isEqualTo(d.designacao() + " " + d.texto("numero"));
            assertThat(folhas(pdf).getFirst()).noneMatch(l -> l.texto.contains("ENSAIO"));
            assertThat(TalaoLido.de(TalaoFiscal.compor(d, false, false, false, List.of(), impressora(42)), "windows-1252").corrido()).doesNotContain("ENSAIO");
        }
    }

    /**
     * O que o programa de antes da marca escrevia, em d808f96, para estes documentos. Calculou-se correndo este método nesse commit: se um
     * dia o PDF mudar de propósito, ou o PDFBox, substitui-se depois de o comparar com o anterior.
     */
    @Test
    void umDocumentoNormalSaiComoAntesDeHaverEstaMarca() throws Exception {
        var visto = new ArrayList<String>();
        for (var d : documentos("", Collections.nCopies(60, LINHA))) {
            var pdf = PdfDaFatura.gerar(d);
            visto.add(d.tipo() + " " + resumo(pdf) + " " + resumo(Papel.marcar(pdf, OUTRAS)));
        }
        assertThat(visto).containsExactly(
            "FATURA 11:d85432fb62d1fb7bcc475500ed098d0a8660fe7ac0185599b808484d42505dbd 19:5988eb44241c7eab5aa682c21780fd9cd1d1451977b12cbbd133ccdb76fc6aa2",
            "FATURA_RECIBO 11:076a49b892d18fb486e4403ab482dddbcaf1091091f28a14210f81dbb73973a8 19:487759024fd93ebd72b27827b6be003bd36d69efb78039aab47ee789f352d560",
            "NOTA_CREDITO 11:261f21fa9077dfdec9421e296d338e375032bc4e20dbde30ef586204e4ee8c89 19:f8908e31ea187ec03adbe953daf15e5dfd984835e96e01ad17252f985e835280",
            "NOTA_DEBITO 11:3b7321ca3ff16c7ace2af5991f135347d63dfc11c28a400dd62a585ece1b6364 19:d422aac0bf3734f5d01585a1dcbbcecc3bd2bb9aaedf8c8a9426b0890d1c90c3");
    }

    /** De tudo o que o ficheiro tem, já descomprimido: a compressão muda com o sistema. Fica de fora o índice, que leva o identificador ao acaso. */
    private static String resumo(byte[] pdf) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        int partes = 0;
        try (var d = Loader.loadPDF(pdf)) {
            for (var chave : d.getDocument().getXrefTable().keySet().stream().sorted().toList())
                if (d.getDocument().getObjectFromPool(chave).getObject() instanceof COSStream s && !COSName.XREF.equals(s.getCOSName(COSName.TYPE))) {
                    try (var octetos = s.createInputStream()) {
                        sha.update(octetos.readAllBytes());
                    }
                    partes++;
                }
        }
        return partes + ":" + HexFormat.of().formatHex(sha.digest());
    }

    private static String centrado(String texto, int colunas) {
        return " ".repeat((colunas - texto.length()) / 2) + texto;
    }

    private static Talao.Impressora impressora(int colunas) {
        return new Talao.Impressora(colunas, new Talao.PaginaDeCodigo("windows-1252", 16));
    }

    /** Factura, factura-recibo e as duas notas, que se referem a uma factura da outra natureza: conta o número próprio. */
    private static List<Documento<?>> documentos(String antes, List<LinhaDeFatura> linhas) {
        var fatura = fatura(antes + "FAT/2027/000001", "FATURA");
        var credito = new NotaCreditoRecord();
        credito.from(fatura.intoMap());
        credito.setNumero(antes + "NC-7F3K/2027/000001");
        credito.setMotivo("Devolução");
        var debito = new NotaDebitoRecord();
        debito.from(fatura.intoMap());
        debito.setNumero(antes + "ND/2027/000001");
        debito.setMotivo("Juros");
        for (var n : List.of(credito, debito)) n.set(org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("fatura_numero"), String.class), antes.isEmpty() ? "ENS-123" : "A/12");
        var registos = PdfDaFaturaTest.documento(fatura, linhas).registos();
        return List.of(new Documento<>(fatura, registos), new Documento<>(fatura(antes + "FR/2027/000001", "FATURA_RECIBO"), registos), new Documento<>(credito, registos), new Documento<>(debito, registos));
    }

    private static FaturaRecord fatura(String numero, String tipo) {
        var f = PdfDaFaturaTest.cabecalho();
        f.setSerie(UUID.randomUUID());
        f.setNumero(numero);
        f.setTipo(tipo);
        return f;
    }

    private static String titulo(byte[] pdf) throws Exception {
        try (var d = Loader.loadPDF(pdf)) {
            return d.getDocumentInformation().getTitle();
        }
    }

    /** Em pontos, a contar do topo da folha. */
    private record Linha(String texto, float esquerda, float direita, float topo, float fundo, float corpo) {}

    private static Linha unica(List<Linha> linhas, String texto) {
        assertThat(linhas).filteredOn(l -> l.texto.equals(texto)).as(texto).hasSize(1);
        return linhas.stream().filter(l -> l.texto.equals(texto)).findFirst().orElseThrow();
    }

    /** O texto de cada folha, com o sítio de cada linha. */
    private static List<List<Linha>> folhas(byte[] pdf) throws Exception {
        var folhas = new ArrayList<List<Linha>>();
        try (var documento = Loader.loadPDF(pdf)) {
            for (int i = 1; i <= documento.getNumberOfPages(); i++) {
                var linhas = new ArrayList<Linha>();
                var leitor = new PDFTextStripper() {
                    @Override
                    protected void writeString(String texto, List<TextPosition> letras) {
                        TextPosition a = letras.getFirst(), z = letras.getLast();
                        linhas.add(new Linha(texto.replace('\u00a0', ' ').strip(), a.getXDirAdj(), z.getXDirAdj() + z.getWidthDirAdj(), a.getYDirAdj() - a.getHeightDir(), a.getYDirAdj(), a.getFontSizeInPt()));
                    }
                };
                leitor.setStartPage(i);
                leitor.setEndPage(i);
                leitor.getText(documento);
                folhas.add(linhas);
            }
        }
        return folhas;
    }
}
