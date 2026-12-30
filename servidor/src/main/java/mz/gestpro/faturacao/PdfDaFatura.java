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
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;

/** O documento que o cliente recebe. Mostra o que ficou gravado na emissão; não volta a fazer contas. */
final class PdfDaFatura {
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final float PEQUENA = 8, BASE = 9;
    private static final String[] TITULOS = {"Descrição", "Qtd.", "Preço", "Desc.", "IVA", "Incid.", "Valor IVA", "Total"};
    private static final float[] COLUNAS = {3, 1, 1.2f, 1, 0.9f, 1.2f, 1.2f, 1.3f};
    private static final String[] TITULOS_DO_RESUMO = {"Taxa", "Incidência", "Valor IVA"};
    private static final float[] COLUNAS_DO_RESUMO = {1, 2, 2};

    private final Papel papel;
    private final Documento<?> documento;

    private PdfDaFatura(Papel papel, Documento<?> documento) {
        this.papel = papel;
        this.documento = documento;
    }

    static byte[] gerar(Documento<?> documento) throws IOException {
        try (var papel = new Papel()) {
            return new PdfDaFatura(papel, documento).desenhar();
        }
    }

    private byte[] desenhar() throws IOException {
        var info = papel.documento.getDocumentInformation();
        info.setTitle(nome() + " " + documento.texto("numero"));
        info.setAuthor(documento.texto("emitente_nome"));
        info.setCreator("GestPro");
        info.setProducer("GestPro");
        papel.documento.getDocumentCatalog().setLanguage("pt-MZ");

        cabecalho();
        adquirenteEDocumento();
        if (documento.especie() != Especie.FATURA) {
            rotulo("Motivo");
            for (var paragrafo : documento.texto("motivo").split("\\R")) texto(paragrafo, TINTA);
        }
        titulo("Linhas");
        linhas();
        titulo("Resumo de IVA");
        resumo();
        totais();
        if (documento.especie() == Especie.FATURA && documento.texto("observacoes") != null) {
            rotulo("Observações");
            for (var paragrafo : documento.texto("observacoes").split("\\R")) texto(paragrafo, TINTA);
        }
        rotulo("Hash de integridade");
        texto(documento.texto("hash"), SUAVE);
        return papel.terminar(String.join("  ·  ", mencoes()));
    }

    private String nome() {
        return switch (Series.Tipo.valueOf(documento.tipo())) {
            case FATURA_RECIBO -> "Factura-Recibo";
            case NOTA_CREDITO -> "Nota de crédito";
            case NOTA_DEBITO -> "Nota de débito";
            default -> "Factura";
        };
    }

    private void cabecalho() throws IOException {
        float metade = LARGURA * 0.6f, direita = MARGEM + metade + 10, larguraDireita = LARGURA - metade - 10;
        float y = papel.paragrafo(documento.texto("emitente_nome"), MARGEM, papel.y, metade, 14, MARCA);
        y = papel.paragrafo("NUIT: " + documento.texto("emitente_nuit"), MARGEM, y, metade, PEQUENA, SUAVE);
        y = papel.paragrafo(documento.texto("emitente_morada"), MARGEM, y, metade, PEQUENA, SUAVE);
        if (documento.texto("emitente_contacto") != null) y = papel.paragrafo(documento.texto("emitente_contacto"), MARGEM, y, metade, PEQUENA, SUAVE);
        papel.texto(nome(), direita, papel.y, larguraDireita, 16, TINTA, true);
        papel.texto("Nº " + documento.texto("numero"), direita, papel.y - entrelinha(16), larguraDireita, PEQUENA, SUAVE, true);
        papel.y = y - 6;
        papel.rectangulo(MARGEM, papel.y, LARGURA, 2, MARCA, true);
        papel.y -= 18;
    }

    private void adquirenteEDocumento() throws IOException {
        float topo = papel.y, largura = (LARGURA - 12) / 2, util = largura - 16, x = MARGEM + 8, x2 = x + largura + 12;
        float y = papel.paragrafo("ADQUIRENTE", x, topo - 8, util, PEQUENA, SUAVE);
        y = papel.paragrafo(documento.texto("cliente_nome"), x, y, util, BASE, TINTA);
        y = papel.paragrafo("NUIT: " + documento.texto("cliente_nuit"), x, y, util, PEQUENA, TINTA);
        if (documento.texto("cliente_morada") != null) y = papel.paragrafo(documento.texto("cliente_morada"), x, y, util, PEQUENA, SUAVE);
        float y2 = papel.paragrafo("DOCUMENTO", x2, topo - 8, util, PEQUENA, SUAVE);
        var fatura = documento.especie() == Especie.FATURA ? null : documento.texto("fatura_numero");
        var segunda = documento.especie() == Especie.FATURA ? "Vencimento: " + dia(documento.instante("data_vencimento")) : fatura == null ? null : "Refere-se à factura " + fatura;
        for (var linha : Stream.of("Data de emissão: " + dia(documento.instante("data_emissao")), segunda, "Moeda: MZN", "Regime IVA: " + documento.texto("emitente_regime_iva")).filter(Objects::nonNull).toList())
            y2 = papel.paragrafo(linha, x2, y2, util, PEQUENA, TINTA);
        float altura = topo - Math.min(y, y2) + 4;
        papel.rectangulo(MARGEM, topo, largura, altura, LINHA, false);
        papel.rectangulo(MARGEM + largura + 12, topo, largura, altura, LINHA, false);
        papel.y = topo - altura;
    }

    private void linhas() throws IOException {
        cabecalhoDaTabela(TITULOS, COLUNAS);
        for (var l : documento.linhas()) {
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
            celulas(COLUNAS_DO_RESUMO, 1, numero(Documento.somar(taxa.getValue(), LinhaDeFatura::subtotal)), numero(Documento.somar(taxa.getValue(), LinhaDeFatura::iva)));
            fimDaLinha(altura);
        }
    }

    private void totais() throws IOException {
        papel.garantir(70);
        papel.y -= 10;
        total("Subtotal (incidência)", documento.valor("subtotal"), BASE);
        total("IVA", documento.valor("iva_total"), BASE);
        papel.rectangulo(MARGEM + LARGURA - 240, papel.y, 240, 1, TINTA, true);
        papel.y -= 4;
        total("Total", documento.valor("total"), 11);
        if (documento.especie() == Especie.FATURA && documento.valor("recebido_na_emissao").signum() > 0) total("Recebido", documento.valor("recebido_na_emissao"), BASE);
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
        return documento.linhas().stream().collect(Collectors.groupingBy(l -> percentagem(l.taxaIva()), LinkedHashMap::new, Collectors.toList()));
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
