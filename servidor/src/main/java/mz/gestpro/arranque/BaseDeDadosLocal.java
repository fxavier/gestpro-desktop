package mz.gestpro.arranque;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * No desktop a base de dados é desta máquina. Verifica-se a ligação já configurada, antes de ela ser usada, e
 * recusa-se tudo o que não se entenda: o driver aceita listas de servidores e parâmetros que mudam o destino.
 * Sockets locais também são recusados, porque o driver só os usa com uma socketFactory à parte.
 */
@Configuration
class BaseDeDadosLocal {
    private static final String OCTETO = "(25[0-5]|2[0-4]\\d|1?\\d?\\d)";
    private static final Pattern URL = Pattern.compile("jdbc:postgresql://(localhost|\\[::1]|127(\\." + OCTETO + "){3})"
        + "(:\\d{1,5})?/[A-Za-z0-9_-]+(\\?(?<parametros>.*))?");
    private static final Set<String> PARAMETROS = Set.of(
        "ApplicationName", "connectTimeout", "socketTimeout", "loginTimeout", "tcpKeepAlive", "sslmode", "currentSchema");
    /** Não muda o destino da ligação: só cala os pormenores dos erros nos registos. */
    private static final Set<Object> INOFENSIVAS = Set.of("logServerErrorDetail");

    @Bean
    static BeanPostProcessor soComBaseDeDadosLocal(Environment ambiente) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String nome) {
                if (bean instanceof DataSource && !(bean instanceof HikariDataSource h && ligaSoAEstaMaquina(h)
                        && ambiente.getProperty("spring.flyway.url") == null))
                    // Sem o URL na mensagem: pode trazer a palavra-passe.
                    throw new IllegalStateException("O GestPro só arranca com um PostgreSQL desta máquina. Use em "
                        + "GESTPRO_BD_URL a forma jdbc:postgresql://127.0.0.1:5432/gestpro, sem outras propriedades de ligação.");
                return bean;
            }
        };
    }

    private static boolean ligaSoAEstaMaquina(HikariDataSource h) {
        return h.getDataSourceClassName() == null && h.getDataSource() == null && h.getDataSourceJNDI() == null
            && INOFENSIVAS.containsAll(h.getDataSourceProperties().keySet()) && h.getJdbcUrl() != null && eLocal(h.getJdbcUrl());
    }

    static boolean eLocal(String url) {
        var forma = URL.matcher(url);
        if (!forma.matches()) return false;
        var parametros = forma.group("parametros");
        if (parametros != null && !Arrays.stream(parametros.split("&")).allMatch(p -> PARAMETROS.contains(p.split("=", 2)[0])))
            return false;
        // «localhost» é um nome: confirma-se que esta máquina o resolve para si própria.
        if (!forma.group(1).equals("localhost")) return true;
        try {
            return Arrays.stream(InetAddress.getAllByName("localhost")).allMatch(InetAddress::isLoopbackAddress);
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
