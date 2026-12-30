package mz.gestpro.caixa;

import static mz.gestprobd.Tables.SESSAO_CAIXA;
import static mz.gestprobd.Tables.TERMINAL_POS;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.PostosActivos;
import mz.gestpro.contratos.Recusa;
import mz.gestprobd.tables.records.TerminalPosRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class TerminaisPos {
    private static final String TABELA = "terminal_pos";

    /**
     * @param caixaAberto a sessão de caixa aberta neste terminal, ou nulo
     * @param posto       o Posto em que funciona, ou nulo. Pode ter sido entretanto desactivado
     */
    record Terminal(UUID id, String codigo, String nome, boolean activo, UUID caixaAberto, UUID posto) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Auditoria auditoria;
    private final PostosActivos postos;

    TerminaisPos(DSLContext bd, Clock clock, Auditoria auditoria, PostosActivos postos) {
        this.bd = bd;
        this.clock = clock;
        this.auditoria = auditoria;
        this.postos = postos;
    }

    List<Terminal> listar() {
        return procurar(DSL.noCondition());
    }

    Terminal criar(String codigo, String nome, UUID autor) {
        var t = bd.newRecord(TERMINAL_POS);
        t.setId(UUID.randomUUID());
        t.setCodigo(codigo);
        t.setNome(nome);
        t.setCriadoEm(clock.instant());
        semRepetir(t::insert);
        auditoria.registar(TABELA, t.getId().toString(), "CRIAR", Map.of(), Map.of("codigo", codigo, "nome", nome), autor);
        return consultar(t.getId());
    }

    Terminal alterar(UUID id, String codigo, String nome, UUID autor) {
        var t = trancar(id);
        var antes = new LinkedHashMap<String, String>();
        var depois = new LinkedHashMap<String, String>();
        if (!t.getCodigo().equals(codigo)) {
            antes.put("codigo", t.getCodigo());
            depois.put("codigo", codigo);
        }
        if (!t.getNome().equals(nome)) {
            antes.put("nome", t.getNome());
            depois.put("nome", nome);
        }
        if (!depois.isEmpty()) {
            t.setCodigo(codigo);
            t.setNome(nome);
            semRepetir(t::update);
            auditoria.registar(TABELA, id.toString(), "ALTERAR", antes, depois, autor);
        }
        return consultar(id);
    }

    void activar(UUID id, boolean activo, UUID autor) {
        var t = trancar(id);
        if (t.getActivo() == activo) return;
        if (!activo && comCaixaAberto(id)) throw new Recusa(CodigoErro.TERMINAL_COM_CAIXA_ABERTO);
        t.setActivo(activo);
        t.update();
        auditoria.registar(TABELA, id.toString(), activo ? "ACTIVAR" : "DESACTIVAR", Map.of("activo", !activo), Map.of("activo", activo), autor);
    }

    /** Uma abertura de cada vez por terminal, e nunca enquanto o desactivam: quem chega depois espera e vê o que ficou. */
    void exigirLivre(UUID id, UUID posto) {
        var t = trancar(id);
        exigirNoPosto(t, posto);
        if (!t.getActivo()) throw new Recusa(CodigoErro.TERMINAL_INACTIVO);
        if (comCaixaAberto(id)) throw new Recusa(CodigoErro.TERMINAL_COM_CAIXA_ABERTO);
    }

    /**
     * Mesmo com o caixa aberto: é assim que se troca um computador avariado. O Posto larga o Terminal que tinha.
     *
     * @param posto nulo para o deixar sem nenhum
     */
    void ligar(UUID id, UUID posto, UUID autor) {
        // Uma mudança de cada vez: duas trocas cruzadas trancavam os dois Terminais por ordens opostas.
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('terminal-e-posto', 0))");
        if (posto != null && !postos.activo(posto)) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        var t = trancar(id);
        if (Objects.equals(t.getPosto(), posto)) return;
        if (posto != null) bd.selectFrom(TERMINAL_POS).where(TERMINAL_POS.POSTO.eq(posto)).forUpdate().fetch().forEach(o -> mudarDePosto(o, null, autor));
        mudarDePosto(t, posto, autor);
    }

    private void mudarDePosto(TerminalPosRecord t, UUID posto, UUID autor) {
        var antes = Objects.toString(t.getPosto(), "");
        t.setPosto(posto);
        t.update();
        auditoria.registar(TABELA, t.getId().toString(), "LIGAR", Map.of("posto", antes), Map.of("posto", Objects.toString(posto, "")), autor);
    }

    void exigirNoPosto(UUID id, UUID posto) {
        exigirNoPosto(bd.selectFrom(TERMINAL_POS).where(TERMINAL_POS.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)), posto);
    }

    private static void exigirNoPosto(TerminalPosRecord t, UUID posto) {
        if (!posto.equals(t.getPosto())) throw new Recusa(CodigoErro.TERMINAL_DE_OUTRO_POSTO);
    }

    private boolean comCaixaAberto(UUID id) {
        return bd.fetchExists(SESSAO_CAIXA, SESSAO_CAIXA.TERMINAL.eq(id), SESSAO_CAIXA.ESTADO.eq(SessoesDeCaixa.Estado.ABERTA.name()));
    }

    private TerminalPosRecord trancar(UUID id) {
        return bd.selectFrom(TERMINAL_POS).where(TERMINAL_POS.ID.eq(id)).forUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private Terminal consultar(UUID id) {
        return procurar(TERMINAL_POS.ID.eq(id)).getFirst();
    }

    private List<Terminal> procurar(Condition filtro) {
        return bd.select(TERMINAL_POS.ID, TERMINAL_POS.CODIGO, TERMINAL_POS.NOME, TERMINAL_POS.ACTIVO, SESSAO_CAIXA.ID, TERMINAL_POS.POSTO).from(TERMINAL_POS)
            .leftJoin(SESSAO_CAIXA).on(SESSAO_CAIXA.TERMINAL.eq(TERMINAL_POS.ID), SESSAO_CAIXA.ESTADO.eq(SessoesDeCaixa.Estado.ABERTA.name()))
            .where(filtro).orderBy(TERMINAL_POS.CODIGO).fetch(t -> new Terminal(t.value1(), t.value2(), t.value3(), t.value4(), t.value5(), t.value6()));
    }

    /** É a restrição da base que decide: com dois pedidos ao mesmo tempo, um SELECT antes deixava passar os dois. */
    private static void semRepetir(Runnable gravar) {
        try {
            gravar.run();
        } catch (DuplicateKeyException e) {
            throw new Recusa(CodigoErro.TERMINAL_EM_USO);
        }
    }
}
