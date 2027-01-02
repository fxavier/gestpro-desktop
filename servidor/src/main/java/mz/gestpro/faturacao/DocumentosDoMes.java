package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Csv;
import mz.gestpro.contratos.Descarga;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.NaturezaDaBase;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.Record5;
import org.jooq.Result;
import org.jooq.Select;
import org.jooq.SelectSeekStep3;
import org.jooq.Table;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** O que se emitiu num mês, para conferir e para o ficheiro mensal da AT, cujo formato ainda não se conhece. */
@RestController
@RequestMapping("/api/v1/faturacao")
class DocumentosDoMes {
    record BasePorTaxa(String taxaIva, String base, String iva) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DocumentoDoMes(UUID id, String tipo, String numero, Instant dataEmissao, String clienteNome, String clienteNuit, String refere, String subtotal, String ivaTotal, String total, String hash,
        boolean cancelado, Instant canceladoEm, Boolean contingencia, List<BasePorTaxa> bases) {}

    record Pagina(List<DocumentoDoMes> itens, int total) {}

    private static final int LOTE = 500;
    private static final Field<BigDecimal> TAXA_IVA = field(name("taxa_iva"), BigDecimal.class);
    private static final BasePorTaxa SEM_BASE = new BasePorTaxa("", "0.00", "0.00");

    private final DSLContext bd;
    private final Documentos documentos;
    private final TransactionTemplate fotografia;
    private final Ficheiros ficheiros;
    private final NaturezaDaBase natureza;
    /** Cada um ocupa o disco com um ficheiro até o acabar de receber. */
    private final Set<UUID> aReceber = ConcurrentHashMap.newKeySet();

    DocumentosDoMes(DSLContext bd, Documentos documentos, Ficheiros ficheiros, NaturezaDaBase natureza, PlatformTransactionManager gestor) {
        this.bd = bd;
        this.documentos = documentos;
        this.ficheiros = ficheiros;
        this.natureza = natureza;
        this.fotografia = new TransactionTemplate(gestor);
        this.fotografia.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.fotografia.setReadOnly(true);
    }

    /** Por ordem de emissão. */
    @GetMapping("/documentos-do-mes")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:exportar")
    Pagina listarDocumentosDoMes(@RequestParam String mes, @RequestParam(defaultValue = "0") int pagina) {
        var tudo = doMes(mes);
        Campos.pagina(pagina);
        var pedidos = ordenados(tudo).limit(Faturas.POR_PAGINA).offset((long) pagina * Faturas.POR_PAGINA).fetch();
        return new Pagina(ler(pedidos), bd.fetchCount(tudo));
    }

    /** O que um contabilista junta ao que já tem. Não é o ficheiro da AT: ver docs/contratos/exportacao.md. */
    @GetMapping("/documentos-do-mes/csv")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:exportar", transaccaoPropria = true)
    void exportarDocumentosDoMes(@RequestParam String mes, @RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, HttpServletResponse resposta) throws IOException {
        var tudo = doMes(mes);
        if (!aReceber.add(autor.id())) throw new Recusa(CodigoErro.EXPORTACAO_EM_CURSO);
        try {
            Descarga.enviarDepoisDeComposto(resposta, ficheiros, "text/csv;charset=UTF-8", "gestpro-documentos-" + mes + "-nao-oficial.csv", saida -> {
                try {
                    fotografia.executeWithoutResult(t -> {
                        try {
                            escrever(tudo, saida);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    });
                } catch (UncheckedIOException e) {
                    throw e.getCause();
                }
            });
        } finally {
            aReceber.remove(autor.id());
        }
    }

    private void escrever(Table<?> tudo, OutputStream saida) throws IOException {
        var taxas = new TreeSet<BigDecimal>(Comparator.reverseOrder());
        for (var e : Especie.values())
            taxas.addAll(bd.selectDistinct(TAXA_IVA).from(e.linhas).where(e.dono().in(select(field(name("id"), UUID.class)).from(tudo))).fetchSet(TAXA_IVA));
        var colunas = new ArrayList<>(List.of("data_emissao", "tipo", "numero", "refere", "contingencia", "cliente_nome", "cliente_nuit"));
        for (var t : taxas) {
            var percentagem = t.movePointRight(2).stripTrailingZeros().toPlainString().replace('.', ',');
            colunas.add("base_" + percentagem);
            colunas.add("iva_" + percentagem);
        }
        colunas.addAll(List.of("subtotal", "iva_total", "total", "efeito", "cancelado", "cancelado_em", "hash", "marca"));
        // Em todas as linhas, para quem filtre ou junte meses não a perder. Num papel, o número não a diz.
        var marca = natureza.deEnsaio() ? NaturezaDaBase.MARCA : null;
        var csv = new Csv(saida, colunas);
        try (var pedidos = ordenados(tudo).fetchSize(LOTE).fetchLazy()) {
            while (pedidos.hasNext())
                for (var d : ler(pedidos.fetchNext(LOTE))) {
                    var bases = d.bases().stream().collect(Collectors.toMap(b -> new BigDecimal(b.taxaIva()).setScale(6), b -> b));
                    var linha = new ArrayList<Object>(Arrays.asList(dia(d.dataEmissao()), d.tipo(), d.numero(), d.refere(), d.contingencia() != null, d.clienteNome(), d.clienteNuit()));
                    for (var t : taxas) {
                        var b = bases.getOrDefault(t, SEM_BASE);
                        linha.add(new BigDecimal(b.base()));
                        linha.add(new BigDecimal(b.iva()));
                    }
                    linha.addAll(Arrays.asList(new BigDecimal(d.subtotal()), new BigDecimal(d.ivaTotal()), new BigDecimal(d.total()), efeito(d), d.cancelado(), dia(d.canceladoEm()), d.hash(), marca));
                    csv.linha(linha);
                }
        }
        csv.acabar();
    }

    /** Por quanto se multiplicam os valores para somar o mês. */
    private static int efeito(DocumentoDoMes d) {
        if (d.cancelado()) return 0;
        return d.tipo().equals(Especie.NOTA_CREDITO.name()) ? -1 : 1;
    }

    private static LocalDate dia(Instant quando) {
        return quando == null ? null : LocalDate.ofInstant(quando, Maputo.FUSO);
    }

    private static Table<?> doMes(String mes) {
        if (!mes.matches("20[0-9]{2}-(0[1-9]|1[0-2])")) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var m = YearMonth.parse(mes);
        var desde = m.atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
        var ate = m.plusMonths(1).atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
        return daEspecie(Especie.FATURA, desde, ate).unionAll(daEspecie(Especie.NOTA_CREDITO, desde, ate)).unionAll(daEspecie(Especie.NOTA_DEBITO, desde, ate)).asTable("documento");
    }

    private SelectSeekStep3<Record2<UUID, String>, Object, Object, Object> ordenados(Table<?> tudo) {
        return bd.select(field(name("id"), UUID.class), field(name("especie"), String.class)).from(tudo)
            .orderBy(field(name("data_emissao")), field(name("serie")), field(name("sequencia")));
    }

    private List<DocumentoDoMes> ler(Result<Record2<UUID, String>> pedidos) {
        var ids = pedidos.intoGroups(r -> Especie.valueOf(r.value2()), r -> r.value1());
        var lidos = new HashMap<UUID, Documento<?>>();
        ids.forEach((especie, quais) -> documentos.obter(especie.tabela, quais).forEach(d -> lidos.put(d.uuid("id"), d)));
        var todos = pedidos.getValues(0, UUID.class);
        var canceladas = new HashMap<>(bd.select(NOTA_CREDITO_CANCELAMENTO.NOTA, NOTA_CREDITO_CANCELAMENTO.CANCELADA_EM).from(NOTA_CREDITO_CANCELAMENTO).where(NOTA_CREDITO_CANCELAMENTO.NOTA.in(todos)).fetchMap(NOTA_CREDITO_CANCELAMENTO.NOTA, NOTA_CREDITO_CANCELAMENTO.CANCELADA_EM));
        canceladas.putAll(bd.select(NOTA_DEBITO_CANCELAMENTO.NOTA, NOTA_DEBITO_CANCELAMENTO.CANCELADA_EM).from(NOTA_DEBITO_CANCELAMENTO).where(NOTA_DEBITO_CANCELAMENTO.NOTA.in(todos)).fetchMap(NOTA_DEBITO_CANCELAMENTO.NOTA, NOTA_DEBITO_CANCELAMENTO.CANCELADA_EM));
        return todos.stream().map(id -> documento(lidos.get(id), canceladas)).toList();
    }

    private static Select<Record5<UUID, String, Instant, UUID, Integer>> daEspecie(Especie e, Instant desde, Instant ate) {
        var emissao = field(name("data_emissao"), Instant.class);
        return select(field(name("id"), UUID.class), inline(e.name()).as("especie"), emissao, field(name("serie"), UUID.class), field(name("sequencia"), Integer.class))
            .from(e.tabela).where(emissao.ge(desde), emissao.lt(ate));
    }

    private static DocumentoDoMes documento(Documento<?> d, Map<UUID, Instant> canceladas) {
        var porTaxa = d.linhas().stream().collect(Collectors.groupingBy(LinhaDeFatura::taxaIva, TreeMap::new, Collectors.toList()));
        var bases = porTaxa.descendingMap().entrySet().stream().map(t -> new BasePorTaxa(t.getKey().stripTrailingZeros().toPlainString(),
            Documento.somar(t.getValue(), LinhaDeFatura::subtotal).toPlainString(), Documento.somar(t.getValue(), LinhaDeFatura::iva).toPlainString())).toList();
        return new DocumentoDoMes(d.uuid("id"), d.tipo(), d.texto("numero"), d.instante("data_emissao"), d.texto("cliente_nome"), d.texto("cliente_nuit"),
            d.especie() == Especie.FATURA ? null : d.texto("fatura_numero"), texto(d.valor("subtotal")), texto(d.valor("iva_total")), texto(d.valor("total")), d.texto("hash"),
            canceladas.containsKey(d.uuid("id")), canceladas.get(d.uuid("id")), d.uuid("serie") == null ? true : null, bases);
    }

    private static String texto(BigDecimal valor) {
        return valor.toPlainString();
    }
}
