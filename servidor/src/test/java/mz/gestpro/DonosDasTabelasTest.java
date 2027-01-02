package mz.gestpro;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Map;
import java.util.TreeSet;
import mz.gestprobd.DefaultSchema;
import mz.gestprobd.Tables;
import org.junit.jupiter.api.Test;

/** Nenhum módulo lê ou escreve as tabelas de outro: pede ao dono, pelas suas interfaces. */
class DonosDasTabelasTest {
    static final Map<String, String> DONOS = Map.ofEntries(
        entry("licenca_revisao", "licenciamento"),
        entry("relogio", "licenciamento"),
        entry("desbloqueio_aplicado", "licenciamento"),
        entry("modulo_desligado", "licenciamento"),
        entry("periodo_provisorio", "licenciamento"),
        entry("renovacao", "licenciamento"),
        entry("utilizador", "identidade"),
        entry("falha_entrada", "identidade"),
        entry("permissao", "identidade"),
        entry("papel", "identidade"),
        entry("papel_permissao", "identidade"),
        entry("utilizador_papel", "identidade"),
        entry("sessao", "identidade"),
        entry("codigo_recuperacao", "identidade"),
        entry("registo_acesso", "identidade"),
        entry("posto", "identidade"),
        entry("codigo_emparelhamento", "identidade"),
        entry("pin", "identidade"),
        entry("empresa", "nucleo"),
        entry("cliente", "nucleo"),
        entry("taxa_iva", "nucleo"),
        entry("pacote_taxas", "nucleo"),
        entry("produto", "nucleo"),
        entry("serie_documento", "nucleo"),
        entry("serie_lacuna", "nucleo"),
        entry("restauro", "nucleo"),
        entry("registo_externo", "nucleo"),
        entry("conta_pgc", "nucleo"),
        entry("diario", "nucleo"),
        entry("lancamento", "nucleo"),
        entry("partida", "nucleo"),
        entry("categoria_produto", "nucleo"),
        entry("armazem", "inventario"),
        entry("saldo_stock", "inventario"),
        entry("movimento_stock", "inventario"),
        entry("contagem_stock", "inventario"),
        entry("contagem_stock_item", "inventario"),
        entry("terminal_pos", "caixa"),
        entry("sessao_caixa", "caixa"),
        entry("movimento_caixa", "caixa"),
        entry("fornecedor", "nucleo"),
        entry("conta_bancaria", "nucleo"),
        entry("registo_auditoria", "nucleo"),
        entry("importacao", "nucleo"),
        entry("origem", "nucleo"),
        entry("natureza", "nucleo"),
        entry("apuramento_iva", "nucleo"),
        entry("apuramento_iva_linha", "nucleo"),
        entry("apuramento_iva_estorno", "nucleo"),
        entry("apuramento_iva_declaracao", "nucleo"),
        entry("fecho_periodo", "nucleo"),
        entry("reabertura_periodo", "nucleo"),
        entry("conta_pagar", "nucleo"),
        entry("conta_pagar_iva", "nucleo"),
        entry("conta_pagar_cancelamento", "nucleo"),
        entry("conta_pagar_documento", "nucleo"),
        entry("pagamento_fornecedor", "nucleo"),
        entry("circuito_aprovacao", "compras"),
        entry("circuito_nivel", "compras"),
        entry("circuito_aprovador", "compras"),
        entry("requisicao_compra", "compras"),
        entry("requisicao_compra_linha", "compras"),
        entry("cotacao_compra", "compras"),
        entry("cotacao_compra_linha", "compras"),
        entry("cotacao_compra_fornecedor", "compras"),
        entry("cotacao_compra_resposta", "compras"),
        entry("pedido_compra", "compras"),
        entry("pedido_compra_linha", "compras"),
        entry("aprovacao_nivel", "compras"),
        entry("aprovacao_aprovador", "compras"),
        entry("aprovacao_decisao", "compras"),
        entry("recepcao_compra", "compras"),
        entry("recepcao_compra_linha", "compras"),
        entry("nota_credito", "faturacao"),
        entry("nota_credito_linha", "faturacao"),
        entry("nota_credito_liquidacao", "faturacao"),
        entry("nota_credito_cancelamento", "faturacao"),
        entry("nota_credito_pdf", "faturacao"),
        entry("nota_debito", "faturacao"),
        entry("nota_debito_linha", "faturacao"),
        entry("nota_debito_cancelamento", "faturacao"),
        entry("nota_debito_pdf", "faturacao"),
        entry("recebimento", "faturacao"),
        entry("recebimento_anulacao", "faturacao"),
        entry("terminal_armazem", "vendaspos"),
        entry("sessao_pos", "vendaspos"),
        entry("venda", "vendaspos"),
        entry("venda_linha", "vendaspos"),
        entry("venda_pagamento", "vendaspos"),
        entry("venda_devolucao", "vendaspos"),
        entry("chave_das_copias", "copias"),
        entry("copia_config", "copias"),
        entry("copia", "copias"),
        entry("fatura", "faturacao"),
        entry("fatura_linha", "faturacao"),
        entry("fatura_pdf", "faturacao"),
        entry("impressao", "faturacao"),
        entry("impressao_resultado", "faturacao"));

    @Test
    void todasAsTabelasTemDono() {
        assertThat(DefaultSchema.DEFAULT_SCHEMA.getTables().stream().map(t -> t.getName())).containsExactlyInAnyOrderElementsOf(DONOS.keySet());
    }

    @Test
    void soODonoUsaCadaTabela() {
        assertThat(intrusoes(new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests()).importPackages("mz.gestpro"))).isEmpty();
    }

    /** Esta própria classe de teste usa uma tabela que não é sua: prova que a regra apanha o caso. */
    @Test
    void usarATabelaDeOutroEDetectado() {
        assertThat(Tables.SESSAO.getName()).isEqualTo("sessao");
        assertThat(intrusoes(new ClassFileImporter().importClasses(DonosDasTabelasTest.class))).anyMatch(i -> i.endsWith("sessao"));
    }

    private static TreeSet<String> intrusoes(JavaClasses classes) {
        var encontradas = new TreeSet<String>();
        for (var classe : classes) {
            var resto = classe.getPackageName().substring("mz.gestpro".length());
            var modulo = resto.isEmpty() ? "" : resto.substring(1).split("\\.")[0];
            var usadas = new TreeSet<String>();
            for (var acesso : classe.getFieldAccessesFromSelf())
                if (acesso.getTargetOwner().getName().equals("mz.gestprobd.Tables")) usadas.add(acesso.getName().toLowerCase());
            for (var dependencia : classe.getDirectDependenciesFromSelf())
                for (var tabela : DefaultSchema.DEFAULT_SCHEMA.getTables()) {
                    var alvo = dependencia.getTargetClass().getName();
                    if (alvo.equals(tabela.getClass().getName()) || alvo.equals(tabela.getRecordType().getName())) usadas.add(tabela.getName());
                }
            for (var tabela : usadas)
                if (!modulo.equals(DONOS.get(tabela))) encontradas.add(classe.getName() + " usa " + tabela);
        }
        return encontradas;
    }
}
