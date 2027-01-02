package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.RENOVACAO;

import java.time.Instant;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;

/** A renovação pela internet (docs/contratos/renovacao-cliente.md). Por agora só o que os avisos precisam de saber dela. */
@Service
public class Renovacao {
    /**
     * @param contactoEm nulo se o serviço nunca respondeu
     * @param desde      de quando se conta: quem acabou de a ligar não está em falta
     */
    public record SemContacto(Instant contactoEm, Instant desde) {}

    private final DSLContext bd;

    protected Renovacao(DSLContext bd) {
        this.bd = bd;
    }

    /** O endereço do serviço ainda não está escolhido, e sem ele nenhuma versão pede nada. */
    protected boolean disponivel() {
        return false;
    }

    /** Vazio com a renovação desligada ou sem serviço: aí ninguém espera por um contacto. */
    public Optional<SemContacto> semContacto() {
        if (!disponivel()) return Optional.empty();
        var r = bd.selectFrom(RENOVACAO).where(RENOVACAO.LIGADA).fetchOptional();
        return r.map(l -> new SemContacto(l.getContactoEm(), l.getContactoEm() != null && l.getContactoEm().isAfter(l.getMudadaEm()) ? l.getContactoEm() : l.getMudadaEm()));
    }
}
