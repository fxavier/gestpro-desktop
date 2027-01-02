package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.NATUREZA;

import java.util.Optional;
import mz.gestpro.contratos.TipoDaLicenca;
import mz.gestpro.contratos.TipoDaLicenca.Tipo;
import mz.gestpro.nucleo.NaturezaDaBase;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class NaturezaNaBase implements NaturezaDaBase {
    private final DSLContext bd;
    private final TipoDaLicenca licenca;

    NaturezaNaBase(DSLContext bd, TipoDaLicenca licenca) {
        this.bd = bd;
        this.licenca = licenca;
    }

    @Override
    public boolean deEnsaio() {
        return fixada().or(this::daLicenca).orElse(false);
    }

    private Optional<Boolean> fixada() {
        return bd.select(NATUREZA.ENSAIO).from(NATUREZA).fetchOptional(NATUREZA.ENSAIO);
    }

    private Optional<Boolean> daLicenca() {
        return licenca.tipo().map(Tipo.DEMONSTRACAO::equals);
    }
}
