package mz.gestpro.copias;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import mz.gestpro.contratos.DocumentosGuardados;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.LicencasConhecidas;
import mz.gestpro.contratos.LicencasConhecidas.Conhecida;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.identidade.AcessosRepostos;
import mz.gestpro.identidade.Codigo;
import mz.gestpro.nucleo.Origem;
import mz.gestpro.nucleo.Pacote;
import mz.gestpro.nucleo.Reposicoes;
import org.flywaydb.core.Flyway;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Repõe uma cópia, com o servidor parado e sem o Spring. Monta uma base nova ao lado e só no fim troca os nomes, de uma vez:
 * uma falha antes disso deixa a anterior como estava. Nunca toca em {@code series/}: o registo é a prova dos números que
 * esta máquina deu, e {@code mostrado.json} o que o destino mostrou que ela já tinha dado.
 */
public final class Restauro {
    /** Com que saída acaba a ferramenta. Os números são um contrato com os scripts (docs/contratos/instalacao.md). */
    public enum Motivo {
        COPIA_RECUSADA(3), VERSAO_MAIS_RECENTE(4), CODIGO_ERRADO(5), SERVIDOR_A_CORRER(6), SEM_SALVAGUARDA(7), FALHOU(8), DESTINO_RECUSADO(10), SEM_ESPACO(11), OUTRO_TIPO(12);

        public final int saida;

        Motivo(int saida) {
            this.saida = saida;
        }
    }

    public static final class Parado extends Exception {
        public final Motivo motivo;

        Parado(Motivo motivo, String mensagem) {
            super(mensagem);
            this.motivo = motivo;
        }
    }

    enum Passo { MANIFESTO, CHAVE, SALVAGUARDA, BASE_NOVA, REPOR, MIGRAR, MARCAR, TROCAR, TROCADA }

    /**
     * @param anterior          o nome com que ficou a base que se trocou. Nulo se não havia
     * @param codigoDaCopia     falso se se usou o Código de recuperação, e é esse que fica a valer. Verdadeiro se a chave desta
     *                          máquina chegou: volta a valer o da data da cópia
     * @param foraDaBase        os PDF que a base refere e que não se conseguiram repor, e a Licença
     */
    public record Resultado(String anterior, Instant copiaDe, boolean codigoDaCopia, ForaDaBase foraDaBase, AcessosRepostos.PorRever porRever) {}

    /** O que se repõe na pasta de dados, e o que dela ficou por repor. */
    public record ForaDaBase(List<String> documentosEmFalta, LicencaAnterior licenca) {}

    /**
     * A Licença que vinha na cópia. {@code DESTA_INSTALACAO}: não se guarda, porque não é de outro computador. {@code MANTIDA}: não era
     * a que a base conhece, e ficou a que havia. {@code EM_FALTA}: não se guardou.
     */
    public enum LicencaAnterior { GUARDADA, NAO_VINHA, DESTA_INSTALACAO, MANTIDA, EM_FALTA }

    /** @param codigo o Código de recuperação que a abriu, normalizado. Nulo se foi a chave desta máquina */
    private record Chave(PrivateKey privada, String codigo) {}

    private static final Logger LOG = LoggerFactory.getLogger(Restauro.class);
    private static final String NOVA = "_nova";
    /** Lido por {@code licenciamento.PeriodoProvisorio}. */
    private static final String LICENCA_ANTERIOR = "licenca/anterior.lic";
    private static final DateTimeFormatter SUFIXO = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(ZoneOffset.UTC);

    private final Ligacao base;
    private final Ligacao administracao;
    private final Path dados;
    private final Ficheiros ficheiros;
    private final String instalacao;
    private final DocumentosGuardados documentos;
    private final LicencasConhecidas licencas;
    private final Clock clock;
    private final Pacote pacote;
    private final ProgramasDoPostgres programas;
    private final Consumer<Passo> aoComecar;
    private Runnable aoTrocar = () -> {};

    /**
     * @param base          a do servidor, com a conta do servidor: é com ela que se repõe
     * @param administracao com o administrador do PostgreSQL. Só cria, troca de nome e apaga bases; nunca toca no que vem da cópia
     */
    public Restauro(Ligacao base, Ligacao administracao, Path dados, Ficheiros ficheiros, String instalacao, String postgres, DocumentosGuardados documentos,
            LicencasConhecidas licencas, Clock clock) {
        this(base, administracao, dados, ficheiros, instalacao, new ProgramasDoPostgres(postgres), documentos, licencas, clock, Pacote.doJar(), p -> {});
    }

    Restauro(Ligacao base, Ligacao administracao, Path dados, Ficheiros ficheiros, String instalacao, ProgramasDoPostgres programas, DocumentosGuardados documentos,
            LicencasConhecidas licencas, Clock clock, Pacote pacote, Consumer<Passo> aoComecar) {
        this.base = base;
        this.administracao = administracao.comBase("postgres");
        this.dados = dados;
        this.ficheiros = ficheiros;
        this.instalacao = instalacao;
        this.documentos = documentos;
        this.licencas = licencas;
        this.clock = clock;
        this.pacote = pacote;
        this.programas = programas;
        this.aoComecar = aoComecar;
    }

    /** O que fazer logo que a base da cópia esteja no lugar, antes dos documentos: daí em diante, parar já não deixa a que havia. */
    public void aoTrocar(Runnable aviso) {
        aoTrocar = aviso;
    }

    /** Marca a pasta como destino das cópias desta Instalação. Devolve se fica no mesmo volume dos dados. */
    public static boolean prepararDestino(Path pasta, String instalacao, Path dados) throws Parado {
        try {
            var destino = new Destino(pasta.toAbsolutePath().normalize(), instalacao);
            destino.preparar();
            // A marca prova que se escreveu uma vez; isto, que esta conta também cria pastas.
            Files.delete(Files.createTempDirectory(destino.raiz(), "~"));
            return Files.getFileStore(destino.raiz()).equals(Files.getFileStore(dados));
        } catch (Falha e) {
            throw new Parado(Motivo.DESTINO_RECUSADO, e.erro == ErroDeCopia.DESTINO_DE_OUTRA_INSTALACAO
                ? "Esta pasta já guarda as cópias de outra Instalação. Escolha outra." : "Não se consegue ler esta pasta.");
        } catch (IOException e) {
            throw new Parado(Motivo.DESTINO_RECUSADO, "A conta do servidor não consegue escrever nesta pasta (" + e.getClass().getSimpleName() + ").");
        }
    }

    /**
     * @param salvaguardar falso só se a base actual estiver tão estragada que não se consiga copiar. Mesmo assim ela fica,
     *                     com outro nome
     * @param pedirCodigo  só se chama se a chave local não abrir a cópia
     */
    public Resultado repor(Path pasta, boolean salvaguardar, Supplier<String> pedirCodigo) throws Parado {
        CopiaGuardada copia;
        Chave chave;
        try {
            copia = abrir(pasta);
            aoComecar.accept(Passo.CHAVE);
            chave = chave(copia, pedirCodigo);
        } catch (IOException e) {
            throw new Parado(Motivo.COPIA_RECUSADA, "Não se consegue ler a cópia (" + e.getClass().getSimpleName() + "). Nada foi alterado.");
        }
        try (var admin = administracao.abrir()) {
            return trocar(admin, copia, chave, salvaguardar);
        } catch (SQLException | IOException | RuntimeException e) {
            // Sem a mensagem, que pode trazer dados da cópia.
            LOG.error("A reposição parou: {}", e.getClass().getName());
            throw new Parado(Motivo.FALHOU, "A reposição falhou e a base de dados que havia ficou como estava (" + e.getClass().getSimpleName() + ").");
        }
    }

    private CopiaGuardada abrir(Path pasta) throws IOException, Parado {
        aoComecar.accept(Passo.MANIFESTO);
        CopiaGuardada copia;
        try {
            copia = CopiaGuardada.abrir(pasta.toAbsolutePath().normalize());
            // Antes de conferir o resto: de uma versão mais recente não se sabe o que lá vem.
            if (copia.manifesto().versao() > Manifesto.VERSAO || copia.manifesto().esquema() > Programa.esquema() || Programa.maisRecente(copia.manifesto().programa()))
                throw maisRecente();
            copia.conferir();
        } catch (Falha e) {
            throw new Parado(Motivo.COPIA_RECUSADA, "Esta pasta não é uma cópia completa, ou está estragada. Nada foi alterado. Escolha outra cópia.");
        }
        return copia;
    }

    private static Parado maisRecente() {
        return new Parado(Motivo.VERSAO_MAIS_RECENTE, "Esta cópia foi feita por uma versão mais recente do GestPro. Instale-a primeiro. Nada foi alterado.");
    }

    /** Lê a cópia inteira antes de parar seja o que for: só no fim se sabe que ninguém a alterou. */
    private Chave chave(CopiaGuardada copia, Supplier<String> pedirCodigo) throws IOException, Parado {
        var local = ChavesDasCopias.localQueHaja(ficheiros);
        if (local.isPresent())
            try {
                copia.decifrarBase(local.get(), OutputStream.nullOutputStream());
                return new Chave(local.get(), null);
            } catch (Cifra.NaoAbre e) {
                // De outra máquina, ou de antes de se perder a chave local.
            }
        var codigo = Codigo.normalizar(pedirCodigo.get());
        var algumaAbriu = false;
        for (var protegida : chavesProtegidas(copia.pasta())) {
            try {
                var chave = Cifra.desproteger(protegida, codigo);
                algumaAbriu = true;
                copia.decifrarBase(chave, OutputStream.nullOutputStream());
                return new Chave(chave, codigo);
            } catch (Cifra.NaoAbre e) {
                // A seguinte.
            }
        }
        throw algumaAbriu ? new Parado(Motivo.COPIA_RECUSADA, "O código está certo, mas a cópia foi alterada ou é de outra chave. Nada foi alterado. Escolha outra cópia.")
            : new Parado(Motivo.CODIGO_ERRADO, "Este Código de recuperação não abre a cópia. Nada foi alterado.");
    }

    /** A da própria cópia e as das outras do mesmo destino: depois de trocar o código, uma cópia antiga abre-se com a chave de uma posterior. */
    private static List<byte[]> chavesProtegidas(Path pasta) throws IOException {
        var pastas = new ArrayList<>(List.of(pasta));
        if (pasta.getParent() != null) for (var nome : new Destino(pasta.getParent(), "").copias()) if (!pasta.endsWith(nome)) pastas.add(pasta.resolveSibling(nome));
        var chaves = new ArrayList<byte[]>();
        for (var p : pastas) {
            var ficheiro = p.resolve(CopiaGuardada.CHAVE);
            if (!Files.isRegularFile(ficheiro) || Files.size(ficheiro) > 1 << 16) continue;
            var protegida = Files.readAllBytes(ficheiro);
            if (chaves.stream().noneMatch(c -> java.util.Arrays.equals(c, protegida))) chaves.add(protegida);
        }
        return chaves;
    }

    private Resultado trocar(Connection admin, CopiaGuardada copia, Chave chave, boolean salvaguardar) throws SQLException, IOException, Parado {
        var bd = Ligacao.sobre(admin);
        var nome = base.base();
        var nova = base.comBase(nome + NOVA);
        if (!Boolean.TRUE.equals(bd.fetchValue("SELECT pg_try_advisory_lock(hashtext('gestpro:repor'))")))
            throw new Parado(Motivo.SERVIDOR_A_CORRER, "Já está outra reposição a decorrer.");
        exigirParado(bd, nome);
        var agora = clock.instant();
        var haBase = existe(bd, nome);

        var mesmoTipo = haBase && exigirMesmoTipo();

        var desmentido = haBase ? desmentido() : null;
        exigirEspaco(copia, haBase && salvaguardar ? ((Number) bd.fetchValue("SELECT pg_database_size(?)", nome)).longValue() : 0);

        aoComecar.accept(Passo.SALVAGUARDA);
        if (haBase && salvaguardar)
            try {
                new Copiador(base, programas, new DiscoDoDestino(), ficheiros, instalacao).salvaguardar(dados.resolve("salvaguardas"), agora);
            } catch (Falha e) {
                throw new Parado(Motivo.SEM_SALVAGUARDA, "Não se conseguiu guardar a base de dados actual (" + e.erro + "). Nada foi alterado.");
            }

        aoComecar.accept(Passo.BASE_NOVA);
        apagar(bd, nova.base()); // de uma reposição que ficou a meio
        bd.execute("CREATE DATABASE " + citar(nova.base()) + " OWNER " + citar(base.utilizador()) + " TEMPLATE template0");
        var trocada = false;
        try {
            bd.execute("REVOKE ALL ON DATABASE " + citar(nova.base()) + " FROM PUBLIC");
            aoComecar.accept(Passo.REPOR);
            try {
                if (!programas.repor(nova, claro -> copia.decifrarBase(chave.privada(), claro)))
                    throw new Parado(Motivo.COPIA_RECUSADA, "O PostgreSQL recusou o conteúdo da cópia. A base de dados que havia ficou como estava. Escolha outra cópia.");
            } catch (Cifra.NaoAbre e) {
                throw new Parado(Motivo.COPIA_RECUSADA, "A cópia mudou enquanto se lia. A base de dados que havia ficou como estava.");
            } catch (Falha e) {
                throw new Parado(Motivo.FALHOU, "Não se encontram os programas do PostgreSQL. A base de dados que havia ficou como estava.");
            }

            aoComecar.accept(Passo.MIGRAR);
            try (var ligacao = nova.abrir()) {
                // O manifesto pode mentir; a tabela das migrações é a que manda.
                if (Copiador.esquema(Ligacao.sobre(ligacao)) > Programa.esquema()) throw maisRecente();
            }
            try {
                Origem.migrar(Flyway.configure().dataSource(nova.url(), nova.utilizador(), nova.palavraPasse()).load(), pacote, AcessosRepostos::haContas);
            } catch (Origem.Outra e) {
                throw new Parado(Motivo.OUTRO_TIPO, e.dadosDeTeste
                    ? "Esta cópia é de dados de teste, e este é o GestPro normal: não a repõe. Nada foi alterado. Escolha outra cópia. Para experimentar com esta, use o pacote de teste noutro computador."
                    : "Esta cópia é de dados verdadeiros, e este é um pacote de teste: não a repõe. Nada foi alterado. Para a repor neste computador, "
                        // Sem a base, a pasta de dados pode ser a dos dados verdadeiros.
                        + (mesmoTipo ? "remova o GestPro, apague também os dados de teste e instale o GestPro normal." : "instale o GestPro normal, sem apagar nada deste computador."));
            }

            aoComecar.accept(Passo.MARCAR);
            AcessosRepostos.PorRever porRever;
            List<DocumentosGuardados.Documento> referidos;
            try (var ligacao = nova.abrir()) {
                var reposta = Ligacao.sobre(ligacao);
                ligacao.setAutoCommit(false);
                new Reposicoes(reposta, clock).registar(copia.manifesto().feitaEm(), desmentido);
                AcessosRepostos.terminar(reposta);
                if (chave.codigo() != null) {
                    AcessosRepostos.guardarCodigo(reposta, chave.codigo(), agora);
                    ChavesDasCopias.guardar(reposta, chave.privada(), chave.codigo(), agora);
                }
                ligacao.commit();
                porRever = AcessosRepostos.porRever(reposta);
                referidos = documentos.em(reposta);
            }

            aoComecar.accept(Passo.TROCAR);
            exigirParado(bd, nome);
            var anterior = haBase ? nome + "_antes_" + SUFIXO.format(agora) : null;
            try {
                admin.setAutoCommit(false); // as duas trocas, ou nenhuma
                if (anterior != null) bd.execute("ALTER DATABASE " + citar(nome) + " RENAME TO " + citar(anterior));
                bd.execute("ALTER DATABASE " + citar(nova.base()) + " RENAME TO " + citar(nome));
                admin.commit();
                aoComecar.accept(Passo.TROCADA);
            } catch (SQLException | RuntimeException e) {
                if (!existeDepoisDaTroca(admin, anterior == null ? nome : anterior)) throw e;
                LOG.warn("Perdeu-se a ligação à base depois da troca, que ficou feita.");
            }
            trocada = true;
            aoTrocar.run();
            return new Resultado(anterior, copia.manifesto().feitaEm(), chave.codigo() == null,
                new ForaDaBase(reporDocumentos(copia, chave.privada(), referidos), reporLicenca(copia, chave.privada(), true)), porRever);
        } finally {
            if (!trocada)
                try (var outra = administracao.abrir()) {
                    apagar(Ligacao.sobre(outra), nova.base());
                } catch (SQLException | RuntimeException e) {
                    LOG.warn("Ficou por apagar a base {}. A reposição seguinte apaga-a.", nova.base());
                }
        }
    }

    /** Quem ficou sem resposta ao COMMIT não sabe se ele se fez. Pergunta-se de novo, por outra ligação. */
    private boolean existeDepoisDaTroca(Connection admin, String nome) throws Parado {
        try {
            admin.close(); // desfaz o que não tenha chegado ao COMMIT
        } catch (SQLException e) {
            // Já estava fechada.
        }
        try (var outra = administracao.abrir()) {
            return existe(Ligacao.sobre(outra), nome);
        } catch (SQLException | RuntimeException e) {
            throw new Parado(Motivo.FALHOU, "Perdeu-se a ligação ao PostgreSQL no momento da troca e não se sabe se ela se fez. Nada se perdeu. Arranque o servidor: se ele pedir para decidir as séries, a cópia está reposta.");
        }
    }

    /**
     * Só os PDF e a Licença, para uma base já reposta: serve quando o disco se encheu a meio deles.
     *
     * @return o que continua em falta
     */
    public ForaDaBase reporSoDocumentos(Path pasta, Supplier<String> pedirCodigo) throws Parado {
        try {
            var copia = abrir(pasta);
            var chave = chave(copia, pedirCodigo);
            try (var ligacao = base.abrir()) {
                return new ForaDaBase(reporDocumentos(copia, chave.privada(), documentos.em(Ligacao.sobre(ligacao))), reporLicenca(copia, chave.privada(), false));
            }
        } catch (IOException | SQLException e) {
            throw new Parado(Motivo.FALHOU, "Não se conseguiram repor os documentos (" + e.getClass().getSimpleName() + ").");
        }
    }

    /** Já com a base trocada: nada aqui pode falhar por inteiro. Os que sobram não se apagam, são a prova dos documentos perdidos. */
    private List<String> reporDocumentos(CopiaGuardada copia, PrivateKey chave, List<DocumentosGuardados.Documento> referidos) {
        var emFalta = new ArrayList<String>();
        for (var d : referidos) {
            try {
                var local = ficheiros.ler(d.caminho());
                if (local.isPresent() && MessageDigest.isEqual(Cifra.sha256().digest(local.get()), d.sha256())) continue;
                if (copia.manifesto().documentos() == null) throw new IOException("Esta cópia não leva documentos.");
                var pdf = copia.documento(d, chave);
                if (local.isPresent()) ficheiros.gravar(d.caminho() + ".antes", local.get()); // o que lá estava também é prova
                ficheiros.gravar(d.caminho(), pdf);
            } catch (IOException | Cifra.NaoAbre | RuntimeException e) {
                LOG.warn("Um documento não se repôs: {}", e.getClass().getName());
                emFalta.add(d.caminho());
            }
        }
        return emFalta;
    }

    /**
     * Ao lado da desta Instalação, sem lhe tocar: num computador novo é a de outra, e só serve para o Período provisório. Quem a
     * verifica é o servidor.
     *
     * @param daBaseReposta se a base é a desta mesma cópia. Se não, pode estar um período a decorrer com outra Licença: só se guarda a
     *                      que a base conhece
     */
    private LicencaAnterior reporLicenca(CopiaGuardada copia, PrivateKey chave, boolean daBaseReposta) {
        try (var ligacao = base.abrir()) {
            var licenca = copia.licenca(chave);
            if (licenca.isEmpty()) return LicencaAnterior.NAO_VINHA;
            var qual = licencas.qual(Ligacao.sobre(ligacao), instalacao, licenca.get());
            if (qual == Conhecida.DESTA_INSTALACAO) return LicencaAnterior.DESTA_INSTALACAO;
            if (qual == Conhecida.OUTRA && !daBaseReposta) return ficheiros.ler(LICENCA_ANTERIOR).isPresent() ? LicencaAnterior.MANTIDA : LicencaAnterior.EM_FALTA;
            ficheiros.gravar(LICENCA_ANTERIOR, licenca.get());
            return LicencaAnterior.GUARDADA;
        } catch (IOException | SQLException | Cifra.NaoAbre | RuntimeException e) {
            LOG.warn("A Licença que vinha na cópia não se guardou: {}", e.getClass().getName());
            return LicencaAnterior.EM_FALTA;
        }
    }

    /** A pasta de dados é a da base que lá está, e o registo de séries dela dá números que não são os da cópia. Devolve se se confirmou. */
    private boolean exigirMesmoTipo() throws Parado {
        try (var ligacao = base.abrir()) {
            return Origem.conferir(Ligacao.sobre(ligacao), pacote, AcessosRepostos::haContas);
        } catch (Origem.Outra e) {
            throw new Parado(Motivo.OUTRO_TIPO, (e.dadosDeTeste ? "Este é o GestPro normal, e os dados deste computador são de teste. Apague-os primeiro."
                : "Este é um pacote de teste, e os dados deste computador são verdadeiros. Volte a instalar o GestPro normal.") + " Nada foi alterado.");
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Não se conseguiu ver se os dados que há são de teste: {}", e.getClass().getName());
            // O normal continua: é para repor uma base estragada que ele serve, e a cópia ainda se confere.
            if (pacote.deTeste()) throw new Parado(Motivo.OUTRO_TIPO, "Este é um pacote de teste, e não se consegue ver se os dados deste computador são verdadeiros. Nada foi alterado. Se forem, volte a instalar o GestPro normal.");
            return false;
        }
    }

    /** Numa base de antes disto, ou tão estragada que não responda, não há o que levar: vale {@code series/mostrado.json}. */
    private Instant desmentido() {
        try (var ligacao = base.abrir()) {
            return Reposicoes.desmentido(Ligacao.sobre(ligacao)).orElse(null);
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Não se conseguiu ver se o destino das cópias tinha desmentido o registo de séries: {}", e.getClass().getName());
            return null;
        }
    }

    private void exigirEspaco(CopiaGuardada copia, long salvaguarda) throws IOException, Parado {
        // O tamanho vem às claras no manifesto, que pode mentir: uma base nunca é menor do que a cópia dela, que vai comprimida.
        long tamanho = Math.max(copia.manifesto().tamanho(), Files.size(copia.pasta().resolve(CopiaGuardada.BASE)));
        long preciso = Espaco.paraRepor(tamanho) + salvaguarda;
        if (preciso < 0 || ficheiros.espacoLivre() < preciso)
            throw new Parado(Motivo.SEM_ESPACO, "Não há espaço no disco dos dados: são precisos " + (preciso >>> 20) + " MB livres. Nada foi alterado.");
    }

    private static void exigirParado(DSLContext bd, String nome) throws Parado {
        if (bd.fetchOne("SELECT 1 FROM pg_stat_activity WHERE datname = ? AND backend_type = 'client backend' LIMIT 1", nome) != null)
            throw new Parado(Motivo.SERVIDOR_A_CORRER, "O servidor GestPro ainda está a usar a base de dados. Pare-o primeiro. Nada foi alterado.");
    }

    private static boolean existe(DSLContext bd, String nome) {
        return bd.fetchOne("SELECT 1 FROM pg_database WHERE datname = ?", nome) != null;
    }

    private static void apagar(DSLContext bd, String nome) {
        bd.execute("DROP DATABASE IF EXISTS " + citar(nome) + " WITH (FORCE)");
    }

    private static String citar(String nome) {
        return '"' + nome.replace("\"", "\"\"") + '"';
    }
}
