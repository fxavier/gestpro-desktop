package mz.gestpro.identidade;

import static mz.gestprobd.Tables.PAPEL;
import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadorAutenticado.Origem;
import mz.gestprobd.tables.records.UtilizadorRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** O que as operações sobre contas têm em comum. Corre sempre dentro da transacção de quem chama. */
@Component
class Contas {
    static final String ADMIN = "ADMIN";
    private static final Pattern NOME_UTILIZADOR = Pattern.compile("[a-z0-9._-]{3,64}");

    private final DSLContext bd;
    private final Clock relogio;

    Contas(DSLContext bd, Clock relogio) {
        this.bd = bd;
        this.relogio = relogio;
    }

    /**
     * Uma alteração de contas de cada vez: sem isto, dois administradores podiam desactivar-se um ao outro
     * em simultâneo. Tranca-se a linha do papel ADMIN, sem travar quem só a refere.
     */
    void trancar() {
        bd.select(PAPEL.CODIGO).from(PAPEL).where(PAPEL.CODIGO.eq(ADMIN)).forNoKeyUpdate().fetch();
    }

    boolean existeAlguma() {
        return bd.fetchExists(UTILIZADOR);
    }

    static String normalizarNome(String nomeUtilizador) {
        return nomeUtilizador == null ? "" : nomeUtilizador.strip().toLowerCase(Locale.ROOT);
    }

    /** Nulo se não existe. */
    UtilizadorRecord porNome(String nomeUtilizador) {
        if (!NOME_UTILIZADOR.matcher(nomeUtilizador).matches()) return null;
        return bd.selectFrom(UTILIZADOR).where(UTILIZADOR.NOME_UTILIZADOR.eq(nomeUtilizador)).fetchOne();
    }

    UUID inserir(String nomeUtilizador, String nome, String resumo, Set<String> papeis) {
        if (nomeUtilizador == null || !NOME_UTILIZADOR.matcher(nomeUtilizador).matches()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var id = UUID.randomUUID();
        var inseridas = bd.insertInto(UTILIZADOR)
            .set(UTILIZADOR.ID, id)
            .set(UTILIZADOR.NOME_UTILIZADOR, nomeUtilizador)
            .set(UTILIZADOR.NOME, nomeValido(nome, 120))
            .set(UTILIZADOR.PALAVRA_PASSE, resumo)
            .set(UTILIZADOR.CRIADO_EM, relogio.instant())
            .onConflict(UTILIZADOR.NOME_UTILIZADOR).doNothing()
            .execute();
        if (inseridas == 0) throw new Recusa(CodigoErro.NOME_UTILIZADOR_EM_USO);
        for (var papel : papeis)
            bd.insertInto(UTILIZADOR_PAPEL).set(UTILIZADOR_PAPEL.UTILIZADOR, id).set(UTILIZADOR_PAPEL.PAPEL, papel).execute();
        return id;
    }

    static String nomeValido(String nome, int maximo) {
        var limpo = nome == null ? "" : nome.strip();
        if (limpo.isEmpty() || limpo.codePointCount(0, limpo.length()) > maximo || limpo.chars().anyMatch(Character::isISOControl))
            throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return limpo;
    }

    UtilizadorAutenticado autenticado(UUID id, UUID posto, Origem origem) {
        var u = bd.select(UTILIZADOR.NOME_UTILIZADOR, UTILIZADOR.NOME).from(UTILIZADOR).where(UTILIZADOR.ID.eq(id)).fetchSingle();
        return new UtilizadorAutenticado(id, u.value1(), u.value2(), papeis(id), permissoes(id), posto, origem, Optional.empty());
    }

    Set<String> papeis(UUID id) {
        return bd.select(UTILIZADOR_PAPEL.PAPEL).from(UTILIZADOR_PAPEL).where(UTILIZADOR_PAPEL.UTILIZADOR.eq(id)).fetchSet(UTILIZADOR_PAPEL.PAPEL);
    }

    Set<String> permissoes(UUID id) {
        return permissoesDosPapeis(papeis(id));
    }

    Set<String> permissoesDosPapeis(Set<String> papeis) {
        return bd.selectDistinct(PAPEL_PERMISSAO.PERMISSAO).from(PAPEL_PERMISSAO).where(PAPEL_PERMISSAO.PAPEL.in(papeis)).fetchSet(PAPEL_PERMISSAO.PERMISSAO);
    }
}
