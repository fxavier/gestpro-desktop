package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_EMPARELHAMENTO;
import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.POSTO;
import static mz.gestprobd.Tables.SESSAO;
import static mz.gestprobd.Tables.UTILIZADOR;

import java.time.Instant;
import java.util.List;
import org.jooq.DSLContext;

/** O que a ferramenta de restauro faz aos acessos que uma cópia traz de volta. Não precisa do Spring. */
public final class AcessosRepostos {
    /** Um Posto desactivado ou uma conta de quem já saiu podem ter voltado com a cópia. */
    public record PorRever(List<String> postos, List<String> utilizadores) {}

    private AcessosRepostos() {}

    /** Serve também numa base vazia, ou de uma versão anterior. */
    public static boolean haContas(DSLContext bd) {
        return bd.fetchValue("SELECT to_regclass('utilizador')") != null && bd.fetchExists(UTILIZADOR);
    }

    /** Ninguém fica dentro, e um código de Emparelhamento já gasto não volta a servir. */
    public static void terminar(DSLContext bd) {
        bd.deleteFrom(SESSAO).execute();
        bd.deleteFrom(CODIGO_EMPARELHAMENTO).execute();
    }

    /**
     * O Código de recuperação com que se abriu a cópia passa a ser o desta base. O que ela traz é o da altura em que se
     * copiou, que o cliente já pode ter trocado e deitado fora.
     */
    public static void guardarCodigo(DSLContext bd, String codigo, Instant agora) {
        var c = CODIGO_RECUPERACAO;
        bd.insertInto(c).set(c.CODIGO, new PalavrasPasse().cifrar(codigo)).set(c.CRIADO_EM, agora).onConflict(c.UNICA).doUpdate().setAllToExcluded().execute();
    }

    public static PorRever porRever(DSLContext bd) {
        return new PorRever(
            bd.select(POSTO.NOME).from(POSTO).where(POSTO.DESACTIVADO_EM.isNull()).orderBy(POSTO.NOME).fetch(POSTO.NOME),
            bd.select(UTILIZADOR.NOME_UTILIZADOR).from(UTILIZADOR).where(UTILIZADOR.ACTIVO.isTrue()).orderBy(UTILIZADOR.NOME_UTILIZADOR).fetch(UTILIZADOR.NOME_UTILIZADOR));
    }
}
