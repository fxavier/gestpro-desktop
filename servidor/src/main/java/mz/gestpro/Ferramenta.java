package mz.gestpro;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import mz.gestpro.arranque.InstalacaoParada;
import mz.gestpro.copias.Ligacao;
import mz.gestpro.copias.Restauro;
import mz.gestpro.copias.Restauro.ForaDaBase;
import mz.gestpro.copias.Restauro.LicencaAnterior;
import mz.gestpro.faturacao.PdfsGuardados;
import mz.gestpro.licenciamento.LicencasNaBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * O que o {@code gestpro-instalacao} manda fazer com o servidor parado: {@code java -jar servidor.jar repor|destino <pasta>}.
 * Argumentos, variáveis e códigos de saída são um contrato: docs/contratos/instalacao.md.
 */
final class Ferramenta {
    static final Set<String> COMANDOS = Set.of("repor", "destino");
    private static final int USO = 2;
    private static final int FALTA_ALGO = 9;

    private final Function<String, String> variavel;
    private final InputStream entrada;
    private final PrintStream saida;
    private final Clock clock;

    Ferramenta(Function<String, String> variavel, InputStream entrada, PrintStream saida, Clock clock) {
        this.variavel = variavel;
        this.entrada = entrada;
        this.saida = saida;
        this.clock = clock;
    }

    static int correr(String[] argumentos) {
        // Quem lê isto é quem está a repor: só o que ela escreve, e os avisos.
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).setLevel(ch.qos.logback.classic.Level.WARN);
        var saida = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        return correr(Arrays.asList(argumentos), System.getenv(), System.in, saida, Clock.systemUTC());
    }

    static int correr(List<String> argumentos, Map<String, String> ambiente, InputStream entrada, PrintStream saida, Clock clock) {
        var soltos = new ArrayList<String>();
        var opcoes = new ArrayList<String>();
        var configuracao = new Properties();
        try {
            for (var a : argumentos) {
                if (a.startsWith("--configuracao=")) ler(configuracao, Path.of(a.substring("--configuracao=".length())));
                else (a.startsWith("--") ? opcoes : soltos).add(a);
            }
            var ferramenta = new Ferramenta(v -> ambiente.getOrDefault(v, configuracao.getProperty(v)), entrada, saida, clock);
            if (soltos.size() == 2 && soltos.getFirst().equals("destino") && opcoes.isEmpty()) return ferramenta.destino(Path.of(soltos.get(1)));
            if (soltos.size() == 2 && soltos.getFirst().equals("repor") && Set.of("--sem-salvaguarda", "--so-documentos").containsAll(opcoes))
                return ferramenta.repor(Path.of(soltos.get(1)), opcoes);
            saida.println("Uso: destino <pasta> | repor <pasta da cópia> [--sem-salvaguarda | --so-documentos]   [--configuracao=<ficheiro>]");
            return USO;
        } catch (Restauro.Parado e) {
            saida.println(e.getMessage());
            return e.motivo.saida;
        } catch (IOException | IllegalStateException | IllegalArgumentException e) {
            saida.println(e instanceof IOException ? "Não se consegue ler o ficheiro de configuração." : e.getMessage());
            return USO;
        }
    }

    /** Em octetos, como o Spring lê o mesmo ficheiro: um acento que um entenda, o outro também entende. */
    private static void ler(Properties configuracao, Path ficheiro) throws IOException {
        try (var entrada = Files.newInputStream(ficheiro)) {
            configuracao.load(entrada);
        }
    }

    private int destino(Path pasta) throws Restauro.Parado {
        var instalacao = InstalacaoParada.abrir(Path.of(exigir("GESTPRO_DADOS")));
        var mesmoVolume = Restauro.prepararDestino(pasta, instalacao.identidade().id(), instalacao.dados());
        saida.println("As cópias de segurança vão para «" + pasta.toAbsolutePath().normalize() + "».");
        if (mesmoVolume) saida.println("AVISO: esta pasta está no mesmo disco dos dados. Se ele avariar, perdem-se os dados e as cópias.");
        return 0;
    }

    private int repor(Path pasta, List<String> opcoes) throws Restauro.Parado {
        var instalacao = InstalacaoParada.abrir(Path.of(exigir("GESTPRO_DADOS")));
        var url = exigir("GESTPRO_BD_URL");
        var base = new Ligacao(url, exigir("GESTPRO_BD_UTILIZADOR"), exigir("GESTPRO_BD_PALAVRA_PASSE"));
        var soDocumentos = opcoes.contains("--so-documentos");
        var admin = soDocumentos ? base : new Ligacao(url, exigir("GESTPRO_BD_ADMIN_UTILIZADOR"), exigir("GESTPRO_BD_ADMIN_PALAVRA_PASSE"));
        var postgres = variavel.apply("GESTPRO_POSTGRES_BIN");
        var restauro = new Restauro(base, admin, instalacao.dados(), instalacao.ficheiros(), instalacao.identidade().id(), postgres == null ? "" : postgres,
            new PdfsGuardados(), new LicencasNaBase(), clock);

        if (soDocumentos) return foraDaBase(restauro.reporSoDocumentos(pasta, codigo()));
        // Os scripts procuram o fim desta frase: se isto parar antes de acabar, os dados já não são os antigos.
        restauro.aoTrocar(() -> saida.println("A base de dados da cópia já está no lugar. Faltam os documentos."));
        var r = restauro.repor(pasta, !opcoes.contains("--sem-salvaguarda"), codigo());
        saida.println("A cópia de " + r.copiaDe() + " está reposta.");
        if (r.anterior() != null) saida.println("A base de dados que havia ficou guardada com o nome «" + r.anterior() + "».");
        saida.println("Falta o administrador decidir as séries na janela do GestPro: até lá, nada se emite.");
        if (r.foraDaBase().licenca() != LicencaAnterior.DESTA_INSTALACAO) saida.println("Se este computador é novo, peça uma Licença com o id que está no ecrã da Licença.");
        saida.println("Reveja quem tem acesso, porque a cópia pode ter trazido de volta quem já não o devia ter.");
        saida.println("  Postos activos:       " + String.join(", ", r.porRever().postos()));
        saida.println("  Utilizadores activos: " + String.join(", ", r.porRever().utilizadores()));
        if (r.codigoDaCopia()) {
            saida.println("AVISO: o Código de recuperação que vale agora é o que valia na data desta cópia. Se o trocou depois disso, o que tem guardado já não serve.");
            saida.println("Gere outro na janela do GestPro, e guarde-o.");
        } else saida.println("O Código de recuperação que usou é o que fica a valer.");
        saida.println("Se tinha importado um pacote de taxas depois desta cópia, importe-o outra vez.");
        saida.println("Se registou facturas passadas em papel depois desta cópia, registe-as outra vez a partir do papel.");
        return foraDaBase(r.foraDaBase());
    }

    private int foraDaBase(ForaDaBase f) {
        switch (f.licenca()) {
            case GUARDADA -> saida.println("A Licença do computador anterior está guardada. Se a nova ainda não chegou, decida as séries e veja no ecrã da Licença se há um Período provisório por iniciar: até 7 dias de trabalho, uma só vez.");
            case MANTIDA -> saida.println("A Licença desta cópia não é a última que esta base conhece do computador anterior: ficou a que havia.");
            case EM_FALTA -> {
                saida.println("Falta a Licença do computador anterior: a desta cópia não se guardou. Sem ela não se inicia o Período provisório, e fica tudo em Leitura até chegar a nova. Um que já esteja a decorrer continua.");
                saida.println("Resolva o que o impediu (espaço no disco, permissões da pasta de dados) e repita com --so-documentos e a mesma cópia que repôs.");
            }
            case NAO_VINHA, DESTA_INSTALACAO -> {}
        }
        var emFalta = f.documentosEmFalta();
        if (!emFalta.isEmpty()) {
            saida.println("Não se conseguiram repor " + emFalta.size() + " PDF:");
            emFalta.forEach(d -> saida.println("  " + d));
        }
        return emFalta.isEmpty() && f.licenca() != LicencaAnterior.EM_FALTA ? 0 : FALTA_ALGO;
    }

    /** Do ambiente ou do ficheiro de configuração, para quem não pode escrever; senão pergunta-se. Nunca é um argumento. */
    private Supplier<String> codigo() {
        return () -> {
            var dado = variavel.apply("GESTPRO_CODIGO_DE_RECUPERACAO");
            if (dado != null) return dado;
            saida.print("Código de recuperação: ");
            saida.flush();
            try {
                var escrito = new BufferedReader(new InputStreamReader(entrada, StandardCharsets.UTF_8)).readLine();
                return escrito == null ? "" : escrito; // sem ninguém a escrever, é um código que não abre nada
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    private String exigir(String nome) {
        var valor = variavel.apply(nome);
        if (valor == null || valor.isBlank()) throw new IllegalStateException("Falta " + nome + ".");
        return valor;
    }
}
