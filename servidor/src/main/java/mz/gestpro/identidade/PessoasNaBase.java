package mz.gestpro.identidade;

import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.Pessoas;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class PessoasNaBase implements Pessoas {
    private final DSLContext bd;

    PessoasNaBase(DSLContext bd) {
        this.bd = bd;
    }

    @Override
    public Map<UUID, String> nomes(Set<UUID> ids) {
        return bd.select(UTILIZADOR.ID, UTILIZADOR.NOME).from(UTILIZADOR).where(UTILIZADOR.ID.in(ids)).fetchMap(UTILIZADOR.ID, UTILIZADOR.NOME);
    }

    @Override
    public List<Pessoa> activasCom(String permissao) {
        // As permissões do papel na base, e não as da sessão: quem não entrou também conta.
        var comPermissao = DSL.select(UTILIZADOR_PAPEL.UTILIZADOR).from(UTILIZADOR_PAPEL).join(PAPEL_PERMISSAO).on(PAPEL_PERMISSAO.PAPEL.eq(UTILIZADOR_PAPEL.PAPEL))
            .where(PAPEL_PERMISSAO.PERMISSAO.eq(permissao));
        return bd.select(UTILIZADOR.ID, UTILIZADOR.NOME).from(UTILIZADOR).where(UTILIZADOR.ACTIVO.isTrue(), UTILIZADOR.ID.in(comPermissao))
            .orderBy(UTILIZADOR.NOME, UTILIZADOR.ID).fetch(r -> new Pessoa(r.value1(), r.value2()));
    }
}
