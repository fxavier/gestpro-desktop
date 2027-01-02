package mz.gestpro.nucleo.series;

import static mz.gestprobd.Tables.REGISTO_EXTERNO;
import static mz.gestprobd.Tables.RESTAURO;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static mz.gestprobd.Tables.SERIE_LACUNA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.nucleo.CopiaDoRegisto;
import mz.gestpro.nucleo.HashesDosDocumentos;
import mz.gestpro.nucleo.HashesDosDocumentos.Hashes;
import mz.gestpro.nucleo.RegistoParaCopiar;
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
class RegistoDeSeries implements RegistoExterno, RegistoParaCopiar, SmartInitializingSingleton {
    static final String FICHEIRO = "series/registo.json";
    static final String MOSTRADO = "series/mostrado.json";
    private static final long ESPACO_MINIMO = 200L << 20;
    private static final int VERSAO = 1;
    /** «ENS-» marca uma base de ensaio (docs/contratos/servidor.md); nenhum tipo pode ter esse prefixo. */
    private static final Pattern CHAVE = Pattern.compile("(?:ENS-)?([A-Z]+)(-[A-Z0-9]{4})?/([0-9]{4})");
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final Logger LOG = LoggerFactory.getLogger(RegistoDeSeries.class);

    enum Motivo { REPOSICAO, BASE_ATRASADA, REGISTO_EM_FALTA, REGISTO_DIVERGENTE }

    /** @param historia ao acaso; a mesma da base, ou o ficheiro é de outra história */
    record Ficheiro(Integer versao, String instalacao, UUID historia, SortedMap<String, Entrada> series) {}

    /** Embrulhado: quem ponha este ficheiro no lugar do registo local não ganha uma prova. */
    record NoDestino(Instant copiadoEm, Ficheiro registo) {}

    /**
     * O que o destino mostrou à frente do registo local, um por história. Fica na pasta de dados porque a base se troca. Nunca
     * se apaga: compara-se com o que há, e deixa de contar por si.
     */
    record Mostrado(Integer versao, String instalacao, List<Ficheiro> registos) {}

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
    private final CopiaDoRegisto copia;
    private final TransactionTemplate transaccao;
    private volatile boolean iniciado;
    private volatile Recusa porqueNaoIniciou = indisponivel("gravacao");

    RegistoDeSeries(DSLContext bd, Clock clock, Ficheiros ficheiros, IdentidadeDaInstalacao instalacao, HashesDosDocumentos hashes, CopiaDoRegisto copia,
            PlatformTransactionManager gestor) {
        this.bd = bd;
        this.clock = clock;
        this.ficheiros = ficheiros;
        this.instalacao = instalacao;
        this.hashes = hashes;
        this.copia = copia;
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
            // Antes do registo local (ao contrário, parecia à frente dele) e sem uma ligação à base presa: pode demorar.
            var destino = doDestino().ficheiro();
            transaccao.executeWithoutResult(t -> aoArrancar(destino));
            iniciado = true;
        } catch (Recusa e) {
            porqueNaoIniciou = e;
            LOG.warn("O Registo externo de séries ainda não se pode usar. Tenta-se outra vez no próximo pedido.");
        }
    }

    /**
     * Só se cria a partir da base na primeira execução. Nunca numa base reposta: um registo tirado de uma cópia parecia
     * uma prova. O ficheiro grava-se antes do COMMIT da história: um corte entre os dois deixa um ficheiro igual à base, e
     * ela fica com a história dele. Qualquer outro ficheiro, com a base ainda sem história, é de outra.
     */
    synchronized void aoArrancar(Ficheiro destino) {
        // Se o destino tem um registo, esta não é a primeira execução: a base é de antes dele.
        if (porDecidir().isEmpty() && historia() == null && (existe() || destino == null)) {
            if (!existe()) gravar(UUID.randomUUID(), null, base(), Set.of());
            var feito = ler();
            if (feito != null && feito.series().equals(juntar(null, base(), Set.of()))) guardarHistoria(feito.historia());
        }
        anotarDesmentido(destino);
        if (porDecidir().isPresent()) return;
        var ficheiro = ler();
        var base = base();
        var motivo = ficheiro == null ? Motivo.REGISTO_EM_FALTA : motivo(ficheiro, base, destino);
        if (motivo != null) {
            LOG.warn("As séries e o Registo externo não batem certo: {}. Nada se numera até o administrador decidir.", motivo);
            detectado(motivo);
            return;
        }
        try {
            gravar(ficheiro.historia(), ficheiro, base, Set.of());
        } catch (Recusa e) {
            // Fica atrasado: a emissão seguinte acerta-o, ou recusa.
        }
    }

    /** A que esta base conta agora. Nula antes de haver registo. */
    private UUID historia() {
        return bd.select(REGISTO_EXTERNO.HISTORIA).from(REGISTO_EXTERNO).orderBy(REGISTO_EXTERNO.ORDEM.desc()).limit(1).fetchOne(REGISTO_EXTERNO.HISTORIA);
    }

    private void guardarHistoria(UUID historia) {
        bd.insertInto(REGISTO_EXTERNO).set(REGISTO_EXTERNO.HISTORIA, historia).set(REGISTO_EXTERNO.INICIADA_EM, clock.instant()).execute();
    }

    /**
     * Ao encerrar sem prova. O ficheiro só a recebe depois do COMMIT ({@link #refazer}): até lá, ou se houver um corte, os
     * dois não combinam, e isso nunca é prova.
     */
    void novaHistoria(Ficheiro destino) {
        // Ficam conhecidas, e deixadas para trás: senão, a cópia no destino voltava a parecer mais recente do que esta base.
        var vistas = new ArrayList<>(mostrados());
        if (destino != null) vistas.add(destino);
        for (var v : vistas) if (!conhece(v.historia())) guardarHistoria(v.historia());
        guardarHistoria(UUID.randomUUID());
    }

    void detectado(Motivo motivo) {
        // Outro pedido pode ter dado por isso ao mesmo tempo.
        bd.insertInto(RESTAURO).set(RESTAURO.ID, UUID.randomUUID()).set(RESTAURO.MOTIVO, motivo.name()).set(RESTAURO.DETECTADO_EM, clock.instant()).onConflictDoNothing().execute();
    }

    /**
     * Fica escrito que o destino está à frente do registo local, para isso valer mesmo que a pen se tire, se troque ou se
     * estrague a seguir. Primeiro na pasta de dados e depois na base, que se pode trocar. Com uma transacção que só faça
     * isto: a recusa que se segue desfazia-o. Sem registo local guarda-se sempre, porque pode voltar um antigo; só desmente se
     * a base também estiver atrás.
     */
    private synchronized void anotarDesmentido(Ficheiro destino) {
        var local = ler();
        var aFrente = aFrente(destino, local);
        if (destino != null && (aFrente || local == null)) guardarMostrado(destino);
        if (!aFrente && !desmentido(local, base())) return;
        if (porDecidir().isEmpty()) {
            LOG.warn("O Registo externo de séries está atrás do que o destino mostrou, ou o que ele mostrou (series/mostrado.json) não se percebe. Nada se numera até o administrador decidir.");
            detectado(local == null ? Motivo.REGISTO_EM_FALTA : Motivo.REGISTO_DIVERGENTE);
        }
        bd.update(RESTAURO).set(RESTAURO.DESMENTIDO_EM, clock.instant()).where(RESTAURO.DECIDIDO_EM.isNull(), RESTAURO.DESMENTIDO_EM.isNull()).execute();
    }

    /**
     * O que o destino já mostrou. Um ficheiro que não se perceba conta como uma história que ninguém conhece: desmente até se
     * encerrar, e a decisão deixa-a conhecida. O nome dela sai do que lá está, para ser sempre a mesma.
     */
    List<Ficheiro> mostrados() {
        var octetos = octetos(MOSTRADO);
        if (octetos.isEmpty()) return List.of();
        try {
            var m = JSON.readValue(octetos.get(), Mostrado.class);
            if (m != null && Integer.valueOf(VERSAO).equals(m.versao()) && instalacao.id().equals(m.instalacao()) && m.registos() != null
                && m.registos().stream().allMatch(f -> f != null && vale(f))) return m.registos();
        } catch (RuntimeException e) {
            // Quem desmente avisa: aqui passa-se a cada número, também depois de encerrar.
        }
        return List.of(new Ficheiro(VERSAO, instalacao.id(), UUID.nameUUIDFromBytes(octetos.get()), new TreeMap<>()));
    }

    /** Por série fica o número maior: uma pen mais antiga não apaga o que outra mostrou. */
    private void guardarMostrado(Ficheiro destino) {
        var antes = mostrados();
        var series = new TreeMap<>(destino.series());
        var registos = new ArrayList<Ficheiro>();
        for (var m : antes) {
            if (!m.historia().equals(destino.historia())) registos.add(m);
            else m.series().forEach((chave, e) -> series.merge(chave, e, (novo, velho) -> novo.ultimo() > velho.ultimo() ? novo : velho));
        }
        var junto = new Ficheiro(VERSAO, instalacao.id(), destino.historia(), series);
        if (antes.contains(junto)) return;
        registos.add(junto);
        escrever(MOSTRADO, new Mostrado(VERSAO, instalacao.id(), registos));
    }

    private boolean desmentido(Ficheiro local, Map<String, SerieDocumentoRecord> base) {
        return mostrados().stream().anyMatch(m -> desmente(m, local, base));
    }

    /**
     * Se, com o que há agora na base e no registo, se podia voltar a dar um número que o destino mostrou. Uma série encerrada
     * já não dá números, e uma história que se deixou para trás já não tem séries abertas.
     */
    private boolean desmente(Ficheiro mostrado, Ficheiro local, Map<String, SerieDocumentoRecord> base) {
        if (!mostrado.historia().equals(historia())) return !conhece(mostrado.historia());
        var registo = local != null && local.historia().equals(mostrado.historia()) ? local.series() : Map.<String, Entrada>of();
        return mostrado.series().entrySet().stream().anyMatch(par -> {
            var m = par.getValue();
            var s = base.get(par.getKey());
            var e = registo.get(par.getKey());
            if (s != null && encerrada(s)) return false;
            if (s == null && e == null || Math.max(s == null ? 0 : ultimo(s), e == null ? 0 : e.ultimo()) < m.ultimo()) return true;
            // O número está lá. Se for de outro documento, saiu duas vezes; a meio de uma lacuna não se sabe.
            var este = s != null && ultimo(s) >= m.ultimo() ? hashes(s, m.ultimo()) : e != null && e.ultimo().equals(m.ultimo()) ? new Hashes(e.hash(), e.hashCompleto()) : null;
            return m.hash() != null && este != null && !este.equals(new Hashes(m.hash(), m.hashCompleto()));
        });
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
            throw indisponivel("gravacao", e);
        }
        if (livre < ESPACO_MINIMO) throw indisponivel("gravacao");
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
                throw com(e, "emitido");
            }
        }
    }

    /** @param porGravar o que se lê destas ainda pode desfazer-se: não vai para o ficheiro */
    private synchronized void acertar(Set<UUID> porGravar) {
        exigirIniciado();
        var ficheiro = ler();
        var base = base();
        if (motivo(ficheiro, base) != null || porDecidir().isPresent() || desmentido(ficheiro, base)) throw new Recusa(CodigoErro.SERIES_POR_CONFIRMAR);
        gravar(ficheiro.historia(), ficheiro, base, porGravar);
    }

    void exigirIniciado() {
        if (!iniciado) throw new Recusa(porqueNaoIniciou.codigo(), porqueNaoIniciou.detalhes());
    }

    /** Depois do COMMIT de uma decisão: a base já tem tudo o que o registo sabia, e é a partir dela que ele se refaz. */
    synchronized void refazer() {
        gravar(historia(), ler(), base(), Set.of());
    }

    /**
     * Para entregar ou imprimir um documento. Só o último da série pode não ter saído: para numerar o seguinte, este já
     * tinha de estar no registo. Com a série encerrada também se confere: se a decisão não chegou ao registo, uma cópia de
     * antes dela ainda bate certo com ele e volta a dar o número. Com o registo desaparecido deixa passar: dali só se sai encerrando as séries,
     * e nenhum número delas volta a sair. Também enquanto não se conseguir criar o primeiro: nada se numera, e os
     * documentos que há são de antes dele.
     */
    void exigir(SerieDocumentoRecord serie, int sequencia) {
        if (sequencia < ultimo(serie)) return;
        if (!iniciado && !bd.fetchExists(REGISTO_EXTERNO)) return;
        if (tem(ler(), serie, sequencia)) return;
        try {
            acertar(Set.of());
        } catch (Recusa e) {
            if (e.codigo() != CodigoErro.SERIES_POR_CONFIRMAR || ler() != null) throw e;
        }
    }

    /** O número não chega: depois de duas reposições à mão, o do registo pode ser de outro documento. */
    private boolean tem(Ficheiro ficheiro, SerieDocumentoRecord serie, int sequencia) {
        var e = ficheiro == null ? null : ficheiro.series().get(chave(serie));
        if (e == null || e.ultimo() < sequencia) return false;
        return e.ultimo() > sequencia || e.hash() == null || new Hashes(e.hash(), e.hashCompleto()).equals(hashes(serie, sequencia));
    }

    /** Como {@link #motivo(Ficheiro, Map)}, com o que está no destino das cópias: à frente do local, foi este que recuou. */
    Motivo motivo(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base, Ficheiro destino) {
        var motivo = motivo(ficheiro, base);
        return (motivo == null || motivo == Motivo.BASE_ATRASADA) && aFrente(destino, ficheiro) ? Motivo.REGISTO_DIVERGENTE : motivo;
    }

    /**
     * Numa Instalação sã nunca acontece: o destino só recebe o que já está no registo local. O de uma história que esta base
     * já deixou para trás não conta; o de uma que ela não conhece quer dizer que ela é de antes.
     */
    private boolean aFrente(Ficheiro destino, Ficheiro local) {
        if (destino == null || local == null) return false;
        if (!destino.historia().equals(historia())) return !conhece(destino.historia());
        return destino.series().entrySet().stream().anyMatch(d -> {
            var l = local.series().get(d.getKey());
            return l == null || l.ultimo() < d.getValue().ultimo() || l.ultimo().equals(d.getValue().ultimo()) && !Objects.equals(l.hash(), d.getValue().hash());
        });
    }

    private boolean conhece(UUID historia) {
        return bd.fetchExists(REGISTO_EXTERNO, REGISTO_EXTERNO.HISTORIA.eq(historia));
    }

    /** @param ficheiro nulo se não houver, ou não prestar: do destino nada depende para vender */
    record Destino(CopiaDoRegisto.Estado estado, Ficheiro ficheiro) {}

    /** Lê-se sempre antes do registo local e fora de qualquer transacção: o disco pode não responder. */
    private Destino doDestino() {
        var lido = copia.ler();
        var ficheiro = noDestino(lido.octetos());
        return new Destino(lido.octetos().isPresent() && ficheiro == null ? CopiaDoRegisto.Estado.ILEGIVEL : lido.estado(), ficheiro);
    }

    /** O mesmo, e se ele desmentir o registo local fica escrito. */
    Destino ouvirODestino() {
        var destino = doDestino();
        if (iniciado) transaccao.executeWithoutResult(t -> anotarDesmentido(destino.ficheiro()));
        return destino;
    }

    private Ficheiro noDestino(Optional<byte[]> octetos) {
        try {
            return octetos.map(b -> JSON.readValue(b, NoDestino.class)).map(NoDestino::registo).filter(this::vale).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("A cópia do Registo externo de séries não se lê: {}", e.getClass().getName());
            return null;
        }
    }

    @Override
    public Optional<byte[]> paraODestino(Optional<byte[]> octetos) {
        if (!iniciado) return Optional.empty();
        return transaccao.execute(t -> copiar(noDestino(octetos)));
    }

    /** Enquanto houver o que decidir, o destino fica como está: pode ser o único a saber até onde se emitiu. */
    private synchronized Optional<byte[]> copiar(Ficheiro destino) {
        anotarDesmentido(destino);
        var local = ler();
        if (local == null || porDecidir().isPresent()) return Optional.empty();
        return local.equals(destino) ? Optional.empty() : Optional.of(JSON.writeValueAsBytes(new NoDestino(clock.instant(), local)));
    }

    /**
     * Para quem só consulta: sem o monitor, que parava quem emite, e sem ligação à base enquanto lê o disco. Entre as duas
     * leituras pode ter-se emitido, e o registo parecer de outra história. Só se acredita numa diferença se o ficheiro continuar
     * igual depois de ler a base: os números dele nunca descem, por isso era o mesmo nesse instante, e para dar outro número
     * tinha primeiro de mudar. Se mudou, compara-se outra vez.
     */
    <T> T comparar(Function<Ficheiro, T> comABase, Predicate<T> diferente) {
        while (true) {
            var ficheiro = ler();
            var visto = transaccao.execute(t -> comABase.apply(ficheiro));
            if (!diferente.test(visto) || Objects.equals(ficheiro, ler())) return visto;
        }
    }

    /** Nulo se bate certo ou se o registo está só atrasado. */
    Motivo motivo(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base) {
        // Por criar não é o mesmo que em falta: não há o que decidir.
        if (ficheiro == null) return iniciado ? Motivo.REGISTO_EM_FALTA : null;
        if (!ficheiro.historia().equals(historia())) return Motivo.REGISTO_DIVERGENTE;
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
        // Para dar o número seguinte, o anterior já tinha de estar no registo: numa base sã falta-lhe no máximo o último.
        int aMais = base.entrySet().stream().filter(s -> !encerrada(s.getValue()))
            .mapToInt(s -> ultimo(s.getValue()) - Optional.ofNullable(ficheiro.series().get(s.getKey())).map(Entrada::ultimo).orElse(0)).max().orElse(0);
        if (aMais > 1 || aMais == 1 && (atrasada || porDecidir().isPresent())) return Motivo.REGISTO_DIVERGENTE;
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

    @Override
    public void exigirSeriesDecididas() {
        if (porDecidir().isPresent()) throw new Recusa(CodigoErro.SERIES_POR_CONFIRMAR);
    }

    private boolean existe() {
        return octetos(FICHEIRO).isPresent();
    }

    /** Um erro de leitura passa; não é um registo em falta, que obriga a encerrar séries. */
    private Optional<byte[]> octetos(String ficheiro) {
        try {
            return ficheiros.ler(ficheiro);
        } catch (RuntimeException e) {
            throw indisponivel("leitura", e);
        }
    }

    /** Nulo se faltar, não for um registo válido ou for de outra Instalação: vale o mesmo que não haver. */
    Ficheiro ler() {
        var octetos = octetos(FICHEIRO);
        try {
            var f = octetos.map(b -> JSON.readValue(b, Ficheiro.class)).orElse(null);
            return f != null && vale(f) ? f : null;
        } catch (RuntimeException e) {
            LOG.warn("O Registo externo de séries não se lê: {}", e.getClass().getName());
            return null;
        }
    }

    private boolean vale(Ficheiro f) {
        return Integer.valueOf(VERSAO).equals(f.versao()) && instalacao.id().equals(f.instalacao()) && f.historia() != null && f.series() != null
            && f.series().entrySet().stream().allMatch(s -> valida(Nome.de(s.getKey()), s.getValue()));
    }

    /** Sem data ou sem hash não se dava pela outra história. Uma série encerrada já não dá números: pode ter-lhe faltado o último documento. */
    private static boolean valida(Optional<Nome> nome, Entrada e) {
        if (nome.isEmpty() || e == null || e.ultimo() == null || e.ultimo() < 0 || e.ultimo() == Integer.MAX_VALUE) return false;
        if ((e.hash() == null) != (e.hashCompleto() == null)) return false;
        return e.ultimo() == 0 || e.data() != null && (e.hash() != null || e.encerrada() || !nome.get().tipo().comCadeia());
    }

    /** Chama-se depois de comparar: aqui um número nunca desce. */
    private void gravar(UUID historia, Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base, Set<UUID> porGravar) {
        var novo = new Ficheiro(VERSAO, instalacao.id(), historia, juntar(ficheiro, base, porGravar));
        if (novo.equals(ficheiro)) return;
        escrever(FICHEIRO, novo);
        copia.mudou();
    }

    private void escrever(String ficheiro, Object conteudo) {
        try {
            ficheiros.gravar(ficheiro, JSON.writeValueAsBytes(conteudo));
        } catch (RuntimeException e) {
            throw indisponivel("gravacao", e);
        }
    }

    private static SortedMap<String, Entrada> juntar(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base, Set<UUID> porGravar) {
        var series = new TreeMap<String, Entrada>();
        if (ficheiro != null) series.putAll(ficheiro.series());
        base.forEach((chave, s) -> {
            if (!porGravar.contains(s.getId())) series.merge(chave, Entrada.de(s), (antes, agora) -> antes.ultimo() > agora.ultimo() ? antes.fechada() : agora);
        });
        return series;
    }

    /** @param falha {@code leitura} ou {@code gravacao}: o que se faz a seguir não é o mesmo */
    private static Recusa indisponivel(String falha, RuntimeException e) {
        LOG.error("O Registo externo de séries falhou ({}): {}", falha, e.getMessage());
        return indisponivel(falha);
    }

    private static Recusa indisponivel(String falha) {
        return new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL, Map.of("falha", falha));
    }

    /** A mesma falha, depois do COMMIT: junta-lhe o que ficou feito. */
    static Recusa com(RuntimeException falha, String... feito) {
        var detalhes = new HashMap<String, String>();
        if (falha instanceof Recusa r) detalhes.putAll(r.detalhes());
        for (var f : feito) detalhes.put(f, "sim");
        return new Recusa(CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL, detalhes);
    }

    static String chave(SerieDocumentoRecord s) {
        return s.getPrefixo() + "/" + s.getAno();
    }

    /** O que um ENCERRAR juntou ao prefixo do tipo, com o traço. Vazio numa base que nunca encerrou. */
    static String sufixo(SerieDocumentoRecord s) {
        var m = CHAVE.matcher(chave(s));
        return m.matches() && m.group(2) != null ? m.group(2) : "";
    }

    static int ultimo(SerieDocumentoRecord s) {
        return s.getProximoNumero() - 1;
    }

    static boolean encerrada(SerieDocumentoRecord s) {
        return s.getEncerradaEm() != null;
    }
}
