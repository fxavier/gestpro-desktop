package mz.gestpro.faturacao;

import static mz.gestpro.faturacao.Papel.CABECALHO;
import static mz.gestpro.faturacao.Papel.LARGURA;
import static mz.gestpro.faturacao.Papel.LINHA;
import static mz.gestpro.faturacao.Papel.MARCA;
import static mz.gestpro.faturacao.Papel.MARGEM;
import static mz.gestpro.faturacao.Papel.SUAVE;
import static mz.gestpro.faturacao.Papel.TINTA;
import static mz.gestpro.faturacao.Papel.entrelinha;

import java.awt.Color;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import mz.gestpro.faturacao.Faturas.Fatura;
import mz.gestpro.nucleo.Maputo;

/** O documento que o cliente recebe. Mostra o que ficou gravado na emissão; não volta a fazer contas. */
final class PdfDaFatura {
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final float PEQUENA = 8, BASE = 9;
    private static final String[] TITULOS = {"Descrição", "Qtd.", "Preço", "Desc.", "IVA", "Incid.", "Valor IVA", "Total"};
    private static final float[] COLUNAS = {3, 1, 1.2f, 1, 0.9f, 1.2f, 1.2f, 1.3f};
    private static final String[] TITULOS_DO_RESUMO = {"Taxa", "Incidência", "Valor IVA"};
    private static final float[] COLUNAS_DO_RESUMO = {1, 2, 2};

    private final Papel papel;
    private final Fatura fatura;

    private PdfDaFatura(Papel papel, Fatura fatura) {
        this.papel = papel;
        this.fatura = fatura;
    }

    static byte[] gerar(Fatura fatura) throws IOException {
        try (var papel = new Papel()) {
            return new PdfDaFatura(papel, fatura).desenhar();
        }
    }

    private byte[] desenhar() throws IOException {
        var f = fatura.cabecalho();
        var info = papel.documento.getDocumentInformation();
        info.setTitle("Factura " + f.getNumero());
        info.setAuthor(f.getEmitenteNome());
        info.setCreator("GestPro");
        info.setProducer("GestPro");
        papel.documento.getDocumentCatalog().setLanguage("pt-MZ");

        cabecalho();
        adquirenteEDocumento();
        titulo("Linhas");
        linhas();
        titulo("Resumo de IVA");
        resumo();
        totais();
        if (f.getObservacoes() != null) {
            rotulo("Observações");
            for (var paragrafo : f.getObservacoes().split("\\R")) texto(paragrafo, TINTA);
        }
        rotulo("Hash de integridade");
        texto(f.getHash(), SUAVE);
        return papel.terminar(String.join("  ·  ", mencoes()));
    }

    private void cabecalho() throws IOException {
        var f = fatura.cabecalho();
        float metade = LARGURA * 0.6f, direita = MARGEM + metade + 10, larguraDireita = LARGURA - metade - 10;
        float y = papel.paragrafo(f.getEmitenteNome(), MARGEM, papel.y, metade, 14, MARCA);
        y = papel.paragrafo("NUIT: " + f.getEmitenteNuit(), MARGEM, y, metade, PEQUENA, SUAVE);
        y = papel.paragrafo(f.getEmitenteMorada(), MARGEM, y, metade, PEQUENA, SUAVE);
        if (f.getEmitenteContacto() != null) y = papel.paragrafo(f.getEmitenteContacto(), MARGEM, y, metade, PEQUENA, SUAVE);
        papel.texto("Factura", direita, papel.y, larguraDireita, 16, TINTA, true);
        papel.texto("Nº " + f.getNumero(), direita, papel.y - entrelinha(16), larguraDireita, PEQUENA, SUAVE, true);
        papel.y = y - 6;
        papel.rectangulo(MARGEM, papel.y, LARGURA, 2, MARCA, true);
        papel.y -= 18;
    }

    private void adquirenteEDocumento() throws IOException {
        var f = fatura.cabecalho();
        float topo = papel.y, largura = (LARGURA - 12) / 2, util = largura - 16, x = MARGEM + 8, x2 = x + largura + 12;
        float y = papel.paragrafo("ADQUIRENTE", x, topo - 8, util, PEQUENA, SUAVE);
        y = papel.paragrafo(f.getClienteNome(), x, y, util, BASE, TINTA);
        y = papel.paragrafo("NUIT: " + f.getClienteNuit(), x, y, util, PEQUENA, TINTA);
        if (f.getClienteMorada() != null) y = papel.paragrafo(f.getClienteMorada(), x, y, util, PEQUENA, SUAVE);
        float y2 = papel.paragrafo("DOCUMENTO", x2, topo - 8, util, PEQUENA, SUAVE);
        for (var linha : List.of("Data de emissão: " + dia(f.getDataEmissao()), "Vencimento: " + dia(f.getDataVencimento()), "Moeda: MZN", "Regime IVA: " + f.getEmitenteRegimeIva()))
            y2 = papel.paragrafo(linha, x2, y2, util, PEQUENA, TINTA);
        float altura = topo - Math.min(y, y2) + 4;
        papel.rectangulo(MARGEM, topo, largura, altura, LINHA, false);
        papel.rectangulo(MARGEM + largura + 12, topo, largura, altura, LINHA, false);
        papel.y = topo - altura;
    }

    private void linhas() throws IOException {
        cabecalhoDaTabela(TITULOS, COLUNAS);
        for (var l : fatura.linhas()) {
            float largura = largura(COLUNAS, 0);
            var descricao = papel.partir(l.descricao(), largura, PEQUENA);
            var motivo = l.motivoIsencao() == null ? List.<String>of() : papel.partir("Motivo de isenção: " + l.motivoIsencao(), largura, PEQUENA);
            // Os limites da API (500 caracteres em cada) garantem que uma linha cabe sempre numa folha.
            float altura = (descricao.size() + motivo.size()) * entrelinha(PEQUENA) + 6;
            if (papel.garantir(altura)) cabecalhoDaTabela(TITULOS, COLUNAS);
            float y = papel.y - 3;
            for (var texto : descricao) {
                papel.texto(texto, MARGEM + 3, y, largura, PEQUENA, TINTA, false);
                y -= entrelinha(PEQUENA);
            }
            for (var texto : motivo) {
                papel.texto(texto, MARGEM + 3, y, largura, PEQUENA, SUAVE, false);
                y -= entrelinha(PEQUENA);
            }
            celulas(COLUNAS, 1, numero(l.quantidade()), numero(l.precoUnitario()), numero(l.desconto()), percentagem(l.taxaIva()), numero(l.subtotal()), numero(l.iva()), numero(l.total()));
            fimDaLinha(altura);
        }
    }

    private void resumo() throws IOException {
        cabecalhoDaTabela(TITULOS_DO_RESUMO, COLUNAS_DO_RESUMO);
        for (var taxa : porTaxa().entrySet()) {
            float altura = entrelinha(PEQUENA) + 6;
            if (papel.garantir(altura)) cabecalhoDaTabela(TITULOS_DO_RESUMO, COLUNAS_DO_RESUMO);
            papel.texto(taxa.getKey(), MARGEM + 3, papel.y - 3, largura(COLUNAS_DO_RESUMO, 0), PEQUENA, TINTA, false);
            celulas(COLUNAS_DO_RESUMO, 1, numero(Faturas.somar(taxa.getValue(), LinhaDeFatura::subtotal)), numero(Faturas.somar(taxa.getValue(), LinhaDeFatura::iva)));
            fimDaLinha(altura);
        }
    }

    private void totais() throws IOException {
        var f = fatura.cabecalho();
        papel.garantir(70);
        papel.y -= 10;
        total("Subtotal (incidência)", f.getSubtotal(), BASE);
        total("IVA", f.getIvaTotal(), BASE);
        papel.rectangulo(MARGEM + LARGURA - 240, papel.y, 240, 1, TINTA, true);
        papel.y -= 4;
        total("Total", f.getTotal(), 11);
    }

    private void total(String nome, BigDecimal valor, float corpo) throws IOException {
        float x = MARGEM + LARGURA - 240;
        papel.texto(nome, x, papel.y, 100, corpo, TINTA, false);
        papel.texto("MZN " + numero(valor), x + 100, papel.y, 140, corpo, TINTA, true);
        papel.y -= entrelinha(corpo) + 4;
    }

    private void titulo(String texto) throws IOException {
        papel.garantir(70); // o título nunca fica sozinho no fundo da folha
        papel.y -= 12;
        papel.texto(texto, MARGEM, papel.y, LARGURA, 11, TINTA, false);
        papel.y -= entrelinha(11) + 4;
    }

    private void rotulo(String texto) throws IOException {
        papel.garantir(40);
        papel.y -= 12;
        texto(texto.toUpperCase(Locale.ROOT), SUAVE);
    }

    private void texto(String texto, Color cor) throws IOException {
        for (var linha : papel.partir(texto, LARGURA, PEQUENA)) {
            papel.garantir(entrelinha(PEQUENA));
            papel.texto(linha, MARGEM, papel.y, LARGURA, PEQUENA, cor, false);
            papel.y -= entrelinha(PEQUENA);
        }
    }

    private void cabecalhoDaTabela(String[] titulos, float[] colunas) throws IOException {
        float altura = entrelinha(PEQUENA) + 8;
        papel.rectangulo(MARGEM, papel.y, LARGURA, altura, CABECALHO, true);
        papel.y -= 1;
        papel.texto(titulos[0], MARGEM + 3, papel.y - 3, largura(colunas, 0), PEQUENA, TINTA, false);
        celulas(colunas, 1, Arrays.copyOfRange(titulos, 1, titulos.length));
        papel.y -= altura - 1;
    }

    private void celulas(float[] colunas, int primeira, String... textos) throws IOException {
        float x = MARGEM + 3;
        for (int i = 0; i < primeira; i++) x += largura(colunas, i) + 4;
        for (int i = 0; i < textos.length; i++) {
            float largura = largura(colunas, primeira + i);
            papel.texto(textos[i], x, papel.y - 3, largura, PEQUENA, TINTA, true);
            x += largura + 4;
        }
    }

    private void fimDaLinha(float altura) throws IOException {
        papel.y -= altura;
        papel.rectangulo(MARGEM, papel.y, LARGURA, 0.5f, LINHA, true);
    }

    /** Largura útil: 3 pontos de cada lado da tabela e 4 entre colunas. */
    private static float largura(float[] colunas, int i) {
        float soma = 0;
        for (var c : colunas) soma += c;
        return (LARGURA - 6 - 4 * (colunas.length - 1)) * colunas[i] / soma;
    }

    /** Pela ordem em que as taxas aparecem nas linhas. */
    private LinkedHashMap<String, List<LinhaDeFatura>> porTaxa() {
        return fatura.linhas().stream().collect(Collectors.groupingBy(l -> percentagem(l.taxaIva()), LinkedHashMap::new, Collectors.toList()));
    }

    private List<String> mencoes() {
        var taxas = porTaxa().keySet();
        return List.of(
            taxas.stream().allMatch("0%"::equals) ? "Isento de IVA nos termos do Código do IVA." : "IVA incluído às taxas indicadas (" + String.join(", ", taxas) + ").",
            "Documento processado por programa informático.",
            "Documento emitido nos termos do Código do IVA (Moçambique).");
    }

    static String percentagem(BigDecimal taxa) {
        return taxa.movePointRight(2).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    /** Como o gespro: duas casas, vírgula, e espaço nos milhares só a partir de cinco algarismos. */
    static String numero(BigDecimal valor) {
        var simbolos = new DecimalFormatSymbols(Locale.ROOT);
        simbolos.setDecimalSeparator(',');
        simbolos.setGroupingSeparator('\u00a0');
        var formato = new DecimalFormat(valor.abs().compareTo(new BigDecimal("9999.995")) < 0 ? "0.00" : "#,##0.00", simbolos);
        formato.setRoundingMode(RoundingMode.HALF_UP);
        return formato.format(valor);
    }

    private static String dia(Instant instante) {
        return DIA.format(Maputo.dia(instante));
    }
}
