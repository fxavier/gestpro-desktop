package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.RESTAURO;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static mz.gestprobd.Tables.SERIE_LACUNA;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.selectOne;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.jooq.Records;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class SeriesNaBase implements Series {
    private final DSLContext bd;
    private final Clock clock;
    private final RegistoDeSeries registo;
    private final NaturezaNaBase natureza;

    SeriesNaBase(DSLContext bd, Clock clock, RegistoDeSeries registo, NaturezaNaBase natureza) {
        this.bd = bd;
        this.clock = clock;
        this.registo = registo;
        this.natureza = natureza;
    }

    /** Sem transacção aberta a série soltava-se antes de o documento existir, e abria falhas: por isso é obrigatória. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Numero numerar(Tipo tipo, Instant data) {
        var dia = Maputo.dia(data);
        var anoCorrente = Maputo.dia(clock.instant()).getYear();
        var nasce = dia.getYear() == anoCorrente || dia.getYear() == anoCorrente + 1 || dia.getYear() == anoCorrente - 1 && tipo.nasceNoAnoAnterior();
        // A do INSERT, mais cedo: quem espera por um ENCERRAR só depois lê o sufixo que ele deixou. E antes de fixar a natureza, como quem decide as séries.
        bd.execute("LOCK TABLE serie_documento IN ROW EXCLUSIVE MODE");
        var ensaio = natureza.prefixo(); // a que já existe também não numera com a Licença da outra natureza
        var criada = nasce ? criarSeFaltar(tipo, dia.getYear(), ensaio) : null;

        var trancada = bd.selectFrom(SERIE_DOCUMENTO)
            .where(SERIE_DOCUMENTO.TIPO.eq(tipo.name()), SERIE_DOCUMENTO.ANO.eq(dia.getYear()), SERIE_DOCUMENTO.ENCERRADA_EM.isNull()).forUpdate().fetchOptional();
        var minhas = registo.antesDeNumerar(criada);
        var serie = trancada.orElseThrow(() -> new Recusa(CodigoErro.SERIE_NAO_ENCONTRADA));
        // Venha de onde vier: o documento saía sem a marca de ensaio, ou com uma que não devia ter.
        if (NaturezaDaBase.deEnsaio(serie.getPrefixo()) == ensaio.isEmpty()) throw new Recusa(CodigoErro.NATUREZA_DIFERENTE);
        var recua = serie.getUltimaData() != null && dia.isBefore(serie.getUltimaData());
        if (recua && tipo.datasCrescentes()) throw new Recusa(CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);

        // Dois números da mesma série num só COMMIT deixavam o registo dois atrás, como se fosse antigo.
        if (!minhas.add(serie.getId()) && !serie.getId().equals(criada)) throw new IllegalStateException("Uma transacção só numera uma vez em cada série");
        int sequencia = serie.getProximoNumero();
        // O hash é o do documento que ainda não existe: fica vazio até selar.
        bd.update(SERIE_DOCUMENTO).set(SERIE_DOCUMENTO.PROXIMO_NUMERO, sequencia + 1).set(SERIE_DOCUMENTO.ULTIMA_DATA, recua ? serie.getUltimaData() : dia)
            .setNull(SERIE_DOCUMENTO.ULTIMO_HASH).setNull(SERIE_DOCUMENTO.ULTIMO_HASH_COMPLETO).where(SERIE_DOCUMENTO.ID.eq(serie.getId())).execute();
        return new Numero(serie.getId(), sequencia, "%s/%06d".formatted(RegistoDeSeries.chave(serie), sequencia), serie.getUltimoHash(), serie.getUltimoHashCompleto());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void selar(UUID serie, String hash, String hashCompleto) {
        bd.update(SERIE_DOCUMENTO).set(SERIE_DOCUMENTO.ULTIMO_HASH, hash).set(SERIE_DOCUMENTO.ULTIMO_HASH_COMPLETO, hashCompleto).where(SERIE_DOCUMENTO.ID.eq(serie)).execute();
    }

    @Override
    @Transactional
    public List<Estado> estados(Tipo tipo) {
        return bd.selectFrom(SERIE_DOCUMENTO).where(SERIE_DOCUMENTO.TIPO.eq(tipo.name())).orderBy(SERIE_DOCUMENTO.ANO, SERIE_DOCUMENTO.PREFIXO)
            .fetch(s -> new Estado(s.getId(), s.getPrefixo(), s.getAno(), s.getProximoNumero() - 1));
    }

    @Override
    @Transactional
    public List<Lacuna> lacunas(UUID serie) {
        var l = SERIE_LACUNA;
        var decidida = field(exists(selectOne().from(RESTAURO).where(RESTAURO.DECIDIDO_POR.eq(l.DECIDIDA_POR), RESTAURO.DECIDIDO_EM.eq(l.DECIDIDA_EM))));
        return bd.select(l.DESDE, l.ATE, l.HASH, l.HASH_COMPLETO, decidida).from(l).where(l.SERIE.eq(serie)).orderBy(l.DESDE).fetch(Records.mapping(Lacuna::new));
    }

    @Override
    @Transactional
    public void exigirNoRegisto(UUID serie, int sequencia) {
        registo.exigir(bd.fetchSingle(SERIE_DOCUMENTO, SERIE_DOCUMENTO.ID.eq(serie)), sequencia);
    }

    /**
     * O id da que criou, ou nulo se já havia. Herda o sufixo da última série aberta do mesmo tipo e, se este ainda não tiver nenhuma,
     * o de outra qualquer: depois de se encerrarem séries, o prefixo simples não volta em ano nenhum, por mais errado que estivesse o
     * relógio ao decidir, nem com um tipo que o programa que as encerrou não conhecia.
     */
    private UUID criarSeFaltar(Tipo tipo, int ano, String ensaio) {
        var abertas = bd.selectFrom(SERIE_DOCUMENTO).where(SERIE_DOCUMENTO.ENCERRADA_EM.isNull()).orderBy(SERIE_DOCUMENTO.ANO.desc(), SERIE_DOCUMENTO.PREFIXO).fetch();
        var sufixo = abertas.stream().filter(s -> s.getTipo().equals(tipo.name())).findFirst().map(RegistoDeSeries::sufixo)
            .orElseGet(() -> abertas.stream().map(RegistoDeSeries::sufixo).filter(x -> !x.isEmpty()).findFirst().orElse(""));
        var id = UUID.randomUUID();
        return bd.insertInto(SERIE_DOCUMENTO)
            .set(SERIE_DOCUMENTO.ID, id).set(SERIE_DOCUMENTO.TIPO, tipo.name())
            .set(SERIE_DOCUMENTO.PREFIXO, ensaio + tipo.prefixo() + sufixo).set(SERIE_DOCUMENTO.ANO, ano)
            .onConflictDoNothing().execute() == 0 ? null : id;
    }
}
