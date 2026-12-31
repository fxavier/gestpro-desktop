package mz.gestpro.arranque;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.PreDestroy;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Os últimos registos, em memória, já sem dados na origem. Guarda-se quando, o nível, quem registou e onde rebentou.
 * Nunca as mensagens das excepções, que citam valores de linhas, nem os argumentos; e de uma biblioteca nem a
 * mensagem, porque a pode ter montado com os dados lá dentro. Só a das nossas, que é uma constante, vai.
 */
@Component
class RegistosRecentes implements SeccaoDoDiagnostico {
    private static final int MAXIMO = 500;
    private static final int MAXIMO_DE_CAUSAS = 5;
    private static final int MAXIMO_DE_LINHAS = 15;

    record Excepcao(String classe, @JsonInclude(JsonInclude.Include.NON_NULL) String sqlState, List<String> pilha) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Entrada(Instant instante, String nivel, String origem, String mensagem, List<String> valores, List<Excepcao> excepcoes) {}

    private final ArrayDeque<Entrada> entradas = new ArrayDeque<>();
    private final Logger raiz = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final AppenderBase<ILoggingEvent> recolha = new AppenderBase<>() {
        @Override
        protected void append(ILoggingEvent evento) {
            guardar(evento);
        }
    };

    RegistosRecentes() {
        recolha.setContext(raiz.getLoggerContext());
        recolha.start();
        raiz.addAppender(recolha);
    }

    @PreDestroy
    void parar() {
        raiz.detachAppender(recolha);
        recolha.stop();
    }

    @Override
    public String ficheiro() {
        return "registos.json";
    }

    @Override
    public List<Entrada> conteudo() {
        synchronized (entradas) {
            return List.copyOf(entradas);
        }
    }

    private void guardar(ILoggingEvent evento) {
        var nosso = evento.getLoggerName().startsWith("mz.gestpro.");
        // De um argumento só passa uma constante do programa.
        var valores = !nosso || evento.getArgumentArray() == null ? List.<String>of()
            : Arrays.stream(evento.getArgumentArray()).filter(a -> a instanceof Enum<?>).map(a -> ((Enum<?>) a).name()).toList();
        var excepcoes = new ArrayList<Excepcao>();
        for (IThrowableProxy e = evento.getThrowableProxy(); e != null && excepcoes.size() < MAXIMO_DE_CAUSAS; e = e.getCause()) excepcoes.add(excepcao(e));
        var entrada = new Entrada(Instant.ofEpochMilli(evento.getTimeStamp()).truncatedTo(ChronoUnit.SECONDS), evento.getLevel().toString(), evento.getLoggerName(),
            nosso ? evento.getMessage() : null, valores, excepcoes);
        synchronized (entradas) {
            if (entradas.size() == MAXIMO) entradas.removeFirst();
            entradas.add(entrada);
        }
    }

    private static Excepcao excepcao(IThrowableProxy e) {
        var estado = e instanceof ThrowableProxy p && p.getThrowable() instanceof SQLException s ? s.getSQLState() : null;
        var pilha = Arrays.stream(e.getStackTraceElementProxyArray()).limit(MAXIMO_DE_LINHAS)
            .map(l -> l.getStackTraceElement().getClassName() + "." + l.getStackTraceElement().getMethodName() + ":" + l.getStackTraceElement().getLineNumber()).toList();
        return new Excepcao(e.getClassName(), estado, pilha);
    }
}
