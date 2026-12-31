package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Clientes.Adquirente;
import mz.gestpro.nucleo.Empresas;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.TableRecord;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O que é igual em todos os documentos fiscais: numerar, lançar, selar com os dois hashes, gravar e voltar a ler. */
@Service
class Documentos {
    private static final BigDecimal LIMITE = BigDecimal.TEN.pow(13);
    private static final Field<UUID> ID = field(name("id"), UUID.class), SERIE = field(name("serie"), UUID.class);
    private static final Field<Integer> SEQUENCIA = field(name("sequencia"), Integer.class);
    private static final Field<String> HASH = field(name("hash"), String.class), HASH_COMPLETO = field(name("hash_completo"), String.class);

    /** Vazios no primeiro documento de uma série. */
    record Anterior(String hash, String hashCompleto) {
        static final Anterior NENHUM = new Anterior("", "");

        /** Um anterior a que apagaram o segundo hash já é acusado por si; aqui só não pode parar a verificação. */
        Anterior {
            if (hashCompleto == null) hashCompleto = "";
        }

        static Anterior de(TableRecord<?> cabecalho) {
            return new Anterior(cabecalho.get(HASH), cabecalho.get(HASH_COMPLETO));
        }

        static Anterior de(Series.Lacuna perdidos) {
            return new Anterior(perdidos.hash(), perdidos.hashCompleto());
        }
    }

    private final DSLContext bd;
    private final Clock clock;
    private final Empresas empresas;
    private final Series series;
    private final Lancamentos lancamentos;

    Documentos(DSLContext bd, Clock clock, Empresas empresas, Series series, Lancamentos lancamentos) {
        this.bd = bd;
        this.clock = clock;
        this.empresas = empresas;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    /** Dois pedidos sobre o mesmo documento: o segundo espera aqui. A ordem dos prefixos está em docs/contratos/servidor.md. */
    void trancar(String prefixo, UUID id) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val(prefixo + ":" + id));
    }

    static void exigirValor(BigDecimal total) {
        if (total.compareTo(LIMITE) >= 0) throw new Recusa(CodigoErro.VALOR_DEMASIADO_GRANDE);
    }

    /** Um documento de amanhã prendia a série até lá: nada mais se emitia nela. Compara dias de Maputo. */
    void exigirQueNaoSejaFutura(Instant data) {
        if (Maputo.dia(data).isAfter(Maputo.dia(clock.instant()))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    /** O número do documento e os hashes em que ele se encadeia. */
    record Numerado(Series.Numero numero, Anterior anterior) {}

    /**
     * Tranca a série e o diário, por isso chama-se depois de todas as outras verificações.
     *
     * @param c          o que é só desta espécie, com o {@code id}; o resto preenche-se em {@link #gravar}
     * @param lancamento recebe o documento já com número e totais
     */
    <R extends TableRecord<?>> Documento<R> emitir(Series.Tipo tipo, R c, List<? extends TableRecord<?>> linhas, Instant data, Adquirente cliente, UUID autor,
            Function<Documento<R>, Lancamento> lancamento) {
        var d = gravar(c, linhas, data, cliente, autor, lancamento, () -> numerar(tipo, c.getTable(), data));
        series.selar(c.get(SERIE), c.get(HASH), c.get(HASH_COMPLETO));
        return d;
    }

    private Numerado numerar(Series.Tipo tipo, Table<?> tabela, Instant data) {
        var numero = series.numerar(tipo, data);
        // A série recuou: o número já saiu.
        if (bd.fetchExists(tabela, SERIE.eq(numero.serie()), SEQUENCIA.ge(numero.sequencia()))) throw new Recusa(CodigoErro.SERIE_INCOMPLETA);
        // Encadeia no que a série guardou, mas o documento tem de lá estar, a não ser que se tenha perdido num restauro.
        anterior(tabela, numero.serie(), numero.sequencia());
        if (numero.sequencia() > 1 && numero.hashAnterior() == null) throw new Recusa(CodigoErro.SERIE_INCOMPLETA);
        return new Numerado(numero, numero.sequencia() == 1 ? Anterior.NENHUM : new Anterior(numero.hashAnterior(), numero.hashCompletoAnterior()));
    }

    /** @param numerar chama-se depois das verificações e antes de trancar o diário: é aqui que se tranca de onde vem o número */
    <R extends TableRecord<?>> Documento<R> gravar(R c, List<? extends TableRecord<?>> linhas, Instant data, Adquirente cliente, UUID autor,
            Function<Documento<R>, Lancamento> lancamento, Supplier<Numerado> numerar) {
        exigirQueNaoSejaFutura(data);
        var emitente = empresas.emitente();
        var d = new Documento<>(c, linhas);
        var subtotal = d.somar("subtotal");
        var iva = d.somar("iva");
        exigirValor(subtotal.add(iva));
        var numerado = numerar.get();
        var numero = numerado.numero();
        var anterior = numerado.anterior();

        var campos = new HashMap<String, Object>();
        campos.put("serie", numero.serie());
        campos.put("sequencia", numero.sequencia());
        campos.put("numero", numero.texto());
        campos.put("data_emissao", data);
        campos.put("subtotal", subtotal);
        campos.put("iva_total", iva);
        campos.put("total", subtotal.add(iva));
        campos.put("numero_de_linhas", linhas.size());
        campos.put("emitente_nome", emitente.nome());
        campos.put("emitente_nuit", emitente.nuit());
        campos.put("emitente_morada", emitente.morada());
        campos.put("emitente_contacto", emitente.contacto());
        campos.put("emitente_regime_iva", emitente.regimeIva());
        campos.put("cliente", cliente.id());
        campos.put("cliente_nome", cliente.nome());
        campos.put("cliente_nuit", cliente.nuit());
        campos.put("cliente_morada", cliente.morada());
        campos.put("emitida_por", autor);
        // A base guarda microssegundos, e o segundo hash cobre o que ela guarda.
        campos.put("emitida_em", clock.instant().truncatedTo(ChronoUnit.MICROS));
        c.fromMap(campos);
        c.set(field(name("lancamento"), UUID.class), lancamentos.registar(lancamento.apply(d)));
        c.set(HASH, HashDaFatura.calcular(d.serializacao(), anterior.hash()));
        c.set(HASH_COMPLETO, HashCompleto.calcular(d, anterior.hashCompleto()));
        c.attach(bd.configuration());
        c.insert();
        bd.batchInsert(linhas).execute();
        return d;
    }

    <R extends TableRecord<?>> Optional<Documento<R>> procurar(Table<R> tabela, UUID id) {
        return comLinhas(tabela, bd.selectFrom(tabela).where(ID.eq(id)).fetch()).stream().findFirst();
    }

    <R extends TableRecord<?>> Documento<R> obter(Table<R> tabela, UUID id) {
        return procurar(tabela, id).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    <R extends TableRecord<?>> List<Documento<R>> obter(Table<R> tabela, List<UUID> ids) {
        return comLinhas(tabela, bd.selectFrom(tabela).where(ID.in(ids)).fetch());
    }

    /** Recusa o documento que já não bate com os seus hashes. */
    @Transactional(readOnly = true)
    <R extends TableRecord<?>> Documento<R> obterIntacto(Table<R> tabela, UUID id) {
        var d = obter(tabela, id);
        if (!intacto(d, anterior(tabela, d.uuid("serie"), d.sequencia()))) throw new Recusa(CodigoErro.FATURA_ALTERADA);
        return d;
    }

    /** Antes de o entregar. Um documento que não exista fica para quem o for ler. */
    @Transactional
    void exigirNoRegisto(Table<?> tabela, UUID id) {
        bd.select(SERIE, SEQUENCIA).from(tabela).where(ID.eq(id)).fetchOptional().ifPresent(d -> {
            // Registada do papel: o documento é o papel, e o nosso seria um segundo original.
            if (d.value1() == null) throw new Recusa(CodigoErro.FATURA_SEM_PDF);
            series.exigirNoRegisto(d.value1(), d.value2());
        });
    }

    static boolean intacto(Documento<?> d, Anterior anterior) {
        return HashDaFatura.calcular(d.serializacao(), anterior.hash()).equals(d.texto("hash"))
            && HashCompleto.calcular(d, anterior.hashCompleto()).equals(d.texto("hash_completo"));
    }

    /** Parte do número ou do nome do cliente. */
    static Condition pesquisa(String texto) {
        var parte = texto.strip();
        return parte.isEmpty() ? DSL.noCondition()
            : field(name("numero"), String.class).containsIgnoreCase(parte).or(field(name("cliente_nome"), String.class).containsIgnoreCase(parte));
    }

    Set<UUID> procurar(Table<?> tabela, String texto) {
        return bd.select(ID).from(tabela).where(pesquisa(texto)).fetchSet(ID);
    }

    /** Por ordem de número, no máximo {@code quantas}. Sem série, as de {@link Contingencia}. */
    <R extends TableRecord<?>> List<Documento<R>> daSerie(Table<R> tabela, UUID serie, int desde, int quantas) {
        return comLinhas(tabela, bd.selectFrom(tabela).where(serie == null ? SERIE.isNull() : SERIE.eq(serie), SEQUENCIA.ge(desde)).orderBy(SEQUENCIA).limit(quantas).fetch());
    }

    Set<UUID> existentes(Table<?> tabela, List<UUID> ids) {
        return bd.select(ID).from(tabela).where(ID.in(ids)).fetchSet(ID);
    }

    /**
     * O único sítio que lê os hashes do documento anterior, para todas as espécies. Ao emitir, a série está trancada: o
     * anterior já não muda. Se faltar sem se ter perdido num restauro, recusa.
     */
    private Anterior anterior(Table<?> tabela, UUID serie, int sequencia) {
        if (sequencia == 1) return Anterior.NENHUM;
        return bd.select(HASH, HASH_COMPLETO).from(tabela).where(SERIE.eq(serie), SEQUENCIA.eq(sequencia - 1))
            .fetchOptional(r -> new Anterior(r.value1(), r.value2()))
            .or(() -> series.lacunas(serie).stream().filter(l -> l.decidida() && l.ate() == sequencia - 1).findFirst().map(Anterior::de)).orElseThrow(() -> new Recusa(CodigoErro.SERIE_INCOMPLETA));
    }

    private <R extends TableRecord<?>> List<Documento<R>> comLinhas(Table<R> tabela, List<R> cabecalhos) {
        var especie = Especie.de(tabela);
        var dono = especie.dono();
        var linhas = bd.selectFrom(especie.linhas).where(dono.in(cabecalhos.stream().map(c -> c.get(ID)).toList())).orderBy(dono, field(name("ordem"))).fetch().stream()
            .<TableRecord<?>>map(l -> l).collect(Collectors.groupingBy(l -> l.get(dono)));
        return cabecalhos.stream().map(c -> new Documento<R>(c, linhas.getOrDefault(c.get(ID), List.of()))).toList();
    }
}
