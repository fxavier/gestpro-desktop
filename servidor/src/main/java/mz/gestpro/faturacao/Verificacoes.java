package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * As verificações de integridade: a que alguém pede e a que o servidor faz sozinho, uma vez por noite. De cada uma fica o
 * resultado num ficheiro da pasta de dados, e não na base: não é um facto do negócio, e a base é o que se está a vigiar.
 */
@Component
class Verificacoes implements SmartLifecycle {
    static final String FICHEIRO = "integridade/ultima.json";
    private static final int COMECA = 22, ACABA = 6;
    /** Há quem venda de noite: espera-se por meia hora sem facturas. */
    private static final Duration SOSSEGO = Duration.ofMinutes(30);
    /** Um computador que se desliga à noite também tem de ser verificado. */
    private static final Duration NO_MAXIMO = Duration.ofDays(3);
    private static final Logger LOG = LoggerFactory.getLogger(Verificacoes.class);

    /** @param resultado nulo se a verificação não chegou ao fim */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Ultima(Instant feitaEm, Boolean automatica, Integridade.Resultado resultado) {
        static final Ultima NENHUMA = new Ultima(null, null, null);
    }

    /** @param base a que se verificou: repor uma cópia põe outra no lugar dela, e o que se sabia deixa de valer */
    record Guardada(long base, Ultima ultima) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Integridade integridade;
    private final Ficheiros ficheiros;
    private final Duration cada;
    private final AtomicLong vez = new AtomicLong();
    private long guardada;
    /** A última, se o disco não a aceitou: senão lia-se a de antes, e repetia-se tudo de quarto em quarto de hora. */
    private volatile Guardada porGravar;
    private volatile ScheduledExecutorService relogio;

    Verificacoes(DSLContext bd, Clock clock, Integridade integridade, Ficheiros ficheiros, @Value("${gestpro.integridade.verificar-cada:15m}") Duration cada) {
        this.bd = bd;
        this.clock = clock;
        this.integridade = integridade;
        this.ficheiros = ficheiros;
        this.cada = cada;
    }

    @Override
    public void start() {
        relogio = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("verificacao-da-integridade").daemon().priority(Thread.MIN_PRIORITY).factory());
        relogio.scheduleWithFixedDelay(this::verSeEAltura, cada.toMillis() / 3, cada.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        var parado = relogio;
        relogio = null;
        parado.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return relogio != null;
    }

    Integridade.Resultado verificar() {
        return verificar(false);
    }

    Ultima ultima() {
        return destaBase(guardada());
    }

    /** Só lê o disco, e {@link #destaBase} só a base: quem não pode ter uma ligação enquanto ele não responde chama-os à vez. */
    Optional<Guardada> guardada() {
        return Optional.ofNullable(porGravar).or(() -> ficheiros.ler(FICHEIRO).flatMap(Verificacoes::ler));
    }

    Ultima destaBase(Optional<Guardada> guardada) {
        return guardada.filter(g -> g.base() == base()).map(Guardada::ultima).orElse(Ultima.NENHUMA);
    }

    /** Nunca lança: uma excepção parava as verificações seguintes. */
    void verSeEAltura() {
        try {
            if (eAltura(clock.instant())) verificar(true);
        } catch (RuntimeException e) {
            LOG.warn("A verificação de integridade falhou: {}", e.getClass().getName());
        }
    }

    private boolean eAltura(Instant agora) {
        var ultima = ultima().feitaEm();
        // Se está no futuro, o relógio andou para trás: não se espera que lá chegue.
        if (ultima == null || ultima.isAfter(agora) || !agora.isBefore(ultima.plus(NO_MAXIMO))) return true;
        var aqui = agora.atZone(Maputo.FUSO);
        if (aqui.getHour() >= ACABA && aqui.getHour() < COMECA) return false;
        var noite = (aqui.getHour() < ACABA ? aqui.minusDays(1) : aqui).toLocalDate().atTime(COMECA, 0).atZone(Maputo.FUSO).toInstant();
        return ultima.isBefore(noite) && !bd.fetchExists(FATURA, FATURA.EMITIDA_EM.gt(agora.minus(SOSSEGO)));
    }

    private Integridade.Resultado verificar(boolean automatica) {
        var numero = vez.incrementAndGet();
        var inicio = clock.instant();
        Integridade.Resultado resultado = null;
        try {
            resultado = integridade.verificar(Integridade.LOTE);
            return resultado;
        } finally {
            guardar(numero, new Ultima(inicio, automatica, resultado));
        }
    }

    /** Das que se cruzam fica a que começou depois. A que o fim do serviço cortou a meio não é uma falha: repete-se. */
    private synchronized void guardar(long numero, Ultima ultima) {
        var falhas = ultima.resultado() == null ? 0 : ultima.resultado().falhas().size();
        if (falhas > 0) LOG.error("A verificação de integridade encontrou documentos que não batem certo: {}", falhas);
        if (numero < guardada || !isRunning()) return;
        try {
            porGravar = new Guardada(base(), ultima);
            guardada = numero;
            ficheiros.gravar(FICHEIRO, JsonMapper.shared().writeValueAsBytes(porGravar));
            porGravar = null;
        } catch (RuntimeException e) {
            LOG.warn("O resultado da verificação de integridade não ficou guardado: {}", e.getClass().getName());
            // Só se foi o disco: a base pode não ter respondido, e parar o serviço interrompe a gravação.
            if (guardada == numero && !Thread.currentThread().isInterrupted()) esquecerADeAntes();
        }
    }

    /** Depois de reiniciar só há o disco: sem nada lá, verifica-se outra vez; com o de antes, dava-se por bom o que já não se sabe. */
    private void esquecerADeAntes() {
        try {
            ficheiros.apagar(FICHEIRO);
        } catch (RuntimeException e) {
            LOG.warn("O resultado anterior da verificação de integridade também não se apagou, e volta a ler-se se o servidor reiniciar: {}", e.getClass().getName());
        }
    }

    private static Optional<Guardada> ler(byte[] json) {
        try {
            return Optional.of(JsonMapper.shared().readValue(json, Guardada.class)).filter(g -> g.ultima() != null);
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private long base() {
        return bd.fetchSingle("SELECT oid::bigint FROM pg_database WHERE datname = current_database()").get(0, Long.class);
    }
}
