package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CONTA_BANCARIA;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestprobd.tables.records.ContaBancariaRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ContasBancariasNaBase implements ContasBancarias {
    record ContaBancaria(UUID id, boolean activa, String nome, String tipo, String conta) {}

    record Lista(List<ContaBancaria> itens) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Lancamentos lancamentos;
    private final Historico historico;

    ContasBancariasNaBase(DSLContext bd, Clock clock, Lancamentos lancamentos, Historico historico) {
        this.bd = bd;
        this.clock = clock;
        this.lancamentos = lancamentos;
        this.historico = historico;
    }

    @Override
    public String exigir(UUID contaBancaria, Tipo tipo) {
        return bd.select(CONTA_BANCARIA.CONTA).from(CONTA_BANCARIA)
            .where(CONTA_BANCARIA.ID.eq(contaBancaria), CONTA_BANCARIA.TIPO.eq(tipo.name()), CONTA_BANCARIA.ACTIVA.isTrue())
            .fetchOptional(CONTA_BANCARIA.CONTA).orElseThrow(() -> new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA));
    }

    @Transactional(readOnly = true)
    Lista listar() {
        return new Lista(bd.selectFrom(CONTA_BANCARIA).orderBy(CONTA_BANCARIA.NOME).fetch(ContasBancariasNaBase::conta));
    }

    ContaBancaria consultar(UUID id) {
        return conta(bd.fetchOptional(CONTA_BANCARIA, CONTA_BANCARIA.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    UUID criar(String nome, Tipo tipo, String conta, UUID autor) {
        var c = bd.newRecord(CONTA_BANCARIA);
        c.setId(UUID.randomUUID());
        c.setCriadoEm(clock.instant());
        preencher(c, nome, tipo, conta);
        Campos.semRepetir(CodigoErro.CONTA_BANCARIA_EM_USO, c::insert);
        historico.criar(c, autor);
        return c.getId();
    }

    /** O que já se recebeu fica na conta do plano em que entrou. */
    ContaBancaria alterar(UUID id, String nome, Tipo tipo, String conta, UUID autor) {
        var c = trancar(id);
        preencher(c, nome, tipo, conta);
        historico.alterar(c, autor);
        Campos.semRepetir(CodigoErro.CONTA_BANCARIA_EM_USO, c::update);
        return consultar(id);
    }

    void activar(UUID id, boolean activa, UUID autor) {
        var c = trancar(id);
        c.setActiva(activa);
        historico.activar(c, activa, autor);
        c.update();
    }

    private ContaBancariaRecord trancar(UUID id) {
        return bd.selectFrom(CONTA_BANCARIA).where(CONTA_BANCARIA.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private void preencher(ContaBancariaRecord c, String nome, Tipo tipo, String conta) {
        if (!conta.startsWith("12") || !lancamentos.aceita(conta)) throw new Recusa(CodigoErro.CONTA_BANCARIA_INVALIDA);
        c.setNome(nome);
        c.setTipo(tipo.name());
        c.setConta(conta);
    }

    private static ContaBancaria conta(ContaBancariaRecord c) {
        return new ContaBancaria(c.getId(), c.getActiva(), c.getNome(), c.getTipo(), c.getConta());
    }
}
