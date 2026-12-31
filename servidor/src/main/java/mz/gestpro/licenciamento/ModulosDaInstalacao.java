package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.MODULO_DESLIGADO;

import java.time.Clock;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.EstadoDeModulo;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Os módulos desta Instalação e a preferência do administrador por cada um. O estado calcula-se a cada chamada. */
@Service
public class ModulosDaInstalacao implements EstadoDeModulo {
    /** @param licenciado está no direito actual, mesmo que falte uma dependência ou esteja desligado */
    public record ModuloDaInstalacao(Modulo codigo, EstadoDoModulo estado, boolean licenciado) {}

    private final DireitoAosModulos direito;
    private final ObjectProvider<UsoDoModulo> usos;
    private final DSLContext bd;
    private final Clock clock;

    ModulosDaInstalacao(DireitoAosModulos direito, ObjectProvider<UsoDoModulo> usos, DSLContext bd, Clock clock) {
        this.direito = direito;
        this.usos = usos;
        this.bd = bd;
        this.clock = clock;
    }

    public Map<Modulo, EstadoDoModulo> estados() {
        return estados(direito.actual().modulos());
    }

    @Override
    public void exigirActivo(Modulo modulo) {
        exigir(modulo, true);
    }

    /** Em Leitura só passa o que não inicia nada; desligado ou indisponível não passa nada. */
    public void exigir(Modulo modulo, boolean paraGravar) {
        switch (estados().get(modulo)) {
            case ACTIVO -> {}
            case DESLIGADO -> throw new Recusa(CodigoErro.MODULO_DESLIGADO);
            case INDISPONIVEL -> throw new Recusa(CodigoErro.MODULO_INDISPONIVEL);
            case LEITURA -> { if (paraGravar) throw new Recusa(CodigoErro.MODULO_EM_LEITURA); }
        }
    }

    /** Os 15, pela ordem do catálogo. */
    public List<ModuloDaInstalacao> listar() {
        var comDireito = direito.actual().modulos();
        var estados = estados(comDireito);
        return Arrays.stream(Modulo.values())
            .map(m -> new ModuloDaInstalacao(m, estados.get(m), m == Modulo.NUCLEO || comDireito.contains(m))).toList();
    }

    @Transactional
    public boolean ligar(Modulo modulo) {
        trancar();
        var comDireito = direito.actual().modulos();
        var estados = estados(comDireito);
        if (estados.get(modulo) == EstadoDoModulo.ACTIVO) return false;
        if (!comDireito.contains(modulo)) throw new Recusa(CodigoErro.MODULO_SEM_DIREITO);
        if (modulo.dependeDe().stream().anyMatch(d -> estados.get(d) != EstadoDoModulo.ACTIVO)) throw new Recusa(CodigoErro.MODULO_DEPENDENCIA_INACTIVA);
        return bd.deleteFrom(MODULO_DESLIGADO).where(MODULO_DESLIGADO.MODULO.eq(modulo.name())).execute() == 1;
    }

    @Transactional
    public boolean desligar(Modulo modulo, UUID autor) {
        if (modulo == Modulo.NUCLEO) throw new Recusa(CodigoErro.NUCLEO_NAO_SE_DESLIGA);
        trancar();
        // Bastam os dependentes directos: um indirecto só está activo se um directo também estiver.
        var estados = estados();
        if (estados.keySet().stream().anyMatch(m -> m.dependeDe().contains(modulo) && estados.get(m) == EstadoDoModulo.ACTIVO))
            throw new Recusa(CodigoErro.MODULO_COM_DEPENDENTES);
        return bd.insertInto(MODULO_DESLIGADO)
            .set(MODULO_DESLIGADO.MODULO, modulo.name())
            .set(MODULO_DESLIGADO.DESLIGADO_EM, clock.instant())
            .set(MODULO_DESLIGADO.DESLIGADO_POR, autor)
            .onConflictDoNothing().execute() == 1;
    }

    /** Sem isto, desligar um módulo e ligar o seu dependente ao mesmo tempo passariam ambos. */
    private void trancar() {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('licenciamento:modulos'))");
    }

    private Map<Modulo, EstadoDoModulo> estados(Set<Modulo> comDireito) {
        var codigos = bd.select(MODULO_DESLIGADO.MODULO).from(MODULO_DESLIGADO).fetchSet(MODULO_DESLIGADO.MODULO);
        var desligados = Arrays.stream(Modulo.values()).filter(m -> codigos.contains(m.name())).collect(Collectors.toSet());
        var usados = usos.stream().filter(UsoDoModulo::jaUsado).map(UsoDoModulo::modulo)
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(Modulo.class)));
        return EstadoDosModulos.calcular(comDireito, desligados, EstadoDosModulos.comDependencias(usados));
    }
}
