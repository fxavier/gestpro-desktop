package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.REGISTO_EXTERNO;
import static mz.gestprobd.Tables.RESTAURO;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static mz.gestprobd.Tables.SERIE_LACUNA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.nucleo.HashesDosDocumentos;
import mz.gestpro.nucleo.HashesDosDocumentos.Hashes;
import mz.gestpro.nucleo.Series.Tipo;
import mz.gestprobd.tables.records.RestauroRecord;
import mz.gestprobd.tables.records.SerieDocumentoRecord;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * O Registo externo de séries: um ficheiro fora da base com o último número de cada série. A ordem é COMMIT, registo,
 * resposta; por isso tudo o que saiu está nele, e se ele estiver à frente é a base que recuou (docs/contratos/servidor.md).
 *
 * <p>Quem compara ou grava fá-lo um de cada vez ({@code synchronized}) e lê <b>primeiro o ficheiro e depois a base</b>: ao
 * contrário, o que outro Posto gravasse entre as duas leituras parecia uma base recuada. Aqui dentro a base só se lê, com
 * a ligação que o pedido já tem: esperar por uma tranca ou por outra ligação parava todos os Postos.
 */
@Component
class RegistoDeSeries implements RegistoExterno, SmartInitializingSingleton {
    static final String FICHEIRO = "series/registo.json";
    private static final long ESPACO_MINIMO = 200L << 20;
    private static final int VERSAO = 1;
    private static final Set<Tipo> SEM_CADEIA = EnumSet.of(Tipo.VENDA, Tipo.SESSAO_CAIXA, Tipo.CONTAGEM_STOCK);
    private static final Pattern CHAVE = Pattern.compile("([A-Z]+)(-[A-Z0-9]{4})?/([0-9]{4})");
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final Logger LOG = LoggerFactory.getLogger(RegistoDeSeries.class);

    enum Motivo { REPOSICAO, BASE_ATRASADA, REGISTO_EM_FALTA, REGISTO_DIVERGENTE }

    record Ficheiro(Integer versao, String instalacao, SortedMap<String, Entrada> series) {}

    /** @param data dia de Maputo do último documento */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Entrada(Integer ultimo, LocalDate data, String hash, String hashCompleto, boolean encerrada) {
        static Entrada de(SerieDocumentoRecord s) {
            return new Entrada(RegistoDeSeries.ultimo(s), s.getUltimaData(), s.getUltimoHash(), s.getUltimoHashCompleto(), RegistoDeSeries.encerrada(s));
        }

        Entrada fechada() {
            return new Entrada(ultimo, data, hash, hashCompleto, true);
        }
    }

    /** O nome de uma série: a chave no ficheiro. Não o {@code uuid}, porque depois de uma reposição ela pode renascer com outro. */
    record Nome(Tipo tipo, String prefixo, int ano) {
        static Optional<Nome> de(String chave) {
            var m = CHAVE.matcher(chave);
            if (!m.matches()) return Optional.empty();
            return Arrays.stream(Tipo.values()).filter(t -> t.prefixo().equals(m.group(1))).findFirst()
                .map(t -> new Nome(t, chave.substring(0, chave.indexOf('/')), Integer.parseInt(m.group(3))));
        }
    }

    private final DSLContext bd;
    private final Clock clock;
    private final Ficheiros ficheiros;
    private final IdentidadeDaInstalacao instalacao;
    private final HashesDosDocumentos hashes;
    private final TransactionTemplate transaccao;
    private volatile boolean iniciado;

    RegistoDeSeries(DSLContext bd, Clock clock, Ficheiros ficheiros, IdentidadeDaInstalacao instalacao, HashesDosDocumentos hashes, PlatformTransactionManager gestor) {
        this.bd = bd;
        this.clock = clock;
        this.ficheiros = ficheiros;
        this.instalacao = instalacao;
        this.hashes = hashes;
        this.transaccao = new TransactionTemplate(gestor);
    }

    @Override
    public void afterSingletonsInstantiated() {
        iniciar();
    }

    /** Sem disco, ou com o ficheiro preso, o servidor arranca na mesma: consulta-se, e não se numera até isto passar. */
    @Override
    public void iniciar() {
        if (iniciado) return;
        try {
            transaccao.executeWithoutResult(t -> aoArrancar());
            iniciado = true;
        } catch (Recusa e) {
            LOG.warn("O Registo externo de séries ainda não se pode usar. Tenta-se outra vez no próximo pedido.");
        }
    }

    /**
     * Só se cria a partir da base na primeira execução. Nunca numa base reposta: um registo tirado de uma cópia parecia
     * uma prova. O ficheiro grava-se antes da linha que diz que ele existe: um corte entre os dois não bloqueia ninguém.
     */
    synchronized void aoArrancar() {
        var porDecidir = porDecidir().isPresent();
        if (!bd.fetchExists(REGISTO_EXTERNO)) {
            if (!porDecidir && !existe()) gravar(null, base(), Set.of());
            bd.insertInto(REGISTO_EXTERNO).set(REGISTO_EXTERNO.INICIADO_EM, clock.instant()).onConflictDoNothing().execute();
        }
        if (porDecidir) return;
        var ficheiro = ler();
        var base = base();
        var motivo = ficheiro == null ? Motivo.REGISTO_EM_FALTA : motivo(ficheiro, base);
        if (motivo != null) {
            LOG.warn("As séries e o Registo externo não batem certo: {}. Nada se numera até o administrador decidir.", motivo);
            detectado(motivo);
            return;
        }
        try {
            gravar(ficheiro, base, Set.of());
        } catch (Recusa e) {
            // Fica atrasado: a emissão seguinte acerta-o, ou recusa.
        }
    }

    void detectado(Motivo motivo) {
        bd.insertInto(RESTAURO).set(RESTAURO.ID, UUID.randomUUID()).set(RESTAURO.MOTIVO, motivo.name()).set(RESTAURO.DETECTADO_EM, clock.instant()).execute();
    }

    /**
     * Antes de dar um número, com a série trancada: recusa se a base e o registo não baterem certo ou se não houver espaço,
     * e avança o registo se só estiver atrasado.
     *
     * @return as séries que esta transacção já mexeu. Quem numera ou cria uma acrescenta-a: até ao COMMIT não vai para o registo
     */
    Set<UUID> antesDeNumerar(UUID criada) {
        var minhas = noFim().minhas;
        if (criada != null) minhas.add(criada);
        acertar(minhas);
        exigirEspaco();
        return minhas;
    }

    void exigirEspaco() {
        long livre;
        try {
            livre = ficheiros.espacoLivre();
        } catch (RuntimeException e) {
            throw indisponivel(e);
        }
        if (livre < ESPACO_MINIMO) throw new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL);
    }

    @Override
    public void confirmarNoFim() {
        noFim();
    }

    private NoFim noFim() {
        for (var s : TransactionSynchronizationManager.getSynchronizations()) if (s instanceof NoFim n) return n;
        var novo = new NoFim();
        TransactionSynchronizationManager.registerSynchronization(novo);
        return novo;
    }

    /** Uma excepção em {@code afterCommit} chega a quem chamou, com a transacção já gravada. */
    private class NoFim implements TransactionSynchronization {
        final Set<UUID> minhas = new HashSet<>();

        @Override
        public void afterCommit() {
            try {
                acertar(Set.of());
            } catch (RuntimeException e) {
                if (minhas.isEmpty()) throw e; // um pedido repetido, que não numerou
                if (!(e instanceof Recusa)) LOG.error("O registo não se confirmou depois de emitir", e);
                throw new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL, Map.of("emitido", "sim"));
            }
        }
    }

    /** @param porGravar o que se lê destas ainda pode desfazer-se: não vai para o ficheiro */
    private synchronized void acertar(Set<UUID> porGravar) {
        exigirIniciado();
        var ficheiro = ler();
        var base = base();
        if (motivo(ficheiro, base) != null || porDecidir().isPresent()) throw new Recusa(CodigoErro.SERIES_POR_CONFIRMAR);
        gravar(ficheiro, base, porGravar);
    }

    void exigirIniciado() {
        if (!iniciado) throw new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL);
    }

    /** Depois do COMMIT de uma decisão: a base já tem tudo o que o registo sabia, e é a partir dela que ele se refaz. */
    synchronized void refazer() {
        gravar(ler(), base(), Set.of());
    }

    /**
     * Para entregar ou imprimir um documento. Com o registo desaparecido deixa passar: dali só se sai encerrando as séries,
     * e nenhum número delas volta a sair. Também enquanto não se conseguir criar o primeiro: nada se numera, e os
     * documentos que há são de antes dele.
     */
    void exigir(String serie, int sequencia) {
        if (!iniciado && !bd.fetchExists(REGISTO_EXTERNO)) return;
        if (tem(ler(), serie, sequencia)) return;
        try {
            acertar(Set.of());
        } catch (Recusa e) {
            if (e.codigo() != CodigoErro.SERIES_POR_CONFIRMAR || ler() != null) throw e;
        }
    }

    private static boolean tem(Ficheiro ficheiro, String serie, int sequencia) {
        var entrada = ficheiro == null ? null : ficheiro.series().get(serie);
        return entrada != null && entrada.ultimo() >= sequencia;
    }

    /** Nulo se bate certo ou se o registo está só atrasado. */
    Motivo motivo(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base) {
        // Por criar não é o mesmo que em falta: não há o que decidir.
        if (ficheiro == null) return iniciado ? Motivo.REGISTO_EM_FALTA : null;
        var atrasada = false;
        for (var par : ficheiro.series().entrySet()) {
            var e = par.getValue();
            var s = base.get(par.getKey());
            if (s == null) atrasada = true;
            else if (encerrada(s)) continue; // já não dá números
            else if (e.ultimo() <= ultimo(s) && e.hash() != null && !new Hashes(e.hash(), e.hashCompleto()).equals(hashes(s, e.ultimo()))) return Motivo.REGISTO_DIVERGENTE;
            // Uma base que só recuou não tem documentos mais recentes do que o registo.
            else if (e.ultimo() > ultimo(s) && s.getUltimaData() != null && e.data().isBefore(s.getUltimaData())) return Motivo.REGISTO_DIVERGENTE;
            else if (e.ultimo() > ultimo(s) || e.encerrada()) atrasada = true;
        }
        return atrasada ? Motivo.BASE_ATRASADA : null;
    }

    private Hashes hashes(SerieDocumentoRecord s, int sequencia) {
        if (sequencia == ultimo(s)) return new Hashes(s.getUltimoHash(), s.getUltimoHashCompleto());
        var l = SERIE_LACUNA;
        return bd.select(l.HASH, l.HASH_COMPLETO).from(l).where(l.SERIE.eq(s.getId()), l.ATE.eq(sequencia)).fetchOptional(r -> new Hashes(r.value1(), r.value2()))
            .or(() -> hashes.doNumero(s.getId(), sequencia)).orElse(null);
    }

    Map<String, SerieDocumentoRecord> base() {
        return bd.selectFrom(SERIE_DOCUMENTO).orderBy(SERIE_DOCUMENTO.ANO, SERIE_DOCUMENTO.PREFIXO).fetchMap(RegistoDeSeries::chave);
    }

    Optional<RestauroRecord> porDecidir() {
        return bd.selectFrom(RESTAURO).where(RESTAURO.DECIDIDO_EM.isNull()).fetchOptional();
    }

    private boolean existe() {
        return octetos().isPresent();
    }

    /** Um erro de leitura passa; não é um registo em falta, que obriga a encerrar séries. */
    private Optional<byte[]> octetos() {
        try {
            return ficheiros.ler(FICHEIRO);
        } catch (RuntimeException e) {
            throw indisponivel(e);
        }
    }

    /** Nulo se faltar, não for um registo válido ou for de outra Instalação: vale o mesmo que não haver. */
    Ficheiro ler() {
        var octetos = octetos();
        try {
            var f = octetos.map(b -> JSON.readValue(b, Ficheiro.class)).orElse(null);
            if (f == null || !Integer.valueOf(VERSAO).equals(f.versao()) || !instalacao.id().equals(f.instalacao()) || f.series() == null) return null;
            return f.series().entrySet().stream().allMatch(s -> valida(Nome.de(s.getKey()), s.getValue())) ? f : null;
        } catch (RuntimeException e) {
            LOG.warn("O Registo externo de séries não se lê: {}", e.getClass().getName());
            return null;
        }
    }

    /** Sem data ou sem hash não se dava pela outra história. Uma série encerrada já não dá números: pode ter-lhe faltado o último documento. */
    private static boolean valida(Optional<Nome> nome, Entrada e) {
        if (nome.isEmpty() || e == null || e.ultimo() == null || e.ultimo() < 0 || e.ultimo() == Integer.MAX_VALUE) return false;
        if ((e.hash() == null) != (e.hashCompleto() == null)) return false;
        return e.ultimo() == 0 || e.data() != null && (e.hash() != null || e.encerrada() || SEM_CADEIA.contains(nome.get().tipo()));
    }

    /** Chama-se depois de comparar: aqui um número nunca desce. */
    private void gravar(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base, Set<UUID> porGravar) {
        var series = new TreeMap<String, Entrada>();
        if (ficheiro != null) series.putAll(ficheiro.series());
        base.forEach((chave, s) -> {
            if (!porGravar.contains(s.getId())) series.merge(chave, Entrada.de(s), (antes, agora) -> antes.ultimo() > agora.ultimo() ? antes.fechada() : agora);
        });
        if (ficheiro != null && ficheiro.series().equals(series)) return;
        try {
            ficheiros.gravar(FICHEIRO, JSON.writeValueAsBytes(new Ficheiro(VERSAO, instalacao.id(), series)));
        } catch (RuntimeException e) {
            throw indisponivel(e);
        }
    }

    private static Recusa indisponivel(RuntimeException e) {
        LOG.error("O Registo externo de séries não se consegue ler ou gravar: {}", e.getMessage());
        return new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL);
    }

    static String chave(SerieDocumentoRecord s) {
        return s.getPrefixo() + "/" + s.getAno();
    }

    static int ultimo(SerieDocumentoRecord s) {
        return s.getProximoNumero() - 1;
    }

    static boolean encerrada(SerieDocumentoRecord s) {
        return s.getEncerradaEm() != null;
    }
}
