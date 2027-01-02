package mz.gestpro.nucleo.exportacao;

import static mz.gestprobd.Tables.APURAMENTO_IVA;
import static mz.gestprobd.Tables.APURAMENTO_IVA_DECLARACAO;
import static mz.gestprobd.Tables.APURAMENTO_IVA_ESTORNO;
import static mz.gestprobd.Tables.APURAMENTO_IVA_LINHA;
import static mz.gestprobd.Tables.CATEGORIA_PRODUTO;
import static mz.gestprobd.Tables.CLIENTE;
import static mz.gestprobd.Tables.CONTA_BANCARIA;
import static mz.gestprobd.Tables.CONTA_PAGAR;
import static mz.gestprobd.Tables.CONTA_PAGAR_CANCELAMENTO;
import static mz.gestprobd.Tables.CONTA_PAGAR_DOCUMENTO;
import static mz.gestprobd.Tables.CONTA_PAGAR_IVA;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.DIARIO;
import static mz.gestprobd.Tables.EMPRESA;
import static mz.gestprobd.Tables.FECHO_PERIODO;
import static mz.gestprobd.Tables.FORNECEDOR;
import static mz.gestprobd.Tables.IMPORTACAO;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.NATUREZA;
import static mz.gestprobd.Tables.ORIGEM;
import static mz.gestprobd.Tables.PACOTE_TAXAS;
import static mz.gestprobd.Tables.PAGAMENTO_FORNECEDOR;
import static mz.gestprobd.Tables.PARTIDA;
import static mz.gestprobd.Tables.PRODUTO;
import static mz.gestprobd.Tables.REABERTURA_PERIODO;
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
import mz.gestpro.nucleo.NaturezaDaBase;
import org.jooq.Table;
import org.springframework.stereotype.Component;

@Component
class DadosDoNucleo implements DadosExportaveis {
    private final TitularDaInstalacao titular;
    private final NaturezaDaBase natureza;

    DadosDoNucleo(TitularDaInstalacao titular, NaturezaDaBase natureza) {
        this.titular = titular;
        this.natureza = natureza;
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
            new Ficheiro("taxas-pacotes", PACOTE_TAXAS, "Pacotes de taxas instalados. Sem aplicado_por, foi a renovação automática").sem(Map.of(PACOTE_TAXAS.FICHEIRO, "é o ficheiro que nós assinámos. As taxas de IVA que trouxe estão em taxas-de-iva")),
            new Ficheiro("contas-bancarias", CONTA_BANCARIA, "Contas bancárias e carteiras móveis"),
            new Ficheiro("plano-de-contas", CONTA_PGC, "Plano de contas"),
            new Ficheiro("diarios", DIARIO, "Diários da contabilidade"),
            new Ficheiro("lancamentos", LANCAMENTO, "Lançamentos contabilísticos"),
            new Ficheiro("lancamentos-partidas", PARTIDA, "Débitos e créditos de cada lançamento"),
            new Ficheiro("iva-apuramentos", APURAMENTO_IVA, "Apuramentos do IVA de cada mês"),
            new Ficheiro("iva-apuramentos-linhas", APURAMENTO_IVA_LINHA, "Contas e taxas de cada apuramento do IVA"),
            new Ficheiro("iva-apuramentos-estornos", APURAMENTO_IVA_ESTORNO, "Apuramentos do IVA que se desfizeram, e porquê"),
            new Ficheiro("iva-declaracoes", APURAMENTO_IVA_DECLARACAO, "Quando se entregou a declaração do IVA de cada mês"),
            new Ficheiro("periodos-fechos", FECHO_PERIODO, "Meses fechados. O balancete está em JSON"),
            new Ficheiro("periodos-reaberturas", REABERTURA_PERIODO, "Meses que se voltaram a abrir, e porquê"),
            new Ficheiro("contas-a-pagar", CONTA_PAGAR, "Dívidas a fornecedores. O que falta pagar é o valor menos os pagamentos, se não foi cancelada"),
            new Ficheiro("contas-a-pagar-iva", CONTA_PAGAR_IVA, "Base e IVA de cada taxa em cada conta a pagar"),
            new Ficheiro("contas-a-pagar-cancelamentos", CONTA_PAGAR_CANCELAMENTO, "Contas a pagar canceladas, e porquê"),
            new Ficheiro("contas-a-pagar-documentos", CONTA_PAGAR_DOCUMENTO, "Facturas de fornecedores registadas depois da dívida"),
            new Ficheiro("pagamentos-a-fornecedores", PAGAMENTO_FORNECEDOR, "Pagamentos a fornecedores"),
            new Ficheiro("series", SERIE_DOCUMENTO, "Séries de numeração"),
            new Ficheiro("series-natureza", NATUREZA, natureza.deEnsaio() ? NaturezaDaBase.MARCA + ". Nada do que aqui está serve de documento fiscal" : "Se as séries são de ensaio, sem valor fiscal").sem(Map.of(NATUREZA.UNICA, "não diz nada")),
            new Ficheiro("series-lacunas", SERIE_LACUNA, "Números que saíram e que um restauro perdeu"),
            new Ficheiro("restauros", RESTAURO, "Vezes em que se repôs uma cópia ou a numeração deixou de bater certo, e o que se decidiu"),
            new Ficheiro("importacoes", IMPORTACAO, "Ficheiros importados"),
            new Ficheiro("auditoria", REGISTO_AUDITORIA, "Quem mudou o quê. As colunas antes e depois estão em JSON. Sem autor, foi a renovação automática"));
    }

    @Override
    public Map<Table<?>, String> deFora() {
        return Map.of(REGISTO_EXTERNO, "identificadores internos da prova de numeração, que só servem neste Servidor");
    }
}
