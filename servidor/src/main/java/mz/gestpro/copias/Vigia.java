package mz.gestpro.copias;

import static mz.gestprobd.Tables.CHAVE_DAS_COPIAS;
import static mz.gestprobd.Tables.COPIA;
import static mz.gestprobd.Tables.COPIA_CONFIG;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DocumentosGuardados;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestprobd.tables.records.CopiaRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * De 15 em 15 minutos vê se é preciso copiar ou testar. Um computador que estava desligado apanha a cópia ao arrancar, sem
 * mais nada. Uma coisa de cada vez, e nenhum pedido espera por isto.
 */
@Component
class Vigia implements SmartLifecycle {
    static final Duration ENTRE_COPIAS = Duration.ofHours(4);
    static final Duration ENTRE_TESTES = Duration.ofDays(7);
    /** Um teste que falhou repete-se antes disso, mas não de quarto em quarto de hora. */
    static final Duration DEPOIS_DE_FALHAR = Duration.ofDays(1);
    private static final Logger LOG = LoggerFactory.getLogger(Vigia.class);

    private enum Tipo { COPIA, TESTE }

    private interface Tarefa {
        Copiador.Feita fazer() throws Falha;
    }

    private final DSLContext bd;
    private final Clock clock;
    private final ChavesDasCopias chaves;
    private final DestinoDasCopias destino;
    private final DocumentosGuardados documentos;
    private final ProgramasDoPostgres programas;
    private final Copiador copiador;
    private final TesteDeRestauro teste;
    private final Duration cada;
    private final CopiadorDoRegisto registo;
    private volatile ScheduledExecutorService relogio;
    private volatile Trabalho trabalho;
    /** Os abandonados que ainda não acabaram. Cada um prende um fio, por isso espera-se cada vez mais, e há um limite. */
    private final List<Trabalho> presos = new ArrayList<>();
    static final int MAIS_PRESOS = 3;
    /** Em tempo decorrido, e não pelo relógio, que pode saltar. Os testes encurtam-no. */
    volatile Duration abandono = ENTRE_COPIAS;

    Vigia(DSLContext bd, Clock clock, ChavesDasCopias chaves, DestinoDasCopias destino, DocumentosGuardados documentos, ProgramasDoPostgres programas, DiscoDoDestino disco,
            Ficheiros ficheiros, IdentidadeDaInstalacao instalacao, Ligacao ligacao, CopiadorDoRegisto registo, @Value("${gestpro.copias.verificar-cada:15m}") Duration cada) {
        this.bd = bd;
        this.clock = clock;
        this.chaves = chaves;
        this.destino = destino;
        this.documentos = documentos;
        this.programas = programas;
        this.copiador = new Copiador(ligacao, programas, disco, ficheiros, instalacao.id());
        this.teste = new TesteDeRestauro(ligacao, programas, ficheiros, documentos);
        this.cada = cada;
        this.registo = registo;
    }

    @Override
    public void start() {
        relogio = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("vigia-das-copias").daemon().factory());
        // Não logo: ao ligar o computador, o disco e a base têm mais que fazer.
        relogio.scheduleWithFixedDelay(this::comecar, cada.toMillis() / 15, cada.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        relogio.shutdownNow();
        relogio = null;
        if (trabalho != null) trabalho.interromper();
    }

    @Override
    public boolean isRunning() {
        return relogio != null;
    }

    boolean emCurso() {
        var actual = trabalho;
        return actual != null && actual.isAlive();
    }

    /** Uma cópia ou um teste, num fio só seu: o disco pode não responder, e o que fica preso é ele. */
    private class Trabalho extends Thread {
        private final Instant desde = agora();
        private final long comecou = System.nanoTime();
        private volatile Tipo tipo = Tipo.COPIA;

        Trabalho(Runnable tarefa) {
            super(tarefa, "copias");
            setDaemon(true);
        }

        void interromper() {
            interrupt();
            programas.interromper(this);
        }
    }

    /**
     * Um de cada vez. O que ainda não acabou quando já era altura do seguinte abandona-se: de outro modo, uma pen que nunca
     * respondesse a uma escrita acabava com as cópias até alguém reiniciar o servidor.
     */
    private synchronized Optional<Thread> ocupar(Runnable tarefa) {
        if (emCurso()) {
            presos.removeIf(p -> !p.isAlive());
            if (presos.size() >= MAIS_PRESOS || System.nanoTime() - trabalho.comecou < abandono.multipliedBy(presos.size() + 1L).toNanos()) return Optional.empty();
            var preso = trabalho;
            presos.add(preso);
            LOG.warn("Uma cópia ou um teste não acaba. Abandona-se.");
            trabalho = null; // o que ele ainda faça já não conta
            preso.interromper();
            gravar(preso.tipo, preso.desde, null, 0, ErroDeCopia.DESTINO_INACESSIVEL);
        }
        trabalho = new Trabalho(() -> {
            try {
                tarefa.run();
            } catch (RuntimeException e) {
                LOG.warn("Uma cópia ou um teste falhou: {}", e.getClass().getName());
            }
        });
        trabalho.start();
        return Optional.of(trabalho);
    }

    /** O que falta para se poderem fazer cópias. Vazio se não falta nada. */
    Optional<CodigoErro> impedimento() {
        if (destino.actual().isEmpty()) return Optional.of(CodigoErro.COPIAS_SEM_DESTINO);
        if (!bd.fetchExists(CHAVE_DAS_COPIAS)) return Optional.of(CodigoErro.COPIAS_SEM_CODIGO);
        if (!bd.fetchExists(COPIA_CONFIG)) return Optional.of(CodigoErro.COPIAS_SEM_ESCOLHA);
        return Optional.empty();
    }

    /** Nunca lança: uma excepção parava as verificações seguintes. */
    private Optional<Thread> comecar() {
        try {
            registo.acordar(); // se da outra vez a pen estava fora
            if (impedimento().isPresent()) return Optional.empty();
            return ocupar(() -> {
                if (deveCopiar()) copiar();
                if (deveTestar()) testar();
            });
        } catch (RuntimeException e) {
            LOG.warn("A verificação das cópias falhou: {}", e.getClass().getName());
            return Optional.empty();
        }
    }

    /** O que se faz de 15 em 15 minutos, mas à espera do fim. */
    void verificar() {
        comecar().ifPresent(fio -> {
            try {
                fio.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /**
     * Começa uma cópia, sem esperar por ela.
     *
     * @param rasto grava quem a pediu. Antes de começar: nunca há uma cópia pedida sem se saber por quem
     */
    void pedirCopia(Runnable rasto) {
        impedimento().ifPresent(codigo -> { throw new Recusa(codigo); });
        var visto = destino.ver();
        // Um disco que adormeceu não responde logo: a cópia espera por ele, no fio dela.
        if (visto.respondeu() && visto.erro() != null) throw indisponivel(visto.erro().name());
        rasto.run();
        if (ocupar(this::copiar).isEmpty()) throw new Recusa(CodigoErro.COPIA_EM_CURSO);
    }

    void exigirDestino() {
        var erro = destino.ver().erro();
        if (erro != null) throw indisponivel(erro.name());
    }

    static Recusa indisponivel(String erro) {
        return new Recusa(CodigoErro.DESTINO_DAS_COPIAS_INDISPONIVEL, java.util.Map.of("erro", erro));
    }

    private boolean deveCopiar() {
        var ultima = ultimaBoa(Tipo.COPIA);
        if (ultima.isEmpty()) return true;
        var feita = ultima.get().getIniciadaEm();
        // Se está no futuro, o relógio andou para trás: não se espera que lá chegue.
        if (passaram(feita, ENTRE_COPIAS)) return true;
        if (destino.verComTempo().erro() != null) return false;
        // Compara-se com o que ela leva, e não as datas da mudança: essas vêm do mesmo relógio, que pode ter estado errado.
        // Uma pen nova, vazia, também não pode esperar quatro horas pela primeira.
        var par = ChavesDasCopias.doCliente(bd).orElseThrow();
        try {
            var copia = CopiaGuardada.abrir(destino.actual().orElseThrow().pasta(ultima.get().getPasta()));
            return !Arrays.equals(Files.readAllBytes(copia.pasta().resolve(CopiaGuardada.CHAVE)), par.protegida())
                || !Copiador.conjunto(chaves.destinatarios(par)).equals(copia.manifesto().documentos());
        } catch (IOException | Falha e) {
            return true;
        }
    }

    private boolean deveTestar() {
        if (ultimaBoa(Tipo.COPIA).isEmpty()) return false;
        var ultimo = ultima(COPIA.TIPO.eq(Tipo.TESTE.name()));
        return ultimo.isEmpty() || passaram(ultimo.get().getIniciadaEm(), ultimo.get().getErro() == null ? ENTRE_TESTES : DEPOIS_DE_FALHAR);
    }

    private boolean passaram(Instant desde, Duration quanto) {
        var idade = Duration.between(desde, clock.instant());
        return idade.isNegative() || idade.compareTo(quanto) >= 0;
    }

    private void copiar() {
        var d = destino.actual().orElseThrow();
        registar(Tipo.COPIA, null, () -> {
            exigirResposta();
            var par = ChavesDasCopias.doCliente(bd).orElseThrow();
            return copiador.paraODestino(d, agora(), par, chaves.destinatarios(par), documentos);
        }).ifPresent(feita -> {
            var ficam = new HashSet<String>();
            ficam.add(feita);
            ultimaBoa(Tipo.TESTE).map(CopiaRecord::getPasta).ifPresent(ficam::add);
            try {
                d.aplicarRetencao(ficam, clock.instant());
            } catch (IOException e) {
                LOG.warn("Não foi possível apagar cópias antigas: {}", e.getClass().getName());
            }
        });
    }

    /** Um disco que não responde a uma leitura também prendia este fio. */
    private void exigirResposta() throws Falha {
        var erro = destino.verComTempo().erro();
        if (erro != null) throw new Falha(erro);
    }

    private void testar() {
        var nome = ultimaBoa(Tipo.COPIA).orElseThrow().getPasta();
        registar(Tipo.TESTE, nome, () -> {
            exigirResposta();
            teste.testar(destino.actual().orElseThrow(), nome);
            return new Copiador.Feita(nome, 0);
        });
    }

    /** Uma linha por tentativa, no fim. Devolve a pasta se correu bem. */
    private Optional<String> registar(Tipo tipo, String pasta, Tarefa tarefa) {
        var eu = (Trabalho) Thread.currentThread();
        if (trabalho != eu) return Optional.empty(); // abandonado: já há quem conte por ele
        eu.tipo = tipo;
        var inicio = agora();
        Copiador.Feita feita = null;
        ErroDeCopia erro = null;
        try {
            feita = tarefa.fazer();
        } catch (Falha e) {
            erro = e.erro;
        } catch (RuntimeException e) {
            LOG.warn("{} falhou: {}", tipo, e.getClass().getName());
            erro = ErroDeCopia.ERRO_INTERNO;
        }
        synchronized (this) {
            if (trabalho != eu) return Optional.empty();
            gravar(tipo, inicio, feita == null ? pasta : feita.nome(), feita == null ? 0 : feita.documentosEmFalta(), erro);
        }
        return Optional.ofNullable(feita).map(Copiador.Feita::nome);
    }

    private void gravar(Tipo tipo, Instant inicio, String pasta, int documentosEmFalta, ErroDeCopia erro) {
        var linha = bd.newRecord(COPIA);
        linha.setTipo(tipo.name());
        linha.setIniciadaEm(inicio);
        linha.setTerminadaEm(agora());
        linha.setPasta(pasta);
        linha.setDocumentosEmFalta(documentosEmFalta);
        linha.setErro(erro == null ? null : erro.name());
        linha.insert();
        if (erro == null) LOG.info("{} de segurança: feito.", tipo);
        else LOG.warn("{} de segurança: {}.", tipo, erro);
    }

    Optional<CopiaRecord> ultimaCopia() {
        return ultimaBoa(Tipo.COPIA);
    }

    Optional<CopiaRecord> primeiraCopia() {
        return bd.selectFrom(COPIA).where(COPIA.TIPO.eq(Tipo.COPIA.name()), COPIA.ERRO.isNull()).orderBy(COPIA.ORDEM).limit(1).fetchOptional();
    }

    Optional<CopiaRecord> ultimaTentativa() {
        return ultima(COPIA.TIPO.eq(Tipo.COPIA.name()));
    }

    Optional<CopiaRecord> ultimoTeste() {
        return ultima(COPIA.TIPO.eq(Tipo.TESTE.name()));
    }

    Optional<CopiaRecord> ultimoTesteBom() {
        return ultimaBoa(Tipo.TESTE);
    }

    Optional<CopiaRecord> ultimaFalha() {
        return ultima(COPIA.ERRO.isNotNull());
    }

    private Optional<CopiaRecord> ultimaBoa(Tipo tipo) {
        return ultima(COPIA.TIPO.eq(tipo.name()).and(COPIA.ERRO.isNull()));
    }

    private Optional<CopiaRecord> ultima(Condition quais) {
        return bd.selectFrom(COPIA).where(quais).orderBy(COPIA.ORDEM.desc()).limit(1).fetchOptional();
    }

    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
