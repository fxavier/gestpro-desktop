package mz.gestpro.nucleo.auditoria;

import static mz.gestprobd.Tables.REGISTO_AUDITORIA;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class AuditoriaNaBase implements Auditoria {
    private final DSLContext bd;
    private final Clock clock;

    AuditoriaNaBase(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registar(String entidade, String id, String operacao, Map<String, ?> antes, Map<String, ?> depois, UUID autor) {
        var r = bd.newRecord(REGISTO_AUDITORIA);
        r.setId(UUID.randomUUID());
        r.setEntidade(entidade);
        r.setEntidadeId(id);
        r.setOperacao(operacao);
        r.setAntes(json(antes));
        r.setDepois(json(depois));
        r.setAutor(autor);
        r.setRegistadoEm(clock.instant());
        r.insert();
    }

    private static JSONB json(Map<String, ?> valores) {
        return valores.isEmpty() ? null : JSONB.valueOf(JsonMapper.shared().writeValueAsString(valores));
    }
}
