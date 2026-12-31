package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import mz.gestpro.nucleo.Formatos;
import mz.gestprobd.tables.records.FaturaRecord;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PdfDaFaturaTest {
    private record Lido(String texto, int folhas) {}

    /** Todo o texto da folha, por ordem, é o do modelo do gespro: nem falta nem sobra nada. */
    @Test
    void conteudoIgualAoDoGespro() throws Exception {
        int comparados = 0;
        for (var p : JsonMapper.shared().readTree(getClass().getResourceAsStream("/paridade/fatura-4362766.json")).get("passos")) {
            if (p.has("recusa")) continue;
            exigirIgualAoDoGespro(PdfDaFatura.gerar(fatura(p)), p);
            comparados++;
        }
        assertThat(comparados).isEqualTo(13);
    }

    static void exigirIgualAoDoGespro(byte[] pdf, JsonNode passo) throws Exception {
        var lido = ler(pdf);
        assertThat(lido.folhas).isEqualTo(1);
        assertThat(lido.texto).as(passo.get("nome").asString()).isEqualTo(semEspacos(esperado(passo).replace("🧾", "?")));
    }

    @Test
    void osTextosMaioresPassamParaAFolhaSeguinteSemPerderNada() throws Exception {
        var linhas = Collections.nCopies(200, LinhaDeFatura.calcular(null, "W".repeat(500), new BigDecimal("9999999999"), new BigDecimal("0.01"), BigDecimal.ZERO, BigDecimal.ZERO, "M".repeat(500)));
        var f = cabecalho();
        f.setObservacoes("ø\n".repeat(500));
        var lido = ler(PdfDaFatura.gerar(documento(f, linhas)));
        assertThat(lido.folhas).isGreaterThan(100);
        assertThat(lido.texto.chars().filter(c -> c == 'W').count()).isEqualTo(200 * 500);
        assertThat(lido.texto.chars().filter(c -> c == 'ø').count()).isEqualTo(500);
        assertThat(lido.texto.split("99999999,99", -1)).hasSize(200 * 2 + 1); // a incidência e o total de cada linha
        assertThat(lido.texto).contains("1/" + lido.folhas, lido.folhas + "/" + lido.folhas);
    }

    @Test
    void oQueALetraNaoTemSaiComoInterrogacao() throws Exception {
        var linha = LinhaDeFatura.calcular(null, "Pão 🍞 \u0007 fi\tç 中", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO, new BigDecimal("0.16"), null);
        assertThat(ler(PdfDaFatura.gerar(documento(cabecalho(), List.of(linha)))).texto).contains("Pão??fiç?1,00");
    }

    @Test
    void ondeOsNumerosMudamDeFeitio() {
        assertThat(List.of("0", "0.005", "9999.99", "9999.994", "9999.995", "1234567.8")).extracting(v -> Formatos.numero(new BigDecimal(v)))
            .containsExactly("0,00", "0,01", "9999,99", "9999,99", "10\u00a0000,00", "1\u00a0234\u00a0567,80");
        assertThat(Formatos.percentagem(new BigDecimal("0.165000"))).isEqualTo("16.5%");
    }

    private static Documento<FaturaRecord> fatura(JsonNode p) {
        var d = p.get("documento");
        var f = new FaturaRecord();
        f.setTipo("FATURA");
        f.setRecebidoNaEmissao(BigDecimal.ZERO);
        f.setNumero(texto(d, "numero"));
        f.setDataEmissao(Instant.parse(texto(p, "dataEmissao")));
        f.setDataVencimento(Instant.parse("%3$s-%2$s-%1$sT10:00:00Z".formatted((Object[]) texto(d, "dataVencimento").split("/"))));
        f.setSubtotal(new BigDecimal(texto(p, "subtotal")));
        f.setIvaTotal(new BigDecimal(texto(p, "ivaTotal")));
        f.setTotal(new BigDecimal(texto(p, "total")));
        f.setObservacoes(texto(d, "observacoes"));
        f.setEmitenteNome(texto(d.get("emitente"), "nome"));
        f.setEmitenteNuit(texto(d.get("emitente"), "nuit"));
        f.setEmitenteMorada(texto(d.get("emitente"), "morada"));
        f.setEmitenteContacto(texto(d.get("emitente"), "contacto"));
        f.setEmitenteRegimeIva(texto(d.get("emitente"), "regimeIva"));
        f.setClienteNome(texto(d.get("adquirente"), "nome"));
        f.setClienteNuit(texto(d.get("adquirente"), "nuit"));
        f.setClienteMorada(texto(d.get("adquirente"), "morada"));
        f.setHash(texto(p, "hash"));
        var linhas = new ArrayList<LinhaDeFatura>();
        for (var l : p.get("linhas"))
            linhas.add(LinhaDeFatura.calcular(null, texto(l, "descricao"), new BigDecimal(texto(l, "quantidade")), new BigDecimal(texto(l, "precoUnitario")), new BigDecimal(texto(l, "desconto")),
                new BigDecimal(texto(l, "taxaIva")), texto(l, "motivoIsencao")));
        return documento(f, linhas);
    }

    private static Documento<FaturaRecord> documento(FaturaRecord cabecalho, List<LinhaDeFatura> linhas) {
        return new Documento<>(cabecalho, Faturas.registos(null, linhas, Map.of()));
    }

    private static FaturaRecord cabecalho() {
        var passos = JsonMapper.shared().readTree(PdfDaFaturaTest.class.getResourceAsStream("/paridade/fatura-4362766.json")).get("passos");
        return fatura(passos.valueStream().filter(p -> !p.has("recusa")).findFirst().orElseThrow()).cabecalho();
    }

    private static String esperado(JsonNode p) {
        JsonNode d = p.get("documento"), e = d.get("emitente"), a = d.get("adquirente"), t = d.get("totais");
        var s = new StringBuilder();
        s.append(texto(e, "nome")).append("NUIT:").append(texto(e, "nuit")).append(ou(e, "morada")).append(ou(e, "contacto"))
            .append(texto(d, "designacao")).append("Nº").append(texto(d, "numero"))
            .append("ADQUIRENTE").append(texto(a, "nome")).append("NUIT:").append(texto(a, "nuit")).append(ou(a, "morada"))
            .append("DOCUMENTO").append("Data de emissão:").append(diaEmMaputo(p)).append("Vencimento:").append(texto(d, "dataVencimento"))
            .append("Moeda:").append(texto(d, "moeda")).append("Regime IVA:").append(texto(e, "regimeIva"))
            .append("Linhas").append("Descrição Qtd. Preço Desc. IVA Incid. Valor IVA Total");
        for (int i = 0; i < d.get("linhas").size(); i++) {
            var l = d.get("linhas").get(i);
            s.append(texto(l, "descricao"));
            if (!l.get("motivoIsencao").isNull()) s.append("Motivo de isenção:").append(texto(l, "motivoIsencao"));
            // Diferença esperada: o gespro arredonda a quantidade a duas casas, e a conta deixava de bater.
            s.append(Formatos.quantidade(new BigDecimal(texto(p.get("linhas").get(i), "quantidade"))));
            for (var campo : List.of("precoUnitario", "desconto", "taxaIvaPercent", "incidencia", "iva", "total")) s.append(texto(l, campo));
        }
        s.append("Resumo de IVA").append("Taxa Incidência Valor IVA");
        for (var r : d.get("resumoIva")) s.append(texto(r, "taxaPercent")).append(texto(r, "incidencia")).append(texto(r, "iva"));
        s.append("Subtotal (incidência) MZN").append(texto(t, "subtotal")).append("IVA MZN").append(texto(t, "ivaTotal")).append("Total MZN").append(texto(t, "total"));
        if (texto(d, "observacoes") != null) s.append("OBSERVAÇÕES").append(texto(d, "observacoes"));
        s.append("HASH DE INTEGRIDADE").append(texto(d, "hashIntegridade"));
        for (int i = 0; i < d.get("mencoesLegais").size(); i++) s.append(i > 0 ? "·" : "").append(d.get("mencoesLegais").get(i).asString());
        return s.append("1/1").toString();
    }

    /** Diferença esperada: o gespro escreve o dia em UTC. */
    private static String diaEmMaputo(JsonNode p) {
        var data = Instant.parse(texto(p, "dataEmissao")).plusSeconds(2 * 3600).toString();
        return data.substring(8, 10) + "/" + data.substring(5, 7) + "/" + data.substring(0, 4);
    }

    private static Lido ler(byte[] pdf) throws Exception {
        try (var documento = Loader.loadPDF(pdf)) {
            return new Lido(semEspacos(new PDFTextStripper().getText(documento)), documento.getNumberOfPages());
        }
    }

    private static String semEspacos(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("[\\s\u00a0\\u2028\\u2029]+", "").replaceAll("\\p{Cc}", "?");
    }

    private static String texto(JsonNode n, String campo) {
        return n.get(campo).isNull() ? null : n.get(campo).asString();
    }

    private static String ou(JsonNode n, String campo) {
        return n.get(campo).isNull() ? "" : texto(n, campo);
    }
}
