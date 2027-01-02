package mz.gestpro.compras;

import static mz.gestprobd.Tables.CIRCUITO_APROVACAO;
import static mz.gestprobd.Tables.CIRCUITO_APROVADOR;
import static mz.gestprobd.Tables.CIRCUITO_NIVEL;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.Pessoas.Pessoa;
import mz.gestpro.contratos.Recusa;
import mz.gestprobd.tables.records.CircuitoAprovacaoRecord;
import org.jooq.DSLContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A configuração de quem aprova. O que já corre tem a sua fotografia ({@link Aprovacoes}) e não muda com ela. */
@Service
@Transactional
class Circuitos {
    private static final String DECIDIR = "compras:aprovacao:decidir";

    record Nivel(int nivel, String nome, BigDecimal minimo, BigDecimal maximo, Quorum quorum, Set<UUID> aprovadores) {}

    /** @param niveis por ordem */
    record Dados(String nome, boolean activo, List<Nivel> niveis) {
        Dados {
            niveis = niveis.stream().sorted(Comparator.comparingInt(Nivel::nivel)).toList();
        }
    }

    record Aprovador(UUID id, String nome, boolean podeAprovar) {}

    record NivelComAprovadores(int nivel, String nome, String minimo, String maximo, Quorum quorum, List<Aprovador> aprovadores) {}

    record Circuito(UUID id, Aprovavel tipo, String nome, boolean activo, List<NivelComAprovadores> niveis) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DocumentosDeCompra documentos;
    private final Pessoas pessoas;
    private final Auditoria auditoria;

    Circuitos(DSLContext bd, Clock clock, DocumentosDeCompra documentos, Pessoas pessoas, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.pessoas = pessoas;
        this.auditoria = auditoria;
    }

    List<Circuito> listar() {
        return bd.selectFrom(CIRCUITO_APROVACAO).orderBy(CIRCUITO_APROVACAO.NOME).fetch(this::circuito);
    }

    List<Pessoa> aprovadores() {
        return pessoas.activasCom(DECIDIR);
    }

    Circuito criar(UUID id, Aprovavel tipo, Dados d, UUID autor) {
        documentos.trancar("circuito", id);
        var gravado = bd.fetchOne(CIRCUITO_APROVACAO, CIRCUITO_APROVACAO.ID.eq(id));
        if (gravado != null) {
            if (!gravado.getTipo().equals(tipo.name()) || !dados(gravado).equals(d)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return circuito(gravado);
        }
        exigirQuePodemAprovar(d.niveis());
        var c = bd.newRecord(CIRCUITO_APROVACAO);
        c.setId(id);
        c.setTipo(tipo.name());
        c.setNome(d.nome());
        c.setActivo(d.activo());
        c.setCriadoEm(clock.instant());
        semRepetir(c::insert);
        gravarNiveis(id, d.niveis());
        auditoria.registar("circuito_aprovacao", id.toString(), "CRIAR", Map.of(), Map.of("tipo", tipo, "nome", d.nome(), "activo", d.activo(), "niveis", d.niveis()), autor);
        return circuito(c);
    }

    Circuito alterar(UUID id, Dados d, UUID autor) {
        var c = trancar(id);
        exigirQuePodemAprovar(d.niveis());
        var antes = dados(c);
        if (antes.equals(d)) return circuito(c);
        c.setNome(d.nome());
        c.setActivo(d.activo());
        semRepetir(c::update);
        if (!antes.niveis().equals(d.niveis())) {
            bd.deleteFrom(CIRCUITO_NIVEL).where(CIRCUITO_NIVEL.CIRCUITO.eq(id)).execute();
            gravarNiveis(id, d.niveis());
        }
        auditoria.registar("circuito_aprovacao", id.toString(), "ALTERAR", mudou(antes, d), mudou(d, antes), autor);
        return circuito(c);
    }

    /** Desactivar não olha para os aprovadores: um que já não possa aprovar é uma boa razão para o fazer. */
    Circuito activar(UUID id, boolean activo, UUID autor) {
        var c = trancar(id);
        if (c.getActivo() == activo) return circuito(c);
        if (activo) exigirQuePodemAprovar(niveis(id));
        c.setActivo(activo);
        semRepetir(c::update);
        auditoria.registar("circuito_aprovacao", id.toString(), activo ? "ACTIVAR" : "DESACTIVAR", Map.of("activo", !activo), Map.of("activo", activo), autor);
        return circuito(c);
    }

    /** O nome de cada um, pelo id. Recusa se algum estiver desactivado ou não puder aprovar. */
    Map<UUID, String> exigirQuePodemAprovar(List<Nivel> niveis) {
        var podem = aprovadores().stream().collect(Collectors.toMap(Pessoa::id, Pessoa::nome));
        var todos = dosNiveis(niveis);
        var naoPodem = todos.stream().filter(a -> !podem.containsKey(a)).collect(Collectors.toSet());
        if (!naoPodem.isEmpty()) {
            var nomes = pessoas.nomes(naoPodem);
            throw new Recusa(CodigoErro.APROVADOR_SEM_PERMISSAO, Map.of("nomes", naoPodem.stream().map(a -> nomes.getOrDefault(a, a.toString())).sorted().collect(Collectors.joining("; "))));
        }
        return podem;
    }

    /** Por ordem. */
    List<Nivel> niveis(UUID circuito) {
        var aprovadores = bd.selectFrom(CIRCUITO_APROVADOR).where(CIRCUITO_APROVADOR.CIRCUITO.eq(circuito)).fetchGroups(CIRCUITO_APROVADOR.NIVEL, CIRCUITO_APROVADOR.UTILIZADOR);
        return bd.selectFrom(CIRCUITO_NIVEL).where(CIRCUITO_NIVEL.CIRCUITO.eq(circuito)).orderBy(CIRCUITO_NIVEL.NIVEL)
            .fetch(n -> new Nivel(n.getNivel(), n.getNome(), n.getMinimo(), n.getMaximo(), Quorum.valueOf(n.getQuorum()), Set.copyOf(aprovadores.get(n.getNivel()))));
    }

    private static Set<UUID> dosNiveis(List<Nivel> niveis) {
        return niveis.stream().flatMap(n -> n.aprovadores().stream()).collect(Collectors.toSet());
    }

    private CircuitoAprovacaoRecord trancar(UUID id) {
        return bd.selectFrom(CIRCUITO_APROVACAO).where(CIRCUITO_APROVACAO.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    /** São os índices únicos que decidem: com dois pedidos ao mesmo tempo, um SELECT antes deixava passar os dois. */
    private static void semRepetir(Runnable gravar) {
        try {
            gravar.run();
        } catch (DuplicateKeyException e) {
            throw new Recusa(e.getMessage().contains("um_circuito_activo") ? CodigoErro.CIRCUITO_ACTIVO_REPETIDO : CodigoErro.CIRCUITO_EM_USO);
        }
    }

    private void gravarNiveis(UUID circuito, List<Nivel> niveis) {
        bd.batchInsert(niveis.stream().map(n -> {
            var r = bd.newRecord(CIRCUITO_NIVEL);
            r.setCircuito(circuito);
            r.setNivel(n.nivel());
            r.setNome(n.nome());
            r.setMinimo(n.minimo());
            r.setMaximo(n.maximo());
            r.setQuorum(n.quorum().name());
            return r;
        }).toList()).execute();
        bd.batchInsert(niveis.stream().flatMap(n -> n.aprovadores().stream().map(a -> {
            var r = bd.newRecord(CIRCUITO_APROVADOR);
            r.setCircuito(circuito);
            r.setNivel(n.nivel());
            r.setUtilizador(a);
            return r;
        })).toList()).execute();
    }

    private Dados dados(CircuitoAprovacaoRecord c) {
        return new Dados(c.getNome(), c.getActivo(), niveis(c.getId()));
    }

    /** O que {@code deste} tem de diferente do outro. */
    private static Map<String, Object> mudou(Dados deste, Dados outro) {
        var m = new LinkedHashMap<String, Object>();
        if (!deste.nome().equals(outro.nome())) m.put("nome", deste.nome());
        if (deste.activo() != outro.activo()) m.put("activo", deste.activo());
        if (!deste.niveis().equals(outro.niveis())) m.put("niveis", deste.niveis());
        return m;
    }

    private Circuito circuito(CircuitoAprovacaoRecord c) {
        var niveis = niveis(c.getId());
        var nomes = pessoas.nomes(dosNiveis(niveis));
        var podem = aprovadores().stream().map(Pessoa::id).collect(Collectors.toSet());
        return new Circuito(c.getId(), Aprovavel.valueOf(c.getTipo()), c.getNome(), c.getActivo(), niveis.stream().map(n -> new NivelComAprovadores(n.nivel(), n.nome(), n.minimo().toPlainString(),
            n.maximo().toPlainString(), n.quorum(), n.aprovadores().stream().map(a -> new Aprovador(a, nomes.get(a), podem.contains(a))).sorted(Comparator.comparing(Aprovador::nome)).toList())).toList());
    }
}
