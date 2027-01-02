package mz.gestpro.identidade;

import java.util.Map;
import mz.gestpro.contratos.Auditoria;
import static mz.gestprobd.Tables.PAPEL;
import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;
import static org.jooq.impl.DSL.selectOne;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Pessoas;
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
public class Utilizadores implements UtilizadoresActivos, Pessoas {
    private final DSLContext bd;
    private final Contas contas;
    private final Sessoes sessoes;
    private final PalavrasPasse palavrasPasse;
    private final Falhas falhas;
    private final Pins pins;
    private final RegistoAcesso registo;
    private final Auditoria auditoria;

    Utilizadores(DSLContext bd, Contas contas, Sessoes sessoes, PalavrasPasse palavrasPasse, Falhas falhas, Pins pins, RegistoAcesso registo,
            Auditoria auditoria) {
        this.bd = bd;
        this.contas = contas;
        this.sessoes = sessoes;
        this.palavrasPasse = palavrasPasse;
        this.falhas = falhas;
        this.pins = pins;
        this.registo = registo;
        this.auditoria = auditoria;
    }

    @Override
    public int contar() {
        return bd.fetchCount(UTILIZADOR, UTILIZADOR.ACTIVO.isTrue());
    }

    @Override
    public Map<UUID, String> nomes(Set<UUID> ids) {
        return bd.select(UTILIZADOR.ID, UTILIZADOR.NOME).from(UTILIZADOR).where(UTILIZADOR.ID.in(ids)).fetchMap(UTILIZADOR.ID, UTILIZADOR.NOME);
    }

    @Override
    public List<Pessoa> activasCom(String permissao) {
        var comEla = selectOne().from(UTILIZADOR_PAPEL).join(PAPEL_PERMISSAO).on(PAPEL_PERMISSAO.PAPEL.eq(UTILIZADOR_PAPEL.PAPEL))
            .where(UTILIZADOR_PAPEL.UTILIZADOR.eq(UTILIZADOR.ID), PAPEL_PERMISSAO.PERMISSAO.eq(permissao));
        return bd.select(UTILIZADOR.ID, UTILIZADOR.NOME).from(UTILIZADOR).where(UTILIZADOR.ACTIVO.isTrue()).andExists(comEla).orderBy(UTILIZADOR.NOME, UTILIZADOR.ID)
            .fetch(u -> new Pessoa(u.value1(), u.value2()));
    }

    public List<Utilizador> listar() {
        var papeis = bd.selectFrom(UTILIZADOR_PAPEL).fetchGroups(UTILIZADOR_PAPEL.UTILIZADOR, UTILIZADOR_PAPEL.PAPEL);
        var contas = bd.selectFrom(UTILIZADOR).orderBy(UTILIZADOR.NOME_UTILIZADOR).fetch();
        var bloqueados = falhas.bloqueados(contas.intoSet(UTILIZADOR.NOME_UTILIZADOR));
        return contas.map(u -> paraFora(u, Set.copyOf(papeis.getOrDefault(u.getId(), List.of())), bloqueados));
    }

    public Utilizador criar(UUID autor, String nomeUtilizador, String nome, String palavraPasse, Set<String> papeis) {
        exigirPapeis(papeis);
        // Antes da tranca, para não parar a gestão das contas durante o Argon2id.
        var resumo = palavrasPasse.cifrar(palavraPasse);
        contas.trancar();
        exigirDominio(autor, contas.permissoesDosPapeis(papeis));
        var id = contas.inserir(nomeUtilizador, nome, resumo, papeis);
        registo.acrescentar(Accao.UTILIZADOR_CRIADO, id, autor);
        auditoria.registar("utilizador", id.toString(), "CRIAR", Map.of(), Map.of("papeis", papeis.stream().sorted().toList()), autor);
        return paraFora(ler(id), papeis, falhas.bloqueados(Set.of(nomeUtilizador)));
    }

    public void activar(UUID autor, UUID id) {
        contas.trancar();
        exigirDominio(autor, ler(id));
        if (!mudarActivo(id, true)) return;
        registo.acrescentar(Accao.UTILIZADOR_ACTIVADO, id, autor);
        auditoria.registar("utilizador", id.toString(), "ACTIVAR", Map.of("activo", false), Map.of("activo", true), autor);
    }

    public void desactivar(UUID autor, UUID id) {
        contas.trancar();
        var alvo = ler(id);
        exigirDominio(autor, alvo);
        exigirOutroAdministrador(alvo);
        if (!mudarActivo(id, false)) return;
        sessoes.terminarTodas(id);
        registo.acrescentar(Accao.UTILIZADOR_DESACTIVADO, id, autor);
        auditoria.registar("utilizador", id.toString(), "DESACTIVAR", Map.of("activo", true), Map.of("activo", false), autor);
    }

    /** O PIN bloqueado ou esquecido. Quem o define é sempre o próprio. */
    public void apagarPin(UUID autor, UUID id) {
        contas.trancar();
        exigirDominio(autor, ler(id));
        // Por esta ordem: quem estiver a entrar com ele acaba primeiro, e a sua sessão já se vê.
        if (!pins.apagar(id)) return;
        sessoes.terminarPorPin(id);
        registo.acrescentar(Accao.PIN_APAGADO, id, autor);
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

    private static Utilizador paraFora(UtilizadorRecord u, Set<String> papeis, Set<String> bloqueados) {
        return new Utilizador(u.getId(), u.getNomeUtilizador(), u.getNome(), Set.copyOf(papeis), u.getActivo(), bloqueados.contains(u.getNomeUtilizador()));
    }
}
