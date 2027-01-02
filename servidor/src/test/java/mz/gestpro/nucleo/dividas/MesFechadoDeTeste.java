package mz.gestpro.nucleo.dividas;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Maputo;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

/** A contabilidade verdadeira, com um mês que se dá por fechado: neste ramo ainda não há operação que feche um. Toma as trancas de verdade. */
@TestComponent
@Primary
class MesFechadoDeTeste implements Lancamentos {
    private final Lancamentos verdadeiros;
    volatile YearMonth fechado;

    MesFechadoDeTeste(@Qualifier("lancamentosNaBase") Lancamentos verdadeiros) {
        this.verdadeiros = verdadeiros;
    }

    private boolean fechado(Instant data) {
        return fechado != null && !YearMonth.from(Maputo.dia(data)).isAfter(fechado);
    }

    @Override
    public void exigirPeriodoAberto(Instant data, boolean fiscal) {
        verdadeiros.exigirPeriodoAberto(data, fiscal);
        if (fechado(data)) throw new Recusa(CodigoErro.PERIODO_FECHADO, Map.of("mes", YearMonth.from(Maputo.dia(data)).toString()));
    }

    @Override
    public boolean aceitaLancamento(Instant data, boolean fiscal) {
        return verdadeiros.aceitaLancamento(data, fiscal) && !fechado(data);
    }

    @Override
    public UUID registar(Lancamento l) {
        if (fechado(l.data())) throw new IllegalStateException("O mês já não aceita este lançamento");
        return verdadeiros.registar(l);
    }

    @Override
    public UUID estornar(UUID lancamento, Instant data, UUID autor) {
        if (fechado(data)) throw new IllegalStateException("O mês já não aceita este lançamento");
        return verdadeiros.estornar(lancamento, data, autor);
    }

    @Override
    public boolean aceita(String conta) {
        return verdadeiros.aceita(conta);
    }

    @Override
    public List<DeDocumento> deDocumentos(String documentoTipo) {
        return verdadeiros.deDocumentos(documentoTipo);
    }
}
