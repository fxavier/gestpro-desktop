package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.util.Arrays;
import java.util.List;
import mz.gestpro.contratos.DocumentosGuardados;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Não precisa do Spring: a ferramenta de restauro também o usa. */
@Component
public class PdfsGuardados implements DocumentosGuardados {
    @Override
    public List<Documento> em(DSLContext bd) {
        var sha256 = field(name("sha256"), byte[].class);
        return Arrays.stream(Especie.values()).flatMap(e -> bd.select(e.dono(), sha256).from(e.pdfs)
            .fetch(r -> new Documento(PdfsDasFaturas.caminho(e, r.value1()), r.value2())).stream()).toList();
    }
}
