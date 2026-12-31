package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestprobd.Tables.NOTA_CREDITO_CANCELAMENTO;
import static mz.gestprobd.Tables.NOTA_DEBITO_CANCELAMENTO;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
import org.jooq.Record5;
import org.jooq.Select;
import org.springframework.web.bind.annotation.GetMapping;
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

    private final DSLContext bd;
    private final Documentos documentos;

    DocumentosDoMes(DSLContext bd, Documentos documentos) {
        this.bd = bd;
        this.documentos = documentos;
    }

    /** Por ordem de emissão. */
    @GetMapping("/documentos-do-mes")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:exportar")
    Pagina listarDocumentosDoMes(@RequestParam String mes, @RequestParam(defaultValue = "0") int pagina) {
        if (!mes.matches("20[0-9]{2}-(0[1-9]|1[0-2])")) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        Campos.pagina(pagina);
        var m = YearMonth.parse(mes);
        var desde = m.atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
        var ate = m.plusMonths(1).atDay(1).atStartOfDay(Maputo.FUSO).toInstant();
        var tudo = daEspecie(Especie.FATURA, desde, ate).unionAll(daEspecie(Especie.NOTA_CREDITO, desde, ate)).unionAll(daEspecie(Especie.NOTA_DEBITO, desde, ate)).asTable("documento");
        var pedidos = bd.select(field(name("id"), UUID.class), field(name("especie"), String.class)).from(tudo)
            .orderBy(field(name("data_emissao")), field(name("serie")), field(name("sequencia"))).limit(Faturas.POR_PAGINA).offset((long) pagina * Faturas.POR_PAGINA).fetch();

        var ids = pedidos.intoGroups(r -> Especie.valueOf(r.value2()), r -> r.value1());
        var lidos = new HashMap<UUID, Documento<?>>();
        ids.forEach((especie, quais) -> documentos.obter(especie.tabela, quais).forEach(d -> lidos.put(d.uuid("id"), d)));
        var todos = pedidos.getValues(0, UUID.class);
        var canceladas = new HashMap<>(bd.select(NOTA_CREDITO_CANCELAMENTO.NOTA, NOTA_CREDITO_CANCELAMENTO.CANCELADA_EM).from(NOTA_CREDITO_CANCELAMENTO).where(NOTA_CREDITO_CANCELAMENTO.NOTA.in(todos)).fetchMap(NOTA_CREDITO_CANCELAMENTO.NOTA, NOTA_CREDITO_CANCELAMENTO.CANCELADA_EM));
        canceladas.putAll(bd.select(NOTA_DEBITO_CANCELAMENTO.NOTA, NOTA_DEBITO_CANCELAMENTO.CANCELADA_EM).from(NOTA_DEBITO_CANCELAMENTO).where(NOTA_DEBITO_CANCELAMENTO.NOTA.in(todos)).fetchMap(NOTA_DEBITO_CANCELAMENTO.NOTA, NOTA_DEBITO_CANCELAMENTO.CANCELADA_EM));
        return new Pagina(todos.stream().map(id -> documento(lidos.get(id), canceladas)).toList(), bd.fetchCount(tudo));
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
