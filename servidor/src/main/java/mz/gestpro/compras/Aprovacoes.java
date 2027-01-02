package mz.gestpro.compras;

import static mz.gestprobd.Tables.APROVACAO_APROVADOR;
import static mz.gestprobd.Tables.APROVACAO_DECISAO;
import static mz.gestprobd.Tables.APROVACAO_NIVEL;
import static mz.gestprobd.Tables.CIRCUITO_APROVACAO;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * As aprovações de uma requisição ou de um pedido. Não sabe nada do documento: quem chama tranca-o, vê o estado dele e muda-o conforme a resposta.
 * Ao enviar: {@link #trancarCircuito}, só depois a tranca do documento, e {@link #abrir}. Ao decidir: a tranca do documento e {@link #decidir}.
 */
@Component
class Aprovacoes {
    /** @param id nulo se não houver circuito activo */
    record CircuitoEmVigor(Aprovavel tipo, UUID id) {}

    record Decisao(int nivel, boolean aprovada, String observacoes) {}

    enum Resultado { ESPERA, APROVADO, REJEITADO }

    record Aprovador(UUID id, String nome) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DecisaoTomada(UUID por, boolean aprovada, String observacoes, Instant em) {}

    record Nivel(int nivel, String nome, Quorum quorum, boolean corrente, List<Aprovador> aprovadores, List<DecisaoTomada> decisoes) {
        boolean completo() {
            return decisoes.stream().filter(DecisaoTomada::aprovada).count() >= quorum.de(aprovadores.size());
        }
    }

    private final DSLContext bd;
    private final Clock clock;
    private final Circuitos circuitos;

    Aprovacoes(DSLContext bd, Clock clock, Circuitos circuitos) {
        this.bd = bd;
        this.clock = clock;
        this.circuitos = circuitos;
    }

    /** O circuito não muda até ao fim da transacção. Chama-se antes de trancar o documento. */
    CircuitoEmVigor trancarCircuito(Aprovavel tipo) {
        return new CircuitoEmVigor(tipo, bd.select(CIRCUITO_APROVACAO.ID).from(CIRCUITO_APROVACAO).where(CIRCUITO_APROVACAO.TIPO.eq(tipo.name())).and(CIRCUITO_APROVACAO.ACTIVO)
            .forShare().fetchOne(CIRCUITO_APROVACAO.ID));
    }

    /**
     * Fotografa no documento os níveis que este valor pede, e quem os decide.
     *
     * @return falso se não houver circuito: o documento está aprovado
     */
    boolean abrir(CircuitoEmVigor circuito, UUID documento, BigDecimal valor) {
        if (circuito.id() == null) return false;
        var todos = circuitos.niveis(circuito.id());
        var niveis = todos.stream().filter(n -> n.minimo().compareTo(valor) <= 0 && n.maximo().compareTo(valor) >= 0).toList();
        if (niveis.isEmpty()) niveis = List.of(todos.getLast());
        var nomes = circuitos.exigirQuePodemAprovar(niveis);
        for (var n : niveis) {
            var g = bd.newRecord(APROVACAO_NIVEL);
            g.setId(UUID.randomUUID());
            switch (circuito.tipo()) {
                case REQUISICAO_COMPRA -> g.setRequisicao(documento);
                case PEDIDO_COMPRA -> g.setPedido(documento);
            }
            g.setNivel(n.nivel());
            g.setNome(n.nome());
            g.setQuorum(n.quorum().name());
            g.insert();
            bd.batchInsert(n.aprovadores().stream().map(a -> {
                var r = bd.newRecord(APROVACAO_APROVADOR);
                r.setNivel(g.getId());
                r.setUtilizador(a);
                r.setUtilizadorNome(nomes.get(a));
                return r;
            }).toList()).execute();
        }
        return true;
    }

    /** O documento já está trancado, e ainda à espera de aprovação. */
    Resultado decidir(Aprovavel tipo, UUID documento, Decisao d, UUID autor) {
        if (!d.aprovada() && d.observacoes() == null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var corrente = niveis(tipo, documento, true).stream().filter(Nivel::corrente).findFirst().orElseThrow(Aprovacoes::encerrada);
        if (corrente.nivel() != d.nivel() || corrente.aprovadores().stream().noneMatch(a -> a.id().equals(autor)) || corrente.decisoes().stream().anyMatch(x -> x.por().equals(autor))) throw encerrada();
        var r = bd.newRecord(APROVACAO_DECISAO);
        r.setNivel(bd.select(APROVACAO_NIVEL.ID).from(APROVACAO_NIVEL).where(de(tipo, documento)).and(APROVACAO_NIVEL.NIVEL.eq(d.nivel())).fetchSingle(APROVACAO_NIVEL.ID));
        r.setUtilizador(autor);
        r.setAprovada(d.aprovada());
        r.setObservacoes(d.observacoes());
        r.setDecididaEm(clock.instant());
        r.insert();
        if (!d.aprovada()) return Resultado.REJEITADO;
        return niveis(tipo, documento, true).stream().anyMatch(Nivel::corrente) ? Resultado.ESPERA : Resultado.APROVADO;
    }

    static Recusa encerrada() {
        return new Recusa(CodigoErro.APROVACAO_ENCERRADA);
    }

    /** Por ordem. @param aDecorrer se o documento ainda espera por aprovação: sem isso nenhum nível é o corrente */
    List<Nivel> niveis(Aprovavel tipo, UUID documento, boolean aDecorrer) {
        var fotografados = bd.selectFrom(APROVACAO_NIVEL).where(de(tipo, documento)).orderBy(APROVACAO_NIVEL.NIVEL).fetch();
        var ids = fotografados.getValues(APROVACAO_NIVEL.ID);
        var aprovadores = bd.selectFrom(APROVACAO_APROVADOR).where(APROVACAO_APROVADOR.NIVEL.in(ids)).fetch().stream()
            .collect(Collectors.groupingBy(a -> a.getNivel(), Collectors.mapping(a -> new Aprovador(a.getUtilizador(), a.getUtilizadorNome()), Collectors.toList())));
        var decisoes = bd.selectFrom(APROVACAO_DECISAO).where(APROVACAO_DECISAO.NIVEL.in(ids)).orderBy(APROVACAO_DECISAO.DECIDIDA_EM, APROVACAO_DECISAO.UTILIZADOR).fetch().stream()
            .collect(Collectors.groupingBy(d -> d.getNivel(), Collectors.mapping(d -> new DecisaoTomada(d.getUtilizador(), d.getAprovada(), d.getObservacoes(), d.getDecididaEm()), Collectors.toList())));
        var niveis = new ArrayList<Nivel>();
        boolean falta = aDecorrer;
        for (var f : fotografados) {
            var n = new Nivel(f.getNivel(), f.getNome(), Quorum.valueOf(f.getQuorum()), falta, aprovadores.get(f.getId()).stream().sorted(Comparator.comparing(Aprovador::nome)).toList(),
                decisoes.getOrDefault(f.getId(), List.of()));
            if (falta && n.completo()) n = new Nivel(n.nivel(), n.nome(), n.quorum(), false, n.aprovadores(), n.decisoes());
            else falta = false;
            niveis.add(n);
        }
        return niveis;
    }

    private static Condition de(Aprovavel tipo, UUID documento) {
        return switch (tipo) {
            case REQUISICAO_COMPRA -> APROVACAO_NIVEL.REQUISICAO.eq(documento);
            case PEDIDO_COMPRA -> APROVACAO_NIVEL.PEDIDO.eq(documento);
        };
    }
}
