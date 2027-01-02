package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.PACOTE_TAXAS;
import static mz.gestprobd.Tables.PRODUTO;
import static mz.gestprobd.Tables.TAXA_IVA;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.ChavesDeTaxas;
import mz.gestpro.nucleo.DocumentosComIva;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.PacoteTaxasRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class TaxasDeIvaNaBase implements TaxasDeIva {
    /** As taxas das migrações contam como pacote 0, com a data em que se conferiram pela última vez. Quem as mudar, muda-a. */
    private static final Instant PACOTE_0 = Instant.parse("2026-12-30T00:00:00Z");

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(String categoria, String taxa, LocalDate desde, LocalDate ate) {}

    record Taxas(int numero, Instant emitidoEm, List<Linha> iva) {}

    record Importadas(@JsonUnwrapped Taxas taxas, int documentosAfectados) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TaxaAfectada(String usada, String emVigor) {}

    record DocumentoAfectado(UUID id, String tipo, String numero, Instant dataEmissao, List<TaxaAfectada> taxas) {}

    record Afectados(List<DocumentoAfectado> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final ChavesDeTaxas chaves;
    private final DocumentosComIva documentos;
    private final Auditoria auditoria;

    TaxasDeIvaNaBase(DSLContext bd, Clock clock, ChavesDeTaxas chaves, DocumentosComIva documentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.chaves = chaves;
        this.documentos = documentos;
        this.auditoria = auditoria;
    }

    @Override
    public void exigirVigentes(Set<BigDecimal> taxas, Instant data) {
        prender();
        var vigentes = vigentes(data);
        if (!taxas.stream().allMatch(t -> vigentes.stream().anyMatch(v -> v.compareTo(t) == 0))) throw new Recusa(CodigoErro.TAXA_IVA_SEM_VIGENCIA);
    }

    @Override
    public BigDecimal vigente(String categoria, Instant data) {
        prender();
        return bd.select(TAXA_IVA.TAXA).from(TAXA_IVA).where(TAXA_IVA.CATEGORIA.eq(categoria), vigora(Maputo.dia(data))).fetchOne(TAXA_IVA.TAXA);
    }

    /** As emissões não se estorvam umas às outras; só um pacote espera por elas, e elas por ele. Prende-se antes de ler. */
    @Override
    public void prender() {
        bd.fetch("SELECT pg_advisory_xact_lock_shared(hashtext('nucleo:taxas'))");
    }

    /** Da maior para a menor. */
    List<BigDecimal> vigentes(Instant data) {
        return bd.selectDistinct(TAXA_IVA.TAXA).from(TAXA_IVA).where(vigora(Maputo.dia(data))).orderBy(TAXA_IVA.TAXA.desc()).fetch(TAXA_IVA.TAXA);
    }

    /** Hoje. Falta a categoria que não tiver nenhuma. */
    Map<String, BigDecimal> porCategoria() {
        return bd.select(TAXA_IVA.CATEGORIA, TAXA_IVA.TAXA).from(TAXA_IVA).where(vigora(Maputo.dia(clock.instant()))).fetchMap(TAXA_IVA.CATEGORIA, TAXA_IVA.TAXA);
    }

    /** A de um produto nesse dia. Nula se a categoria dele não tiver nenhuma. */
    static Field<BigDecimal> doProduto(LocalDate dia) {
        return DSL.field(DSL.select(TAXA_IVA.TAXA).from(TAXA_IVA).where(TAXA_IVA.CATEGORIA.eq(PRODUTO.CATEGORIA_IVA), vigora(dia)));
    }

    private static Condition vigora(LocalDate dia) {
        return TAXA_IVA.VIGENTE_DESDE.le(dia).and(TAXA_IVA.VIGENTE_ATE.isNull().or(TAXA_IVA.VIGENTE_ATE.ge(dia)));
    }

    /** Sem zeros à direita, como o contrato pede. */
    static String texto(BigDecimal taxa) {
        return taxa.stripTrailingZeros().toPlainString();
    }

    Taxas consultar() {
        var ultimo = ultimo();
        return new Taxas(numero(ultimo), ultimo == null ? PACOTE_0 : ultimo.getEmitidoEm(),
            tabela().stream().map(v -> new Linha(v.categoria(), texto(v.taxa()), v.desde(), v.ate())).toList());
    }

    /** Calcula-se com a tabela de agora: não há sinal gravado, e um pacote que corrija o anterior fá-lo desaparecer. */
    Afectados afectados(int pagina) {
        var tabela = tabela();
        var itens = documentos.listarAfectados(tabela, pagina).stream().map(d -> new DocumentoAfectado(d.id(), d.tipo(), d.numero(), d.dataEmissao(),
            d.taxas().stream().map(t -> new TaxaAfectada(texto(t), emVez(t, Maputo.dia(d.dataEmissao()), tabela))).toList())).toList();
        return new Afectados(itens, documentos.contarAfectados(tabela));
    }

    /** A que vigorava nesse dia na categoria desta. Nula se não houver nenhuma, ou se esta for de mais de uma categoria: a linha do documento não diz de qual. */
    private static String emVez(BigDecimal taxa, LocalDate dia, List<Vigencia> tabela) {
        var categorias = tabela.stream().filter(v -> v.taxa().compareTo(taxa) == 0).map(Vigencia::categoria).distinct().toList();
        if (categorias.size() != 1) return null;
        return tabela.stream().filter(v -> v.categoria().equals(categorias.getFirst()) && v.vigora(dia)).map(v -> texto(v.taxa())).findFirst().orElse(null);
    }

    /** Recusa com o código da primeira regra do contrato que falhar. Repetir o último pacote não muda nada. */
    Importadas importar(String ficheiro, UUID autor) {
        var pacote = PacoteDeTaxas.ler(ficheiro, chaves);
        // Um pacote de cada vez, e sem nenhuma emissão a meio: a que já leu as taxas acaba primeiro, e o documento dela já se conta.
        bd.fetch("SELECT pg_advisory_xact_lock(hashtext('nucleo:taxas'))");
        var ultimo = ultimo();
        if (pacote.numero() < numero(ultimo)) throw new Recusa(CodigoErro.PACOTE_ANTERIOR);
        if (pacote.numero() == numero(ultimo)) {
            if (!pacote.jws().equals(ultimo.getFicheiro())) throw new Recusa(CodigoErro.PACOTE_EM_CONFLITO);
            return new Importadas(consultar(), documentos.contarAfectados(tabela()));
        }

        var novas = new ArrayList<>(pacote.iva());
        var mudadas = new ArrayList<Vigencia>();
        for (var antes : tabela()) {
            var depois = novas.stream().filter(v -> v.categoria().equals(antes.categoria()) && v.desde().equals(antes.desde()) && v.taxa().compareTo(antes.taxa()) == 0)
                .findFirst().orElseThrow(() -> new Recusa(CodigoErro.TAXAS_INCOMPLETAS));
            novas.remove(depois);
            mudadas.add(depois);
        }

        // Primeiro as que já existem: uma nova pode começar onde uma antiga passa a acabar.
        for (var v : mudadas)
            bd.update(TAXA_IVA).set(TAXA_IVA.VIGENTE_ATE, v.ate()).where(TAXA_IVA.CATEGORIA.eq(v.categoria()), TAXA_IVA.VIGENTE_DESDE.eq(v.desde())).execute();
        for (var v : novas)
            bd.insertInto(TAXA_IVA, TAXA_IVA.CATEGORIA, TAXA_IVA.TAXA, TAXA_IVA.VIGENTE_DESDE, TAXA_IVA.VIGENTE_ATE).values(v.categoria(), v.taxa(), v.desde(), v.ate()).execute();
        var p = bd.newRecord(PACOTE_TAXAS);
        p.setNumero(pacote.numero());
        p.setEmitidoEm(pacote.emitidoEm());
        p.setFicheiro(pacote.jws());
        p.setAplicadoPor(autor);
        p.setAplicadoEm(clock.instant());
        p.insert();
        var afectados = documentos.contarAfectados(tabela());
        auditoria.registar("pacote_taxas", String.valueOf(pacote.numero()), "IMPORTAR", Map.of("numero", numero(ultimo)), Map.of("numero", pacote.numero(), "documentosAfectados", afectados), autor);
        return new Importadas(consultar(), afectados);
    }

    private PacoteTaxasRecord ultimo() {
        return bd.selectFrom(PACOTE_TAXAS).orderBy(PACOTE_TAXAS.NUMERO.desc()).limit(1).fetchOne();
    }

    private static int numero(PacoteTaxasRecord pacote) {
        return pacote == null ? 0 : pacote.getNumero();
    }

    private List<Vigencia> tabela() {
        return bd.select(TAXA_IVA.CATEGORIA, TAXA_IVA.TAXA, TAXA_IVA.VIGENTE_DESDE, TAXA_IVA.VIGENTE_ATE).from(TAXA_IVA)
            .orderBy(TAXA_IVA.CATEGORIA, TAXA_IVA.VIGENTE_DESDE).fetch(Records.mapping(Vigencia::new));
    }
}
