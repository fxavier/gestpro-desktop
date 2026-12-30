package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA_LINHA;
import static mz.gestprobd.Tables.FATURA_PDF;
import static mz.gestprobd.Tables.NOTA_CREDITO_LINHA;
import static mz.gestprobd.Tables.NOTA_CREDITO_PDF;
import static mz.gestprobd.Tables.NOTA_DEBITO_LINHA;
import static mz.gestprobd.Tables.NOTA_DEBITO_PDF;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.Series;
import mz.gestprobd.Tables;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.TableRecord;
import org.jooq.impl.DSL;

/** Onde vive cada espécie de documento fiscal. As colunas comuns têm o mesmo nome em todas as tabelas. */
enum Especie {
    FATURA(Tables.FATURA, FATURA_LINHA, FATURA_PDF, "fatura", "Fatura", "faturas", Series.Tipo.FATURA, Series.Tipo.FATURA_RECIBO),
    NOTA_CREDITO(Tables.NOTA_CREDITO, NOTA_CREDITO_LINHA, NOTA_CREDITO_PDF, "nota", "NotaCredito", "notas-credito", Series.Tipo.NOTA_CREDITO),
    NOTA_DEBITO(Tables.NOTA_DEBITO, NOTA_DEBITO_LINHA, NOTA_DEBITO_PDF, "nota", "NotaDebito", "notas-debito", Series.Tipo.NOTA_DEBITO);

    final Table<? extends TableRecord<?>> tabela, linhas, pdfs;
    /** A coluna que liga as linhas e o PDF ao documento. */
    final String chave;
    /** O tipo de documento nos lançamentos da emissão. */
    final String documento;
    final String pasta;
    final List<Series.Tipo> series;

    Especie(Table<? extends TableRecord<?>> tabela, Table<? extends TableRecord<?>> linhas, Table<? extends TableRecord<?>> pdfs, String chave, String documento, String pasta, Series.Tipo... series) {
        this.tabela = tabela;
        this.linhas = linhas;
        this.pdfs = pdfs;
        this.chave = chave;
        this.documento = documento;
        this.pasta = pasta;
        this.series = List.of(series);
    }

    Field<UUID> dono() {
        return DSL.field(DSL.name(chave), UUID.class);
    }

    static Especie de(Table<?> tabela) {
        return Arrays.stream(values()).filter(e -> e.tabela.equals(tabela)).findFirst().orElseThrow();
    }

    static Especie de(TableRecord<?> cabecalho) {
        return de(cabecalho.getTable());
    }
}
