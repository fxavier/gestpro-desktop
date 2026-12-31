package mz.gestpro.vendaspos;

import static mz.gestprobd.Tables.SESSAO_POS;
import static mz.gestprobd.Tables.TERMINAL_ARMAZEM;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.caixa.AoTerminarCaixa;
import mz.gestpro.caixa.Caixas;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.inventario.Armazens;
import mz.gestprobd.tables.records.SessaoPosRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * De que armazém vende cada Terminal, e quem está a vender em cada caixa. Tranca-se sempre a sessão POS antes da sessão de caixa,
 * como em docs/contratos/servidor.md.
 */
@Service
@Transactional
class SessoesPos implements AoTerminarCaixa, UsoDoModulo {
    /** @param terminal o do caixa */
    record Sessao(SessaoPosRecord dados, UUID terminal) {}

    private static final Condition ABERTA = SESSAO_POS.FECHADA_EM.isNull();

    private final DSLContext bd;
    private final Clock clock;
    private final Caixas caixas;
    private final Armazens armazens;
    private final Auditoria auditoria;

    SessoesPos(DSLContext bd, Clock clock, Caixas caixas, Armazens armazens, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.caixas = caixas;
        this.armazens = armazens;
        this.auditoria = auditoria;
    }

    @Override
    public Modulo modulo() {
        return Modulo.VENDAS_POS;
    }

    /** Sem armazém definido não se abre sessão, e sem sessão não se vende. */
    @Override
    public boolean jaUsado() {
        return bd.fetchExists(TERMINAL_ARMAZEM);
    }

    void definirArmazem(UUID terminal, UUID armazem, UUID autor) {
        armazens.exigirActivo(armazem);
        var antes = bd.selectFrom(TERMINAL_ARMAZEM).where(TERMINAL_ARMAZEM.TERMINAL.eq(terminal)).forUpdate().fetchOptional(TERMINAL_ARMAZEM.ARMAZEM);
        if (antes.filter(armazem::equals).isPresent()) return;
        try {
            bd.insertInto(TERMINAL_ARMAZEM).set(TERMINAL_ARMAZEM.TERMINAL, terminal).set(TERMINAL_ARMAZEM.ARMAZEM, armazem)
                .onConflict(TERMINAL_ARMAZEM.TERMINAL).doUpdate().set(TERMINAL_ARMAZEM.ARMAZEM, armazem).execute();
        } catch (DataIntegrityViolationException e) {
            // O armazém já se viu que existe: o que falta é o Terminal.
            throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        }
        auditoria.registar("terminal_armazem", terminal.toString(), "DEFINIR", antes.map(a -> Map.of("armazem", a.toString())).orElse(Map.of()),
            Map.of("armazem", armazem.toString()), autor);
    }

    Optional<UUID> armazem(UUID terminal) {
        return bd.selectFrom(TERMINAL_ARMAZEM).where(TERMINAL_ARMAZEM.TERMINAL.eq(terminal)).fetchOptional(TERMINAL_ARMAZEM.ARMAZEM);
    }

    UUID exigirArmazem(UUID terminal) {
        return armazem(terminal).orElseThrow(() -> new Recusa(CodigoErro.TERMINAL_SEM_ARMAZEM));
    }

    /** A do próprio no caixa aberto deste Terminal: a que já tiver, ou uma nova. */
    Sessao abrir(UUID terminal, UtilizadorAutenticado autor) {
        caixas.exigirNoPosto(terminal, autor.posto());
        var caixa = caixas.abertaNoTerminal(terminal).orElseThrow(() -> new Recusa(CodigoErro.TERMINAL_SEM_CAIXA)).sessao();
        exigirArmazem(terminal);
        fecharOrfas(autor.id());

        // Dois pedidos ao mesmo tempo: o segundo espera pelo índice único e fica com a sessão do primeiro.
        bd.insertInto(SESSAO_POS).set(SESSAO_POS.ID, UUID.randomUUID()).set(SESSAO_POS.SESSAO_CAIXA, caixa).set(SESSAO_POS.OPERADOR, autor.id())
            .set(SESSAO_POS.ABERTA_EM, clock.instant()).onConflict(SESSAO_POS.SESSAO_CAIXA, SESSAO_POS.OPERADOR).where(ABERTA).doNothing().execute();
        var sessao = bd.selectFrom(SESSAO_POS).where(ABERTA, SESSAO_POS.SESSAO_CAIXA.eq(caixa), SESSAO_POS.OPERADOR.eq(autor.id())).forShare().fetchOptional();
        // Só depois da sessão POS. Se o caixa fechou entretanto, isto desfaz a que se abriu.
        caixas.exigirAberta(caixa, autor.posto());
        return new Sessao(sessao.orElseThrow(() -> new Recusa(CodigoErro.SESSAO_POS_FECHADA)), terminal);
    }

    /** Uma sessão aberta enquanto o caixa fechava escapou ao gancho. Já não vende, mas ficava aberta para sempre. */
    private void fecharOrfas(UUID operador) {
        var orfas = abertasDe(operador).stream().filter(s -> !caixas.situacao(s.getSessaoCaixa()).aberta()).map(SessaoPosRecord::getId).toList();
        if (!orfas.isEmpty()) fechar(SESSAO_POS.ID.in(orfas));
    }

    private List<SessaoPosRecord> abertasDe(UUID operador) {
        return bd.selectFrom(SESSAO_POS).where(ABERTA, SESSAO_POS.OPERADOR.eq(operador)).fetch();
    }

    /** Repetir devolve-a como ficou, também se foi o caixa a fechá-la. */
    Sessao fechar(UUID id, UUID autor) {
        exigirPropria(obter(id), autor);
        fechar(SESSAO_POS.ID.eq(id));
        var s = obter(id);
        return new Sessao(s, caixas.situacao(s.getSessaoCaixa()).terminal());
    }

    /** Espera pelas vendas que estiverem a meio nestas sessões; as que vierem depois já as encontram fechadas. */
    private void fechar(Condition quais) {
        var ids = bd.select(SESSAO_POS.ID).from(SESSAO_POS).where(quais, ABERTA).orderBy(SESSAO_POS.ID).forUpdate().fetch(SESSAO_POS.ID);
        if (!ids.isEmpty()) bd.update(SESSAO_POS).set(SESSAO_POS.FECHADA_EM, clock.instant()).where(SESSAO_POS.ID.in(ids)).execute();
    }

    @Override
    public void antesDeTerminar(UUID sessaoCaixa) {
        fechar(SESSAO_POS.SESSAO_CAIXA.eq(sessaoCaixa));
    }

    SessaoPosRecord obter(UUID id) {
        return bd.fetchOptional(SESSAO_POS, SESSAO_POS.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static void exigirPropria(SessaoPosRecord s, UUID autor) {
        if (!s.getOperador().equals(autor)) throw new Recusa(CodigoErro.SESSAO_POS_DE_OUTRO);
    }

    /** Aberta e do próprio, até ao fim da transacção de quem chama. */
    @Transactional(propagation = Propagation.MANDATORY)
    void trancarPropria(UUID id, UUID autor) {
        var s = bd.selectFrom(SESSAO_POS).where(SESSAO_POS.ID.eq(id)).forShare().fetchSingle();
        exigirPropria(s, autor);
        if (s.getFechadaEm() != null) throw new Recusa(CodigoErro.SESSAO_POS_FECHADA);
    }

    /** O caixa onde o autor está a vender, neste Posto, com a sessão POS trancada. Num Posto só funciona um Terminal. */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID trancarADoPosto(UtilizadorAutenticado autor) {
        for (var s : abertasDe(autor.id())) {
            var caixa = caixas.situacao(s.getSessaoCaixa());
            if (!caixa.aberta() || !autor.posto().equals(caixa.posto())) continue;
            trancarPropria(s.getId(), autor.id());
            return s.getSessaoCaixa();
        }
        throw new Recusa(CodigoErro.SESSAO_POS_FECHADA);
    }
}
