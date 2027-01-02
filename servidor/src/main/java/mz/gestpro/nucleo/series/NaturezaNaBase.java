package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.NATUREZA;

import java.util.Map;
import java.util.Optional;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TipoDaLicenca;
import mz.gestpro.contratos.TipoDaLicenca.Tipo;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.series.RegistoDeSeries.Ficheiro;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class NaturezaNaBase implements NaturezaDaBase {
    private final DSLContext bd;
    private final TipoDaLicenca licenca;
    private final RegistoDeSeries registo;

    NaturezaNaBase(DSLContext bd, TipoDaLicenca licenca, RegistoDeSeries registo) {
        this.bd = bd;
        this.licenca = licenca;
        this.registo = registo;
    }

    @Override
    public boolean deEnsaio() {
        return fixada().or(this::daLicenca).orElse(false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void fixar() {
        // A do INSERT do documento, que confere a chave estrangeira da série mesmo que ela seja nula: depois da natureza, dava um impasse com quem decide as séries.
        bd.execute("LOCK TABLE serie_documento IN ROW SHARE MODE");
        prefixo();
    }

    /** O que vem antes do prefixo do tipo, numa série que abre agora. */
    @Transactional(propagation = Propagation.MANDATORY)
    String prefixo() {
        var ensaio = fixada().orElseGet(() -> gravar(dasAbertas(registo.ler()).or(this::daLicenca).orElseThrow(() -> new Recusa(CodigoErro.LICENCA_EM_FALTA))));
        exigirALicencaDela(ensaio);
        return ensaio ? PREFIXO : "";
    }

    /**
     * Ao decidir as séries. As abertas do Registo mandam, seja qual for a Licença: já saíram números assim. {@code CONTINUAR} não abre
     * nenhuma, e por isso só fixa o que já se sabe e nunca recusa.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    String aoDecidir(Ficheiro ficheiro, boolean encerrar) {
        var antes = fixada();
        if (antes.isPresent()) {
            if (encerrar) exigirALicencaDela(antes.get());
            return antes.get() ? PREFIXO : "";
        }
        var nova = dasAbertas(ficheiro).or(this::daLicenca);
        if (nova.isEmpty() && encerrar) throw new Recusa(CodigoErro.LICENCA_EM_FALTA);
        return nova.map(this::gravar).orElse(false) ? PREFIXO : "";
    }

    private static Optional<Boolean> dasAbertas(Ficheiro ficheiro) {
        if (ficheiro == null) return Optional.empty();
        var abertas = ficheiro.series().entrySet().stream().filter(s -> !s.getValue().encerrada()).map(Map.Entry::getKey).toList();
        return abertas.isEmpty() ? Optional.empty() : Optional.of(abertas.stream().allMatch(NaturezaDaBase::deEnsaio));
    }

    /** Se outra transacção a estiver a fixar, espera por ela e fica a valer o que ela deixou. */
    private boolean gravar(boolean ensaio) {
        bd.insertInto(NATUREZA).set(NATUREZA.ENSAIO, ensaio).onConflictDoNothing().execute();
        return fixada().orElseThrow();
    }

    private void exigirALicencaDela(boolean ensaio) {
        if (daLicenca().filter(l -> l != ensaio).isPresent()) throw new Recusa(CodigoErro.NATUREZA_DIFERENTE);
    }

    private Optional<Boolean> fixada() {
        return bd.select(NATUREZA.ENSAIO).from(NATUREZA).fetchOptional(NATUREZA.ENSAIO);
    }

    private Optional<Boolean> daLicenca() {
        return licenca.tipo().map(Tipo.DEMONSTRACAO::equals);
    }
}
