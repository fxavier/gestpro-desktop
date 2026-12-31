package mz.gestpro.copias;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import mz.gestpro.copias.ErroDeCopia.Falha;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** O {@code pg_dump} e o {@code pg_restore} do pacote. O que eles escrevem nos erros deita-se fora: traz instruções e valores. */
class ProgramasDoPostgres {
    private static final Logger LOG = LoggerFactory.getLogger(ProgramasDoPostgres.class);

    interface Escrita {
        void para(OutputStream destino) throws IOException, Cifra.NaoAbre;
    }

    private final String pasta;
    private final Map<Thread, Uso> usos = Collections.synchronizedMap(new WeakHashMap<>());

    /** O que um fio tem aberto na base. Depois de abandonado, não volta a mexer nela: pode acordar a meio do trabalho do seguinte. */
    private static final class Uso {
        private boolean parado;
        private Process processo;
        private Connection ligacao;

        synchronized Connection abrir(Ligacao base) throws SQLException {
            if (parado) throw new SQLException("Abandonado.");
            return ligacao = base.abrir();
        }

        synchronized Process arrancar(ProcessBuilder construtor) throws IOException {
            if (parado) throw new IOException("Abandonado.");
            return processo = construtor.start();
        }

        synchronized void parar() {
            parado = true;
            if (processo != null) processo.destroyForcibly();
            try {
                if (ligacao != null) ligacao.abort(Runnable::run); // não espera por quem a esteja a usar
            } catch (SQLException e) {
                LOG.warn("Ficou por fechar uma ligação à base: {}", e.getClass().getName());
            }
        }
    }

    private Uso meu() {
        return usos.computeIfAbsent(Thread.currentThread(), f -> new Uso());
    }

    /** Como {@link Ligacao#abrir}, mas fecha-se com {@link #interromper}. */
    Connection abrir(Ligacao base) throws SQLException {
        return meu().abrir(base);
    }

    /** @param pasta a {@code bin} do PostgreSQL. Vazia: os do caminho do sistema */
    ProgramasDoPostgres(String pasta) {
        this.pasta = pasta;
    }

    /**
     * Um {@code pg_dump} que morre a meio acaba o fluxo como se tivesse corrido bem: só o código de saída os distingue.
     *
     * @param retrato o de {@code pg_export_snapshot}, ou nulo
     */
    void despejar(Ligacao base, String retrato, OutputStream destino) throws IOException, Falha {
        var argumentos = new ArrayList<>(List.of("-Fc", "--no-password"));
        if (retrato != null) argumentos.add("--snapshot=" + retrato);
        var processo = arrancar("pg_dump", base, argumentos, ProcessBuilder.Redirect.PIPE);
        try {
            processo.getOutputStream().close();
            depoisDeArrancar(processo);
            boolean ateAoFim = copiar(processo.getInputStream(), destino);
            if (esperar(processo) != 0 || !ateAoFim) {
                LOG.warn("O pg_dump terminou com o código {}.", processo.exitValue());
                throw new Falha(ErroDeCopia.PG_DUMP_FALHOU);
            }
        } finally {
            terminar(processo);
        }
    }

    /** Se o que falha é ler, o programa morreu. Se é escrever, a culpa é do destino. */
    private static boolean copiar(InputStream saida, OutputStream destino) throws IOException {
        var octetos = new byte[1 << 16];
        while (true) {
            int lidos;
            try {
                lidos = saida.read(octetos);
            } catch (IOException e) {
                return false;
            }
            if (lidos < 0) return true;
            destino.write(octetos, 0, lidos);
        }
    }

    /** Os testes põem outro no lugar dele. */
    List<String> comando(String programa) {
        var nome = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows") ? programa + ".exe" : programa;
        return List.of(pasta.isBlank() ? nome : Path.of(pasta).resolve(nome).toString());
    }

    /** Os testes matam-no aqui. */
    void depoisDeArrancar(Process processo) {}

    /**
     * Com a conta de {@code base}, que nunca é a do administrador: uma cópia adulterada pode trazer instruções, e correm.
     *
     * @return falso se o {@code pg_restore} recusou. A base fica a meio
     */
    boolean repor(Ligacao base, Escrita copia) throws IOException, Falha, Cifra.NaoAbre {
        var processo = arrancar("pg_restore", base, List.of("--exit-on-error", "--no-owner", "--no-privileges", "--no-password", "--dbname=" + base.base()),
            ProcessBuilder.Redirect.DISCARD);
        try {
            try (var entrada = processo.getOutputStream()) {
                copia.para(entrada);
            } catch (IOException e) {
                // Deixou de ler porque já saiu: quem diz o que se passou é o código dele.
                if (esperar(processo) == 0) throw e;
            }
            if (esperar(processo) == 0) return true;
            LOG.warn("O pg_restore terminou com o código {}.", processo.exitValue());
            return false;
        } finally {
            terminar(processo);
        }
    }

    /** O servidor está a parar, ou esse trabalho não acaba. */
    void interromper(Thread quem) {
        usos.computeIfAbsent(quem, f -> new Uso()).parar();
    }

    private Process arrancar(String programa, Ligacao base, List<String> argumentos, ProcessBuilder.Redirect saida) throws Falha {
        var comando = new ArrayList<>(comando(programa));
        comando.addAll(argumentos);
        var construtor = new ProcessBuilder(comando).redirectOutput(saida).redirectError(ProcessBuilder.Redirect.DISCARD);
        var ambiente = construtor.environment();
        // Nem a palavra-passe do administrador nem outra configuração do PostgreSQL que esteja no ambiente.
        ambiente.keySet().removeIf(v -> v.startsWith("PG") || v.startsWith("GESTPRO_"));
        ambiente.putAll(base.ambiente());
        try {
            return meu().arrancar(construtor);
        } catch (IOException e) {
            LOG.warn("Não foi possível executar o {} do PostgreSQL. Veja GESTPRO_POSTGRES_BIN.", programa);
            throw new Falha(ErroDeCopia.POSTGRES_EM_FALTA);
        }
    }

    private static int esperar(Process processo) throws IOException {
        try {
            return processo.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido.");
        }
    }

    private static void terminar(Process processo) {
        processo.destroyForcibly();
    }
}
