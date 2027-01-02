package mz.gestpro.api;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;
import mz.gestpro.contratos.ArmazensActivos;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.UtilizadoresActivos;
import mz.gestpro.identidade.Postos;
import mz.gestpro.licenciamento.InformacaoDaLicenca;
import org.springframework.stereotype.Component;

/** O que a Instalação tem a mais do que a Licença permite. Em Leitura nada: o limite não se aplica, porque nada se acrescenta. */
@Component
class LimitesExcedidos {
    record Excesso(String limite, int tem, int permite) {}

    private final UtilizadoresActivos utilizadores;
    private final Postos postos;
    private final ArmazensActivos armazens;

    LimitesExcedidos(UtilizadoresActivos utilizadores, Postos postos, ArmazensActivos armazens) {
        this.utilizadores = utilizadores;
        this.postos = postos;
        this.armazens = armazens;
    }

    List<Excesso> de(InformacaoDaLicenca licenca) {
        if (licenca.situacao() == Situacao.LEITURA || licenca.licenca().isEmpty()) return List.of();
        var limites = licenca.licenca().get().limites();
        var todos = new ArrayList<Excesso>();
        juntar(todos, "UTILIZADORES", utilizadores::contar, limites.utilizadores());
        juntar(todos, "POSTOS", postos::contar, limites.postos());
        juntar(todos, "ARMAZENS", armazens::contar, limites.armazens());
        return todos;
    }

    private static void juntar(List<Excesso> todos, String limite, IntSupplier activos, Integer permite) {
        if (permite == null) return;
        var tem = activos.getAsInt();
        if (tem > permite) todos.add(new Excesso(limite, tem, permite));
    }
}
