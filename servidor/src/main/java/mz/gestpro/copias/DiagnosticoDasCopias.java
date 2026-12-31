package mz.gestpro.copias;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.springframework.stereotype.Component;

/** Se há cópias e se prestam. Sem o caminho do destino, que pode trazer o nome de alguém, e sem olhar para ele. */
@Component
class DiagnosticoDasCopias implements SeccaoDoDiagnostico {
    record Falha(String tipo, Instant em, String erro) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Conteudo(OperacoesDeCopias.Situacao situacao, Instant ultimaCopia, Integer documentosEmFalta, Instant ultimoTesteBom, Falha ultimaFalha) {}

    private final Vigia vigia;

    DiagnosticoDasCopias(Vigia vigia) {
        this.vigia = vigia;
    }

    @Override
    public String ficheiro() {
        return "copias.json";
    }

    @Override
    public Object conteudo() {
        var copia = vigia.ultimaCopia();
        return new Conteudo(OperacoesDeCopias.situacao(vigia), copia.map(c -> c.getIniciadaEm()).orElse(null), copia.map(c -> c.getDocumentosEmFalta()).orElse(null),
            vigia.ultimoTesteBom().map(t -> t.getIniciadaEm()).orElse(null), vigia.ultimaFalha().map(f -> new Falha(f.getTipo(), f.getIniciadaEm(), f.getErro())).orElse(null));
    }
}
