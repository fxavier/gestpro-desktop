package mz.gestpro.identidade;

import static mz.gestprobd.Tables.PAPEL;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadoresActivos;
import mz.gestpro.identidade.RegistoAcesso.Accao;
import mz.gestprobd.tables.records.UtilizadorRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gestão das contas. Junta-se à transacção do ponto único, que já confirmou {@code admin:gerir_utilizadores} e
 * o limite da Licença. Aqui decide-se quem pode gerir quem, com os papéis que o autor tem na base nesse momento.
 */
@Service
@Transactional
public class Utilizadores implements UtilizadoresActivos {
    private final DSLContext bd;
    private final Clock relogio;
    private final Contas contas;
    private final Sessoes sessoes;
    private final PalavrasPasse palavrasPasse;
    private final RegistoAcesso registo;

    Utilizadores(DSLContext bd, Clock relogio, Contas contas, Sessoes sessoes, PalavrasPasse palavrasPasse, RegistoAcesso registo) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
        this.sessoes = sessoes;
        this.palavrasPasse = palavrasPasse;
        this.registo = registo;
    }

    @Override
    public int contar() {
        return bd.fetchCount(UTILIZADOR, UTILIZADOR.ACTIVO.isTrue());
    }

    public List<Utilizador> listar() {
        var papeis = bd.selectFrom(UTILIZADOR_PAPEL).fetchGroups(UTILIZADOR_PAPEL.UTILIZADOR, UTILIZADOR_PAPEL.PAPEL);
        return bd.selectFrom(UTILIZADOR).orderBy(UTILIZADOR.NOME_UTILIZADOR)
            .fetch(u -> paraFora(u, Set.copyOf(papeis.getOrDefault(u.getId(), List.of()))));
    }

    public Utilizador criar(UUID autor, String nomeUtilizador, String nome, String palavraPasse, Set<String> papeis) {
        exigirPapeis(papeis);
        contas.trancar();
        exigirDominio(autor, contas.permissoesDosPapeis(papeis));
        var id = contas.inserir(nomeUtilizador, nome, palavrasPasse.cifrar(palavraPasse), papeis);
        registo.acrescentar(Accao.UTILIZADOR_CRIADO, id, autor);
        return paraFora(ler(id), Set.copyOf(papeis));
    }

    public void mudarNome(UUID autor, UUID id, String nome) {
        var novo = Contas.nomeValido(nome);
        contas.trancar();
        exigirDominio(autor, ler(id));
        bd.update(UTILIZADOR).set(UTILIZADOR.NOME, novo).where(UTILIZADOR.ID.eq(id)).execute();
        registo.acrescentar(Accao.UTILIZADOR_ALTERADO, id, autor);
    }

    /** Substitui os papéis todos. Vale logo nas sessões abertas, que os lêem da base em cada pedido. */
    public void atribuirPapeis(UUID autor, UUID id, Set<String> papeis) {
        exigirPapeis(papeis);
        contas.trancar();
        var alvo = ler(id);
        exigirDominio(autor, contas.permissoesDosPapeis(papeis));
        if (!papeis.contains(Contas.ADMIN)) exigirOutroAdministrador(alvo);
        exigirDominio(autor, alvo);
        bd.deleteFrom(UTILIZADOR_PAPEL).where(UTILIZADOR_PAPEL.UTILIZADOR.eq(id)).execute();
        contas.darPapeis(id, papeis);
        registo.acrescentar(Accao.PAPEIS_ATRIBUIDOS, id, autor);
    }

    public void activar(UUID autor, UUID id) {
        contas.trancar();
        exigirDominio(autor, ler(id));
        if (mudarActivo(id, true)) registo.acrescentar(Accao.UTILIZADOR_ACTIVADO, id, autor);
    }

    public void desactivar(UUID autor, UUID id) {
        contas.trancar();
        var alvo = ler(id);
        exigirDominio(autor, alvo);
        exigirOutroAdministrador(alvo);
        if (!mudarActivo(id, false)) return;
        sessoes.terminarTodas(id);
        registo.acrescentar(Accao.UTILIZADOR_DESACTIVADO, id, autor);
    }

    /** Falso se já estava assim: repetir não faz nada. */
    private boolean mudarActivo(UUID id, boolean activo) {
        return bd.update(UTILIZADOR).set(UTILIZADOR.ACTIVO, activo)
            .where(UTILIZADOR.ID.eq(id), UTILIZADOR.ACTIVO.ne(activo)).execute() == 1;
    }

    private UtilizadorRecord ler(UUID id) {
        return bd.selectFrom(UTILIZADOR).where(UTILIZADOR.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private void exigirPapeis(Set<String> papeis) {
        if (papeis.isEmpty() || bd.fetchCount(PAPEL, PAPEL.CODIGO.in(papeis)) != papeis.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    private void exigirDominio(UUID autor, UtilizadorRecord alvo) {
        exigirDominio(autor, contas.permissoes(alvo.getId()));
    }

    /** Um autor entretanto desactivado não domina ninguém. */
    private void exigirDominio(UUID autor, Set<String> permissoes) {
        var activo = bd.fetchExists(UTILIZADOR, UTILIZADOR.ID.eq(autor), UTILIZADOR.ACTIVO.isTrue());
        if (!activo || !contas.permissoes(autor).containsAll(permissoes)) throw new Recusa(CodigoErro.SEM_PERMISSAO);
    }

    private void exigirOutroAdministrador(UtilizadorRecord alvo) {
        if (!alvo.getActivo() || !contas.papeis(alvo.getId()).contains(Contas.ADMIN)) return;
        var haOutro = bd.fetchExists(bd.selectOne().from(UTILIZADOR).join(UTILIZADOR_PAPEL).on(UTILIZADOR_PAPEL.UTILIZADOR.eq(UTILIZADOR.ID))
            .where(UTILIZADOR.ACTIVO.isTrue(), UTILIZADOR.ID.ne(alvo.getId()), UTILIZADOR_PAPEL.PAPEL.eq(Contas.ADMIN)));
        if (!haOutro) throw new Recusa(CodigoErro.ULTIMO_ADMINISTRADOR);
    }

    private Utilizador paraFora(UtilizadorRecord u, Set<String> papeis) {
        var bloqueado = new Falhas(u.getTentativasFalhadas(), u.getBloqueadoAte()).bloqueiam(relogio.instant());
        return new Utilizador(u.getId(), u.getNomeUtilizador(), u.getNome(), papeis, u.getActivo(), bloqueado);
    }
}
