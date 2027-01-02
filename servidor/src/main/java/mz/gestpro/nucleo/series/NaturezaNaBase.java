package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.NATUREZA;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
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
        return fixada().or(this::doRegisto).or(this::daLicenca).orElse(false);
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
        var ensaio = fixada().orElseGet(() -> gravar(dasQueDeramNumeros(registo.ler()).or(this::daLicenca).orElseThrow(() -> new Recusa(CodigoErro.LICENCA_EM_FALTA))));
        exigirALicencaDela(ensaio);
        return ensaio ? PREFIXO : "";
    }

    /**
     * Se o Registo tem alguma série aberta, mesmo sem números, da natureza contrária à que a base tem ou vai ter: {@code CONTINUAR}
     * trazia-a, e a base ficava com as duas.
     */
    boolean contraria(Ficheiro ficheiro) {
        var abertas = naturezas(ficheiro, 0);
        return abertas.size() > 1 || !abertas.isEmpty() && fixada().or(() -> dasQueDeramNumeros(ficheiro)).or(this::daLicenca).filter(n -> !abertas.contains(n)).isPresent();
    }

    /**
     * Ao decidir as séries. Mandam as abertas do Registo que já deram números, seja qual for a Licença: já saíram assim. Sem se saber
     * de que natureza é, só se aceita {@code CONTINUAR} se não trouxer nenhuma aberta.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    String aoDecidir(Ficheiro ficheiro, boolean encerrar) {
        var antes = fixada();
        if (antes.isPresent()) {
            if (encerrar) exigirALicencaDela(antes.get());
            return antes.get() ? PREFIXO : "";
        }
        var nova = dasQueDeramNumeros(ficheiro).or(this::daLicenca);
        if (nova.isEmpty() && (encerrar || !naturezas(ficheiro, 0).isEmpty())) throw new Recusa(CodigoErro.LICENCA_EM_FALTA);
        return nova.map(this::gravar).orElse(false) ? PREFIXO : "";
    }

    /** Vazio também se as houver das duas naturezas: nesse caso não provam nada. */
    private static Optional<Boolean> dasQueDeramNumeros(Ficheiro ficheiro) {
        var n = naturezas(ficheiro, 1);
        return n.size() == 1 ? Optional.of(n.iterator().next()) : Optional.empty();
    }

    /** As das séries abertas que já chegaram a este número. */
    private static Set<Boolean> naturezas(Ficheiro ficheiro, int desde) {
        if (ficheiro == null) return Set.of();
        return ficheiro.series().entrySet().stream().filter(s -> !s.getValue().encerrada() && s.getValue().ultimo() >= desde).map(s -> NaturezaDaBase.deEnsaio(s.getKey()))
            .collect(Collectors.toSet());
    }

    /** Para quem só lê: se o ficheiro não se conseguir ler, fica a da Licença. */
    private Optional<Boolean> doRegisto() {
        try {
            return dasQueDeramNumeros(registo.ler());
        } catch (Recusa e) {
            return Optional.empty();
        }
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
