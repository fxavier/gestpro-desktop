package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.nucleo.HashesDosDocumentos;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;

/** À parte de {@link Documentos}, que precisa das séries: um só serviço para os dois lados era um ciclo. */
@Service
class HashesNaBase implements HashesDosDocumentos {
    private final DSLContext bd;

    HashesNaBase(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public Optional<Hashes> doNumero(UUID serie, int sequencia) {
        return Arrays.stream(Especie.values()).flatMap(e -> bd.select(field(name("hash"), String.class), field(name("hash_completo"), String.class)).from(e.tabela)
            .where(field(name("serie"), UUID.class).eq(serie), field(name("sequencia"), Integer.class).eq(sequencia)).fetch(r -> new Hashes(r.value1(), r.value2())).stream()).findFirst();
    }
}
