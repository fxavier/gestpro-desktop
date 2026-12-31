package mz.gestpro.nucleo.auditoria;

import mz.gestpro.nucleo.MudancasDeSituacao;
import static mz.gestprobd.Tables.REGISTO_AUDITORIA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class AuditoriaNaBase implements Auditoria, MudancasDeSituacao {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Facto(UUID id, String entidade, String entidadeId, String operacao, JsonNode antes, JsonNode depois, UUID autor, Instant registadoEm) {}

    record Pagina(List<Facto> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;

    AuditoriaNaBase(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registar(String entidade, String id, String operacao, Map<String, ?> antes, Map<String, ?> depois, UUID autor) {
        registar(List.of(new Mudanca(entidade, id, operacao, antes, depois)), autor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registar(List<Mudanca> mudancas, UUID autor) {
        var agora = clock.instant();
        bd.batchInsert(mudancas.stream().map(m -> {
            var r = bd.newRecord(REGISTO_AUDITORIA);
            r.setId(UUID.randomUUID());
            r.setEntidade(m.entidade());
            r.setEntidadeId(m.id());
            r.setOperacao(m.operacao());
            r.setAntes(json(m.antes()));
            r.setDepois(json(m.depois()));
            r.setAutor(autor);
            r.setRegistadoEm(agora);
            return r;
        }).toList()).execute();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Situacao> doCliente(UUID cliente) {
        return bd.selectFrom(REGISTO_AUDITORIA)
            .where(REGISTO_AUDITORIA.ENTIDADE.eq("cliente"), REGISTO_AUDITORIA.ENTIDADE_ID.eq(cliente.toString()), REGISTO_AUDITORIA.OPERACAO.in("ACTIVAR", "DESACTIVAR"))
            .fetch(r -> {
                var motivo = lido(r.getDepois()).get("motivo");
                return new Situacao(r.getId(), r.getOperacao().equals("ACTIVAR"), r.getRegistadoEm(), r.getAutor(), motivo == null ? null : motivo.asString());
            });
    }

    /** Do mais recente para o mais antigo. */
    @Transactional
    Pagina listar(String entidade, String entidadeId, int pagina) {
        var filtro = DSL.and(entidade == null || entidade.isEmpty() ? DSL.noCondition() : REGISTO_AUDITORIA.ENTIDADE.eq(entidade),
            entidadeId == null || entidadeId.isEmpty() ? DSL.noCondition() : REGISTO_AUDITORIA.ENTIDADE_ID.eq(entidadeId));
        var itens = bd.selectFrom(REGISTO_AUDITORIA).where(filtro).orderBy(REGISTO_AUDITORIA.REGISTADO_EM.desc(), REGISTO_AUDITORIA.ID).limit(50).offset(pagina * 50L)
            .fetch(r -> new Facto(r.getId(), r.getEntidade(), r.getEntidadeId(), r.getOperacao(), lido(r.getAntes()), lido(r.getDepois()), r.getAutor(), r.getRegistadoEm()));
        return new Pagina(itens, bd.fetchCount(REGISTO_AUDITORIA, filtro));
    }

    private static JsonNode lido(JSONB valores) {
        return valores == null ? null : JsonMapper.shared().readTree(valores.data());
    }

    private static JSONB json(Map<String, ?> valores) {
        return valores.isEmpty() ? null : JSONB.valueOf(JsonMapper.shared().writeValueAsString(valores));
    }
}
