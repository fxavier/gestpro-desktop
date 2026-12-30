package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.TAXA_IVA;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.TaxasDeIva;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class TaxasDeIvaNaBase implements TaxasDeIva {
    private final DSLContext bd;

    TaxasDeIvaNaBase(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public void exigirVigentes(Set<BigDecimal> taxas, Instant data) {
        var vigentes = vigentes(data);
        if (!taxas.stream().allMatch(t -> vigentes.stream().anyMatch(v -> v.compareTo(t) == 0))) throw new Recusa(CodigoErro.TAXA_IVA_SEM_VIGENCIA);
    }

    /** Da maior para a menor. As duas datas da vigência contam. */
    List<BigDecimal> vigentes(Instant data) {
        var dia = Maputo.dia(data);
        return bd.selectDistinct(TAXA_IVA.TAXA).from(TAXA_IVA)
            .where(TAXA_IVA.VIGENTE_DESDE.le(dia), TAXA_IVA.VIGENTE_ATE.isNull().or(TAXA_IVA.VIGENTE_ATE.ge(dia)))
            .orderBy(TAXA_IVA.TAXA.desc()).fetch(TAXA_IVA.TAXA);
    }

    /** Sem zeros à direita, como o contrato pede. */
    static String texto(BigDecimal taxa) {
        return taxa.stripTrailingZeros().toPlainString();
    }
}
