package mz.gestpro.api;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.licenciamento.EstadoDoModulo;

/** As permissões que a interface mostra: as dos papéis cruzadas com o estado dos módulos (gespro ADR-0051 §4). */
final class PermissoesEfectivas {
    private static final Set<String> DE_LEITURA = Set.of("ver", "leitura", "read", "exportar", "listar");

    private PermissoesEfectivas() {}

    static List<String> calcular(Collection<String> permissoes, Map<Modulo, EstadoDoModulo> estados) {
        return permissoes.stream().filter(p -> modulo(p).map(estados::get).filter(e -> e == EstadoDoModulo.ACTIVO
            || e == EstadoDoModulo.LEITURA && DE_LEITURA.contains(p.substring(p.lastIndexOf(':') + 1))).isPresent()).sorted().toList();
    }

    /** Decide o prefixo mais comprido, por segmentos inteiros. */
    static Optional<Modulo> modulo(String permissao) {
        record Prefixo(Modulo modulo, String texto) {}
        return Arrays.stream(Modulo.values()).flatMap(m -> m.prefixosPermissao().stream().map(p -> new Prefixo(m, p)))
            .filter(p -> (permissao + ":").startsWith(p.texto() + ":"))
            .max(Comparator.comparingInt(p -> p.texto().length())).map(Prefixo::modulo);
    }
}
