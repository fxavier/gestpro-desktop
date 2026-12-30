package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CONTA_BANCARIA;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.Lancamentos;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ContasBancariasNaBase implements ContasBancarias {
    private final DSLContext bd;
    private final Clock clock;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;

    ContasBancariasNaBase(DSLContext bd, Clock clock, Lancamentos lancamentos, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
    }

    @Override
    public String exigir(UUID contaBancaria, Tipo tipo) {
        return bd.select(CONTA_BANCARIA.CONTA).from(CONTA_BANCARIA)
            .where(CONTA_BANCARIA.ID.eq(contaBancaria), CONTA_BANCARIA.TIPO.eq(tipo.name()), CONTA_BANCARIA.ACTIVA.isTrue())
            .fetchOptional(CONTA_BANCARIA.CONTA).orElseThrow(() -> new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA));
    }

    UUID criar(String nome, Tipo tipo, String conta, UUID autor) {
        if (!conta.startsWith("12") || !lancamentos.aceita(conta)) throw new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA);
        var c = bd.newRecord(CONTA_BANCARIA);
        c.setId(UUID.randomUUID());
        c.setNome(nome);
        c.setTipo(tipo.name());
        c.setConta(conta);
        c.setCriadoEm(clock.instant());
        Campos.semRepetir(CodigoErro.CONTA_BANCARIA_EM_USO, c::insert);
        auditoria.registar("conta_bancaria", c.getId().toString(), "CRIAR", Map.of(), Map.of("nome", nome, "tipo", tipo, "conta", conta), autor);
        return c.getId();
    }

    void activar(UUID id, boolean activa, UUID autor) {
        if (bd.update(CONTA_BANCARIA).set(CONTA_BANCARIA.ACTIVA, activa).where(CONTA_BANCARIA.ID.eq(id), CONTA_BANCARIA.ACTIVA.ne(activa)).execute() == 0) {
            if (!bd.fetchExists(CONTA_BANCARIA, CONTA_BANCARIA.ID.eq(id))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
            return;
        }
        auditoria.registar("conta_bancaria", id.toString(), activa ? "ACTIVAR" : "DESACTIVAR", Map.of("activa", !activa), Map.of("activa", activa), autor);
    }
}
