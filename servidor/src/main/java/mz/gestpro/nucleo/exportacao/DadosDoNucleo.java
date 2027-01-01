package mz.gestpro.nucleo.exportacao;

import static mz.gestprobd.Tables.CATEGORIA_PRODUTO;
import static mz.gestprobd.Tables.CLIENTE;
import static mz.gestprobd.Tables.CONTA_BANCARIA;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.DIARIO;
import static mz.gestprobd.Tables.EMPRESA;
import static mz.gestprobd.Tables.FORNECEDOR;
import static mz.gestprobd.Tables.IMPORTACAO;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.ORIGEM;
import static mz.gestprobd.Tables.PACOTE_TAXAS;
import static mz.gestprobd.Tables.PARTIDA;
import static mz.gestprobd.Tables.PRODUTO;
import static mz.gestprobd.Tables.REGISTO_AUDITORIA;
import static mz.gestprobd.Tables.REGISTO_EXTERNO;
import static mz.gestprobd.Tables.RESTAURO;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static mz.gestprobd.Tables.SERIE_LACUNA;
import static mz.gestprobd.Tables.TAXA_IVA;
import static org.jooq.impl.DSL.val;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.DadosExportaveis;
import mz.gestpro.contratos.TitularDaInstalacao;
import mz.gestpro.contratos.TitularDaInstalacao.Titular;
import org.jooq.Table;
import org.springframework.stereotype.Component;

@Component
class DadosDoNucleo implements DadosExportaveis {
    private final TitularDaInstalacao titular;

    DadosDoNucleo(TitularDaInstalacao titular) {
        this.titular = titular;
    }

    @Override
    public List<Ficheiro> ficheiros() {
        var t = titular.titular();
        return List.of(
            new Ficheiro("empresa", EMPRESA, "A empresa. O nome e o NUIT vêm da Licença",
                List.of(val(t.map(Titular::nome).orElse(null), String.class).as("nome"), val(t.map(Titular::nuit).orElse(null), String.class).as("nuit")), Map.of(EMPRESA.UNICA, "não diz nada")),
            new Ficheiro("origem", ORIGEM, "Se estes dados são de teste, sem valor fiscal, ou verdadeiros").sem(Map.of(ORIGEM.UNICA, "não diz nada")),
            new Ficheiro("clientes", CLIENTE, "Clientes. Com um limite de crédito de 0,00 não há limite"),
            new Ficheiro("fornecedores", FORNECEDOR, "Fornecedores"),
            new Ficheiro("produtos", PRODUTO, "Produtos"),
            new Ficheiro("produtos-categorias", CATEGORIA_PRODUTO, "Categorias de produtos"),
            new Ficheiro("taxas-de-iva", TAXA_IVA, "Taxas de IVA e as datas em que vigoram"),
            new Ficheiro("taxas-pacotes", PACOTE_TAXAS, "Pacotes de taxas instalados").sem(Map.of(PACOTE_TAXAS.FICHEIRO, "é o ficheiro que nós assinámos. As taxas de IVA que trouxe estão em taxas-de-iva")),
            new Ficheiro("contas-bancarias", CONTA_BANCARIA, "Contas bancárias e carteiras móveis"),
            new Ficheiro("plano-de-contas", CONTA_PGC, "Plano de contas"),
            new Ficheiro("diarios", DIARIO, "Diários da contabilidade"),
            new Ficheiro("lancamentos", LANCAMENTO, "Lançamentos contabilísticos"),
            new Ficheiro("lancamentos-partidas", PARTIDA, "Débitos e créditos de cada lançamento"),
            new Ficheiro("series", SERIE_DOCUMENTO, "Séries de numeração"),
            new Ficheiro("series-lacunas", SERIE_LACUNA, "Números que saíram e que um restauro perdeu"),
            new Ficheiro("restauros", RESTAURO, "Vezes em que se repôs uma cópia ou a numeração deixou de bater certo, e o que se decidiu"),
            new Ficheiro("importacoes", IMPORTACAO, "Ficheiros importados"),
            new Ficheiro("auditoria", REGISTO_AUDITORIA, "Quem mudou o quê. As colunas antes e depois estão em JSON"));
    }

    @Override
    public Map<Table<?>, String> deFora() {
        return Map.of(REGISTO_EXTERNO, "identificadores internos da prova de numeração, que só servem neste Servidor");
    }
}
