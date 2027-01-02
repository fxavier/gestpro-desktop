package mz.gestpro.vendaspos;

import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.jooq.impl.DefaultExecuteListenerProvider;

/**
 * Vê cada INSERT, UPDATE ou DELETE que o servidor acabou de fazer, dentro da transacção dele. É aí que os testes o avariam ou o
 * fazem esperar, sem saberem que serviço gravou.
 */
@TestConfiguration
public class Gravacoes implements ExecuteListener {
    private static final Pattern ESCRITA = Pattern.compile("^\\s*(insert into|update|delete from)\\s+(?:\"?public\"?\\.)?\"?(\\w+)", Pattern.CASE_INSENSITIVE);

    private volatile Consumer<String> depois = t -> {};

    /** Recebe o nome da tabela. Corre no fio do pedido. */
    public void depoisDeCada(Consumer<String> fazer) {
        depois = fazer;
    }

    public void parar() {
        depois = t -> {};
    }

    @Bean
    DefaultExecuteListenerProvider escutaDeGravacoes() {
        return new DefaultExecuteListenerProvider(this);
    }

    @Override
    public void executeEnd(ExecuteContext c) {
        var sql = c.sql() != null ? c.sql() : c.batchSQL().length == 0 ? "" : c.batchSQL()[0];
        var m = ESCRITA.matcher(sql);
        if (m.find()) depois.accept(m.group(2).toLowerCase());
    }
}
