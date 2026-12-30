package mz.gestpro.nucleo.importacao;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Um .xlsx com o mínimo que o Excel escreve. A primeira folha do livro é a segunda do zip, como quando se trocam de ordem. */
public final class FicheiroExcel {
    private FicheiroExcel() {}

    public static byte[] com(String linhas, String... textosPartilhados) {
        return zip(partes("<sheetData>" + linhas + "</sheetData>", textosPartilhados));
    }

    static Map<String, String> partes(String folha, String... textosPartilhados) {
        var partes = new LinkedHashMap<String, String>();
        partes.put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
        partes.put("xl/workbook.xml", """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <sheets><sheet name="Dados" sheetId="7" r:id="rId2"/><sheet name="Notas" sheetId="1" r:id="rId1"/></sheets></workbook>""");
        partes.put("xl/_rels/workbook.xml.rels", """
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
            <Relationship Id="rId1" Type="t" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="t" Target="/xl/worksheets/sheet2.xml"/></Relationships>""");
        partes.put("xl/worksheets/sheet1.xml", folha("<sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>outra folha</t></is></c></row></sheetData>"));
        partes.put("xl/worksheets/sheet2.xml", folha(folha));
        if (textosPartilhados.length > 0) partes.put("xl/sharedStrings.xml", "<sst xmlns=\"m\"><si>" + String.join("</si><si>", textosPartilhados) + "</si></sst>");
        return partes;
    }

    private static String folha(String conteudo) {
        return "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" + conteudo + "</worksheet>";
    }

    /** Uma linha só de texto. */
    static String linha(int numero, String... celulas) {
        var xml = new StringBuilder("<row r=\"" + numero + "\">");
        for (int i = 0; i < celulas.length; i++)
            xml.append("<c r=\"").append((char) ('A' + i)).append(numero).append("\" t=\"inlineStr\"><is><t>").append(celulas[i]).append("</t></is></c>");
        return xml.append("</row>").toString();
    }

    static byte[] zip(Map<String, String> partes) {
        var saida = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(saida)) {
            for (var p : partes.entrySet()) {
                zip.putNextEntry(new ZipEntry(p.getKey()));
                zip.write(p.getValue().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return saida.toByteArray();
    }

    /** A folha com isto antes da raiz e dentro da primeira célula. */
    public static byte[] comPrologo(String prologo, String celula) {
        var partes = partes("<sheetData>" + linha(1, celula) + "</sheetData>");
        partes.computeIfPresent("xl/worksheets/sheet2.xml", (nome, folha) -> prologo + folha);
        return zip(partes);
    }

    /** Poucos KB que descomprimidos passam dos 50 MB. */
    public static byte[] bomba() {
        return zip(partes("<sheetData>" + linha(1, "nome") + "</sheetData>" + " ".repeat(51 * 1024 * 1024)));
    }
}
