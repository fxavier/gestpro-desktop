package mz.gestpro.licenciamento;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import mz.gestpro.contratos.Modulo;

/** Regras puras do estado dos módulos (gespro ADR-0051). Nada aqui lê a licença nem a base de dados. */
public final class EstadoDosModulos {
    private EstadoDosModulos() {}

    /** @param jaUsados já com as dependências: ver {@link #comDependencias} */
    public static Map<Modulo, EstadoDoModulo> calcular(Set<Modulo> comDireito, Set<Modulo> desligados, Set<Modulo> jaUsados) {
        var estados = new EnumMap<Modulo, EstadoDoModulo>(Modulo.class);
        for (var m : Modulo.values()) { // a ordem do catálogo é topológica
            boolean direito = comDireito.contains(m);
            estados.put(m,
                m == Modulo.NUCLEO ? EstadoDoModulo.ACTIVO
                : direito && desligados.contains(m) ? EstadoDoModulo.DESLIGADO
                : direito && m.dependeDe().stream().allMatch(d -> estados.get(d) == EstadoDoModulo.ACTIVO) ? EstadoDoModulo.ACTIVO
                : jaUsados.contains(m) ? EstadoDoModulo.LEITURA
                : EstadoDoModulo.INDISPONIVEL);
        }
        return estados;
    }

    /** Os módulos dados e tudo aquilo de que dependem. */
    public static Set<Modulo> comDependencias(Set<Modulo> modulos) {
        var todos = EnumSet.noneOf(Modulo.class);
        modulos.forEach(m -> juntar(m, todos));
        return todos;
    }

    private static void juntar(Modulo m, Set<Modulo> todos) {
        if (todos.add(m)) m.dependeDe().forEach(d -> juntar(d, todos));
    }

    /** Dependências que a lista não traz, sem o Núcleo, que está sempre incluído. Vazio = lista completa. */
    public static Set<Modulo> emFalta(Set<Modulo> modulos) {
        var falta = comDependencias(modulos);
        falta.removeAll(modulos);
        falta.remove(Modulo.NUCLEO);
        return falta;
    }
}
