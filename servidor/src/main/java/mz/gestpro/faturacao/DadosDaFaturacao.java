package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.FATURA_LINHA;
import static mz.gestprobd.Tables.FATURA_PDF;
import static mz.gestprobd.Tables.IMPRESSAO;
import static mz.gestprobd.Tables.IMPRESSAO_RESULTADO;
import static mz.gestprobd.Tables.NOTA_CREDITO;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_CREDITO_LINHA;
import static mz.gestprobd.Tables.NOTA_CREDITO_LIQUIDACAO;
import static mz.gestprobd.Tables.NOTA_CREDITO_PDF;
import static mz.gestprobd.Tables.NOTA_DEBITO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_DEBITO_LINHA;
import static mz.gestprobd.Tables.NOTA_DEBITO_PDF;
import static mz.gestprobd.Tables.RECEBIMENTO;
import static mz.gestprobd.Tables.RECEBIMENTO_ANULACAO;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mz.gestpro.contratos.DadosExportaveis;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class DadosDaFaturacao implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("facturas", FATURA, "Facturas e facturas-recibo. As que não têm série são de contingência: passadas em papel, com o número do papel"),
            new Ficheiro("facturas-linhas", FATURA_LINHA, "Linhas das facturas"),
            new Ficheiro("facturas-pdf", FATURA_PDF, "SHA-256 do PDF guardado de cada factura"),
            new Ficheiro("notas-de-credito", NOTA_CREDITO, "Notas de crédito. Os valores são positivos, como no documento"),
            new Ficheiro("notas-de-credito-linhas", NOTA_CREDITO_LINHA, "Linhas das notas de crédito"),
            new Ficheiro("notas-de-credito-liquidacoes", NOTA_CREDITO_LIQUIDACAO, "O que se abateu na factura ou se devolveu de cada nota de crédito"),
            new Ficheiro("notas-de-credito-cancelamentos", NOTA_CREDITO_CANCELAMENTO, "Notas de crédito canceladas"),
            new Ficheiro("notas-de-credito-pdf", NOTA_CREDITO_PDF, "SHA-256 do PDF guardado de cada nota de crédito"),
            new Ficheiro("notas-de-debito", NOTA_DEBITO, "Notas de débito"),
            new Ficheiro("notas-de-debito-linhas", NOTA_DEBITO_LINHA, "Linhas das notas de débito"),
            new Ficheiro("notas-de-debito-cancelamentos", NOTA_DEBITO_CANCELAMENTO, "Notas de débito canceladas"),
            new Ficheiro("notas-de-debito-pdf", NOTA_DEBITO_PDF, "SHA-256 do PDF guardado de cada nota de débito"),
            new Ficheiro("recebimentos", RECEBIMENTO, "O que se recebeu de facturas e notas de débito depois de emitidas. O que se recebeu ao emitir está na factura"),
            new Ficheiro("recebimentos-anulacoes", RECEBIMENTO_ANULACAO, "Recebimentos anulados"),
            new Ficheiro("impressoes", IMPRESSAO, "Impressões e entregas de PDF de cada documento fiscal"),
            new Ficheiro("impressoes-resultados", IMPRESSAO_RESULTADO, "Se cada impressão saiu"));
    }

    @Override
    public void pdfs(DSLContext bd, Consumer<Pdf> cada) {
        var sha256 = field(name("pdf", "sha256"), byte[].class);
        var numero = field(name("documento", "numero"), String.class);
        var id = field(name("documento", "id"), UUID.class);
        for (var e : Especie.values()) {
            var pasta = "documentos/" + switch (e) {
                case FATURA -> "facturas";
                case NOTA_CREDITO -> "notas-de-credito";
                case NOTA_DEBITO -> "notas-de-debito";
            } + "/";
            try (var guardados = bd.select(id, numero, sha256).from(e.pdfs.as("pdf")).join(e.tabela.as("documento")).on(id.eq(field(name("pdf", e.chave), UUID.class))).fetchSize(1000).fetchLazy()) {
                for (var r : guardados) cada.accept(new Pdf(pasta + r.value2().replace('/', '-') + ".pdf", PdfsDasFaturas.caminho(e, r.value1()), r.value3()));
            }
        }
    }
}
