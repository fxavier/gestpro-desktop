package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.SERIE_DOCUMENTO;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class SeriesNaBase implements Series {
    private final DSLContext bd;
    private final Clock clock;

    SeriesNaBase(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    /** Sem transacção aberta a série soltava-se antes de o documento existir, e abria falhas: por isso é obrigatória. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Numero numerar(Tipo tipo, Instant data) {
        var dia = Maputo.dia(data);
        var anoCorrente = Maputo.dia(clock.instant()).getYear();
        if (dia.getYear() == anoCorrente || dia.getYear() == anoCorrente + 1) criarSeFaltar(tipo, dia.getYear());

        var serie = bd.selectFrom(SERIE_DOCUMENTO).where(SERIE_DOCUMENTO.TIPO.eq(tipo.name()), SERIE_DOCUMENTO.ANO.eq(dia.getYear()))
            .forUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.SERIE_NAO_ENCONTRADA));
        if (serie.getUltimaData() != null && dia.isBefore(serie.getUltimaData()))
            throw new Recusa(CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);

        int sequencia = serie.getProximoNumero();
        bd.update(SERIE_DOCUMENTO).set(SERIE_DOCUMENTO.PROXIMO_NUMERO, sequencia + 1).set(SERIE_DOCUMENTO.ULTIMA_DATA, dia)
            .where(SERIE_DOCUMENTO.ID.eq(serie.getId())).execute();
        return new Numero(serie.getId(), sequencia, "%s/%d/%06d".formatted(serie.getPrefixo(), serie.getAno(), sequencia));
    }

    @Override
    @Transactional
    public List<Estado> estados(Tipo tipo) {
        return bd.selectFrom(SERIE_DOCUMENTO).where(SERIE_DOCUMENTO.TIPO.eq(tipo.name())).orderBy(SERIE_DOCUMENTO.ANO)
            .fetch(s -> new Estado(s.getId(), s.getPrefixo(), s.getAno(), s.getProximoNumero() - 1));
    }

    private void criarSeFaltar(Tipo tipo, int ano) {
        bd.insertInto(SERIE_DOCUMENTO)
            .set(SERIE_DOCUMENTO.ID, UUID.randomUUID()).set(SERIE_DOCUMENTO.TIPO, tipo.name())
            .set(SERIE_DOCUMENTO.PREFIXO, tipo.prefixo()).set(SERIE_DOCUMENTO.ANO, ano)
            .onConflictDoNothing().execute();
    }
}
