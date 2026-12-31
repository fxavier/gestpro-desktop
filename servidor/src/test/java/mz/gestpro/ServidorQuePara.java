package mz.gestpro;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import mz.gestpro.licenciamento.ChavesDeLicenca;

/** O servidor noutro processo, que se pode mandar parar mesmo antes de gravar o registo, para o matar aí. */
public final class ServidorQuePara implements AutoCloseable {
    private final Process processo;
    private final Path pasta;

    private ServidorQuePara(Process processo, Path pasta) {
        this.processo = processo;
        this.pasta = pasta;
    }

    public static ServidorQuePara arrancar(String base, String dados, ChavesDeLicenca chaves, Instant agora, Path pasta) throws Exception {
        var publicas = chaves.porKid().entrySet().stream().map(c -> c.getKey() + "=" + Base64.getEncoder().encodeToString(c.getValue().getEncoded())).collect(Collectors.joining(","));
        var saida = pasta.resolve("servidor.log").toFile();
        // Pelo ficheiro de argumentos: o classpath passa do limite da linha de comandos do Windows.
        var argumentos = Files.writeString(pasta.resolve("java.args"), "-cp \"" + System.getProperty("java.class.path").replace("\\", "\\\\") + "\"\n");
        var processo = new ProcessBuilder(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@" + argumentos, ServidorQuePara.class.getName(), base, dados, publicas, agora.toString(),
            pasta.toString())).redirectErrorStream(true).redirectOutput(saida).start();
        var servidor = new ServidorQuePara(processo, pasta);
        servidor.esperar("porto");
        return servidor;
    }

    public int porto() throws IOException {
        return Integer.parseInt(Files.readString(pasta.resolve("porto")));
    }

    public void pararNoProximoRegisto() throws IOException {
        Files.createFile(pasta.resolve("parar"));
    }

    public void esperarQuePare() throws Exception {
        esperar("parado");
    }

    /** À força: o processo não corre mais nada, nem os seus ganchos de fim. */
    public void matar() {
        processo.destroyForcibly().onExit().join();
    }

    @Override
    public void close() {
        matar();
    }

    private void esperar(String ficheiro) throws Exception {
        for (int i = 0; !Files.exists(pasta.resolve(ficheiro)); i++) {
            if (i > 1800 || !processo.isAlive()) {
                matar();
                throw new IllegalStateException("O servidor não chegou a «" + ficheiro + "»:\n" + Files.readString(pasta.resolve("servidor.log")));
            }
            Thread.sleep(100);
        }
    }

    public static void main(String[] args) throws Exception {
        var chaves = new HashMap<String, PublicKey>();
        for (var c : args[2].split(",")) {
            var partes = c.split("=", 2);
            chaves.put(partes[0], KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(partes[1]))));
        }
        var pasta = Path.of(args[4]);
        var disco = new CenarioDeReposicao.Disco();
        disco.antes = () -> {
            if (!Files.exists(pasta.resolve("parar"))) return;
            try {
                Files.createFile(pasta.resolve("parado"));
                Thread.sleep(Long.MAX_VALUE);
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        var servidor = CenarioDeReposicao.arrancar(args[0], args[1], Clock.fixed(Instant.parse(args[3]), ZoneOffset.UTC), new ChavesDeLicenca(chaves), disco);
        var porto = Files.writeString(pasta.resolve("porto.parte"), servidor.getEnvironment().getRequiredProperty("local.server.port"));
        Files.move(porto, pasta.resolve("porto"));
    }
}
