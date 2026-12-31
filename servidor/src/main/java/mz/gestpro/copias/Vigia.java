package mz.gestpro.copias;

import static mz.gestprobd.Tables.CHAVE_DAS_COPIAS;
import static mz.gestprobd.Tables.COPIA;
import static mz.gestprobd.Tables.COPIA_CONFIG;

import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * mais nada. Uma coisa de cada vez, num fio só seu: nenhum pedido espera por isto.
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
    private final AtomicBoolean ocupado = new AtomicBoolean();
    private volatile ScheduledExecutorService fio;

    Vigia(DSLContext bd, Clock clock, ChavesDasCopias chaves, DestinoDasCopias destino, DocumentosGuardados documentos, ProgramasDoPostgres programas, DiscoDoDestino disco,
            Ficheiros ficheiros, IdentidadeDaInstalacao instalacao, Ligacao ligacao, @Value("${gestpro.copias.verificar-cada:15m}") Duration cada) {
        this.bd = bd;
        this.clock = clock;
        this.chaves = chaves;
        this.destino = destino;
        this.documentos = documentos;
        this.programas = programas;
        this.copiador = new Copiador(ligacao, programas, disco, ficheiros, instalacao.id());
        this.teste = new TesteDeRestauro(ligacao, programas, ficheiros, documentos);
        this.cada = cada;
    }

    @Override
    public void start() {
        fio = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("copias").daemon().factory());
        // Não logo: ao ligar o computador, o disco e a base têm mais que fazer.
        fio.scheduleWithFixedDelay(this::verificar, cada.toMillis() / 15, cada.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        fio.shutdownNow();
        programas.interromper();
        fio = null;
    }

    @Override
    public boolean isRunning() {
        return fio != null;
    }

    boolean emCurso() {
        return ocupado.get();
    }

    /** O que falta para se poderem fazer cópias. Vazio se não falta nada. */
    Optional<CodigoErro> impedimento() {
        if (destino.actual().isEmpty()) return Optional.of(CodigoErro.COPIAS_SEM_DESTINO);
        if (!bd.fetchExists(CHAVE_DAS_COPIAS)) return Optional.of(CodigoErro.COPIAS_SEM_CODIGO);
        if (!bd.fetchExists(COPIA_CONFIG)) return Optional.of(CodigoErro.COPIAS_SEM_ESCOLHA);
        return Optional.empty();
    }

    /** Nunca lança: uma excepção parava as verificações seguintes. */
    void verificar() {
        destino.mudou(); // e o Registo de séries, se da outra vez a pen estava fora
        try {
            if (impedimento().isPresent() || !ocupado.compareAndSet(false, true)) return;
            try {
                if (deveCopiar()) copiar();
                if (deveTestar()) testar();
            } finally {
                ocupado.set(false);
            }
        } catch (RuntimeException e) {
            LOG.warn("A verificação das cópias falhou: {}", e.getClass().getName());
        }
    }

    /** Começa uma cópia, sem esperar por ela. */
    void pedirCopia() {
        impedimento().ifPresent(codigo -> { throw new Recusa(codigo); });
        exigirDestino();
        if (!ocupado.compareAndSet(false, true)) throw new Recusa(CodigoErro.COPIA_EM_CURSO);
        try {
            fio.execute(() -> {
                try {
                    copiar();
                } catch (RuntimeException e) {
                    LOG.warn("A cópia pedida falhou: {}", e.getClass().getName());
                } finally {
                    ocupado.set(false);
                }
            });
        } catch (RuntimeException e) {
            ocupado.set(false);
            throw e;
        }
    }

    private void exigirDestino() {
        try {
            destino.actual().orElseThrow().exigir();
        } catch (Falha e) {
            throw indisponivel(e.erro.name());
        }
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
        // A chave ou a escolha mudaram: a cópia seguinte tem de as levar.
        var mudanca = bd.select(CHAVE_DAS_COPIAS.MUDADA_EM).from(CHAVE_DAS_COPIAS).union(bd.select(COPIA_CONFIG.DECIDIDO_EM).from(COPIA_CONFIG)).fetch(0, Instant.class);
        if (mudanca.stream().anyMatch(m -> !m.isBefore(feita))) return true;
        // Uma pen nova, vazia, não pode esperar quatro horas pela primeira.
        var d = destino.actual().orElseThrow();
        return Files.exists(d.pasta(Destino.MARCA)) && Files.notExists(d.pasta(ultima.get().getPasta()));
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
            var par = ChavesDasCopias.doCliente(bd).orElseThrow();
            return copiador.paraODestino(d, agora(), par, chaves.destinatarios(par), documentos);
        }).ifPresent(feita -> {
            var ficam = new HashSet<String>();
            ficam.add(feita);
            ultimaBoa(Tipo.TESTE).map(CopiaRecord::getPasta).ifPresent(ficam::add);
            try {
                d.aplicarRetencao(ficam);
            } catch (java.io.IOException e) {
                LOG.warn("Não foi possível apagar cópias antigas: {}", e.getClass().getName());
            }
        });
    }

    private void testar() {
        var nome = ultimaBoa(Tipo.COPIA).orElseThrow().getPasta();
        registar(Tipo.TESTE, nome, () -> {
            teste.testar(destino.actual().orElseThrow(), nome);
            return new Copiador.Feita(nome, 0);
        });
    }

    /** Uma linha por tentativa, no fim. Devolve a pasta se correu bem. */
    private Optional<String> registar(Tipo tipo, String pasta, Tarefa tarefa) {
        var linha = bd.newRecord(COPIA);
        linha.setTipo(tipo.name());
        linha.setIniciadaEm(agora());
        linha.setPasta(pasta);
        try {
            var feita = tarefa.fazer();
            linha.setPasta(feita.nome());
            linha.setDocumentosEmFalta(feita.documentosEmFalta());
        } catch (Falha e) {
            linha.setErro(e.erro.name());
        } catch (RuntimeException e) {
            LOG.warn("{} falhou: {}", tipo, e.getClass().getName());
            linha.setErro(ErroDeCopia.ERRO_INTERNO.name());
        }
        linha.setTerminadaEm(agora());
        linha.insert();
        if (linha.getErro() == null) LOG.info("{} de segurança: feito.", tipo);
        else LOG.warn("{} de segurança: {}.", tipo, linha.getErro());
        return linha.getErro() == null ? Optional.of(linha.getPasta()) : Optional.empty();
    }

    Optional<CopiaRecord> ultimaCopia() {
        return ultimaBoa(Tipo.COPIA);
    }

    Optional<CopiaRecord> ultimaTentativa() {
        return ultima(COPIA.TIPO.eq(Tipo.COPIA.name()));
    }

    Optional<CopiaRecord> ultimoTeste() {
        return ultima(COPIA.TIPO.eq(Tipo.TESTE.name()));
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
