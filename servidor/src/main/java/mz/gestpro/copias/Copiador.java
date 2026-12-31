package mz.gestpro.copias;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mz.gestpro.contratos.DocumentosGuardados;
import mz.gestpro.contratos.DocumentosGuardados.Documento;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.nucleo.Conferencia;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Faz uma cópia. Não precisa do Spring: a ferramenta de restauro também o usa, para a salvaguarda. */
final class Copiador {
    private static final Logger LOG = LoggerFactory.getLogger(Copiador.class);
    /** O maior ficheiro de um disco FAT32 é de 4 GB menos um octeto. */
    private static final long LIMITE_FAT32 = (1L << 32) - 1;
    static final String FICHEIRO_DA_LICENCA = "licenca/licenca.lic";

    record Feita(String nome, int documentosEmFalta) {}

    private final Ligacao base;
    private final ProgramasDoPostgres programas;
    private final DiscoDoDestino disco;
    private final Ficheiros ficheiros;
    private final String instalacao;

    Copiador(Ligacao base, ProgramasDoPostgres programas, DiscoDoDestino disco, Ficheiros ficheiros, String instalacao) {
        this.base = base;
        this.programas = programas;
        this.disco = disco;
        this.ficheiros = ficheiros;
        this.instalacao = instalacao;
    }

    /** A cópia normal: a base, a chave, a licença, o estado das séries e, à parte, os PDF que ainda lá não estejam. */
    Feita paraODestino(Destino destino, Instant agora, ChavesDasCopias.Par doCliente, Collection<PublicKey> destinatarios, DocumentosGuardados documentos) throws Falha {
        destino.exigir();
        var nome = Destino.nome(agora);
        var escrita = new Escrita(destino.raiz(), destinatarios);
        try {
            destino.limparPartes();
            var parte = escrita.nova(nome);
            Map<String, Long> contagens;
            int esquema;
            long tamanho;
            // Tudo do mesmo retrato: o que se conta aqui é o que vai no ficheiro, mesmo a vender.
            try (var ligacao = programas.abrir(base)) {
                ligacao.setAutoCommit(false);
                ligacao.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                ligacao.setReadOnly(true);
                var bd = Ligacao.sobre(ligacao);
                var retrato = bd.fetchValue("SELECT pg_export_snapshot()").toString();
                contagens = contagens(bd);
                esquema = esquema(bd);
                tamanho = Espaco.daBase(bd);
                escrita.ficheiro(parte, "registo-series.json", JsonMapper.shared().writeValueAsBytes(Conferencia.series(bd)));
                escrita.cifrado(parte.resolve(CopiaGuardada.BASE), CopiaGuardada.BASE, claro -> programas.despejar(base, retrato, claro));
            }
            escrita.ficheiro(parte, CopiaGuardada.CHAVE, doCliente.protegida());
            var licenca = ficheiros.ler(FICHEIRO_DA_LICENCA);
            if (licenca.isPresent()) escrita.cifrado(parte.resolve(CopiaGuardada.LICENCA), CopiaGuardada.LICENCA, claro -> claro.write(licenca.get()));

            // Depois do pg_dump: a linha de um PDF só se grava com o ficheiro já em disco, por isso os que o retrato refere já existem.
            List<Documento> referidos;
            try (var ligacao = programas.abrir(base)) {
                referidos = documentos.em(Ligacao.sobre(ligacao));
            }
            var conjunto = conjunto(destinatarios);
            var emFalta = copiarDocumentos(destino, escrita, conjunto, referidos);

            escrita.manifesto(parte, new Manifesto(Manifesto.VERSAO, instalacao, agora, Programa.versao(), esquema, conjunto, emFalta, tamanho, escrita.feitos, contagens));
            conferir(parte).exigirPara(doCliente.publica());
            destino.exigir(); // uma pen que saiu a meio deixa a pasta onde estava montada
            escrita.dar(parte, destino.pasta(nome));
            return new Feita(nome, emFalta);
        } catch (IOException | SQLException | RuntimeException e) {
            throw escrita.falha(e);
        } finally {
            escrita.limpar();
        }
    }

    /**
     * A base que se vai trocar, tal como está, numa cópia que se pode repor. Fica na pasta de dados e não leva os PDF, que não
     * saem de lá. Não lê mais do que o indispensável: esta base pode estar estragada, e é por isso que se repõe outra.
     */
    String salvaguardar(Path onde, Instant agora) throws Falha {
        var nome = Destino.nome(agora);
        var escrita = new Escrita(onde, List.of());
        try {
            Files.createDirectories(onde);
            var parte = escrita.nova(nome);
            int esquema;
            long tamanho;
            ChavesDasCopias.Par doCliente;
            try (var ligacao = programas.abrir(base)) {
                var bd = Ligacao.sobre(ligacao);
                esquema = esquema(bd);
                tamanho = Espaco.daBase(bd);
                doCliente = esquema < 18 ? null : ChavesDasCopias.doCliente(bd).orElse(null);
            }
            var destinatarios = new ArrayList<>(List.of(Cifra.publica(ChavesDasCopias.local(ficheiros))));
            if (doCliente != null) {
                destinatarios.add(doCliente.publica());
                escrita.ficheiro(parte, CopiaGuardada.CHAVE, doCliente.protegida());
            }
            escrita.destinatarios = destinatarios;
            escrita.cifrado(parte.resolve(CopiaGuardada.BASE), CopiaGuardada.BASE, claro -> programas.despejar(base, null, claro));
            escrita.manifesto(parte, new Manifesto(Manifesto.VERSAO, instalacao, agora, Programa.versao(), esquema, null, 0, tamanho, escrita.feitos, null));
            conferir(parte);
            escrita.dar(parte, onde.resolve(nome));
            return nome;
        } catch (IOException | SQLException | java.security.GeneralSecurityException | RuntimeException e) {
            throw escrita.falha(e);
        } finally {
            escrita.limpar();
        }
    }

    /** Relê tudo do disco, tal como o há-de fazer quem a repuser. Só depois ela ganha o nome. */
    private static CopiaGuardada conferir(Path parte) throws IOException, Falha {
        var copia = CopiaGuardada.abrir(parte);
        copia.conferir();
        return copia;
    }

    /** @return quantos faltam no servidor ou já não são o que a base diz. Não impedem a cópia do resto */
    private int copiarDocumentos(Destino destino, Escrita escrita, String conjunto, List<Documento> referidos) throws IOException, Falha {
        var pasta = destino.pasta(Destino.DOCUMENTOS).resolve(conjunto);
        int emFalta = 0;
        for (var d : referidos) {
            var ficheiro = CopiaGuardada.ficheiroDoDocumento(pasta, d);
            if (Files.exists(ficheiro)) continue;
            var pdf = ficheiros.ler(d.caminho()).filter(p -> MessageDigest.isEqual(Cifra.sha256().digest(p), d.sha256()));
            if (pdf.isEmpty()) {
                emFalta++;
                continue;
            }
            Files.createDirectories(ficheiro.getParent());
            escrita.documento(ficheiro, pdf.get());
        }
        if (emFalta > 0) LOG.warn("Há {} PDF que a base refere e que faltam no servidor ou foram alterados. A cópia fez-se sem eles.", emFalta);
        return emFalta;
    }

    /**
     * Os PDF só se cifram uma vez, para quem os abria nesse dia. Outro par, outra resposta sobre a chave do fornecedor ou outra
     * chave local começam outro conjunto: senão, uma cópia nova trazia documentos que a sua chave não abre.
     */
    static String conjunto(Collection<PublicKey> destinatarios) {
        var sha256 = Cifra.sha256();
        destinatarios.stream().map(c -> Cifra.hex(Cifra.sha256().digest(c.getEncoded()))).sorted().forEach(h -> sha256.update(h.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        return Cifra.hex(sha256.digest()).substring(0, 16);
    }

    /** Não lê o que as tabelas dizem, só quantas linhas têm: por isso pode perguntar a todas. */
    static Map<String, Long> contagens(DSLContext bd) {
        var contagens = new TreeMap<String, Long>();
        for (var t : bd.fetchValues("SELECT tablename::text FROM pg_tables WHERE schemaname = 'public'"))
            contagens.put(t.toString(), bd.selectCount().from(table(name("public", t.toString()))).fetchSingle(0, Long.class));
        return contagens;
    }

    static int esquema(DSLContext bd) {
        return bd.select(field("max(version::int)", Integer.class)).from(table(name("public", "flyway_schema_history"))).where("success").fetchSingle().value1();
    }

    private class Escrita {
        final TreeMap<String, Manifesto.Ficheiro> feitos = new TreeMap<>();
        private final Path raiz;
        private Collection<PublicKey> destinatarios;
        private Path parte;
        private Contado ultimo;

        Escrita(Path raiz, Collection<PublicKey> destinatarios) {
            this.raiz = raiz;
            this.destinatarios = destinatarios;
        }

        Path nova(String nome) throws IOException {
            if (Files.exists(raiz.resolve(nome))) throw new IOException("Já há uma cópia com esta data.");
            parte = raiz.resolve(nome + Destino.PARTE);
            return Files.createDirectory(parte);
        }

        void ficheiro(Path pasta, String nome, byte[] conteudo) throws IOException, Falha {
            guardar(pasta.resolve(nome), nome, saida -> saida.write(conteudo));
        }

        void cifrado(Path ficheiro, String nome, DiscoDoDestino.Conteudo<RuntimeException> claro) throws IOException, Falha {
            guardar(ficheiro, nome, saida -> cifrar(saida, claro));
        }

        void documento(Path ficheiro, byte[] pdf) throws IOException, Falha {
            var resumo = escrever(ficheiro, saida -> cifrar(saida, claro -> claro.write(pdf)));
            if (!CopiaGuardada.resumo(ficheiro).equals(resumo.sha256())) {
                Files.delete(ficheiro);
                throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
            }
        }

        private void cifrar(OutputStream saida, DiscoDoDestino.Conteudo<RuntimeException> claro) throws IOException, Falha {
            try (var cms = Cifra.cifrar(saida, destinatarios)) {
                claro.para(cms);
            }
        }

        private void guardar(Path ficheiro, String nome, DiscoDoDestino.Conteudo<RuntimeException> conteudo) throws IOException, Falha {
            feitos.put(nome, escrever(ficheiro, conteudo));
        }

        private Manifesto.Ficheiro escrever(Path ficheiro, DiscoDoDestino.Conteudo<RuntimeException> conteudo) throws IOException, Falha {
            var sha256 = Cifra.sha256();
            disco.<RuntimeException>gravar(ficheiro, saida -> {
                ultimo = new Contado(new DigestOutputStream(saida, sha256));
                try (var junta = new BufferedOutputStream(ultimo, 1 << 16)) {
                    conteudo.para(junta);
                }
            });
            return new Manifesto.Ficheiro(Cifra.hex(sha256.digest()), ultimo.total);
        }

        void manifesto(Path pasta, Manifesto m) throws IOException, Falha {
            escrever(pasta.resolve(Manifesto.NOME), saida -> saida.write(JsonMapper.shared().writeValueAsBytes(m)));
        }

        void dar(Path de, Path a) throws IOException {
            DiscoDoDestino.sincronizar(de);
            Files.move(de, a, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            DiscoDoDestino.sincronizar(raiz);
        }

        /** Só o tipo do erro vai aos registos. O que se guarda é um código. */
        Falha falha(Exception e) {
            LOG.warn("A cópia de segurança falhou: {}", e.getClass().getName());
            if (!(e instanceof IOException)) return new Falha(ErroDeCopia.ERRO_INTERNO);
            try {
                if (disco.livre(raiz) < 1 << 20) return new Falha(ErroDeCopia.DESTINO_CHEIO);
                if (ultimo != null && ultimo.total >= LIMITE_FAT32 - (1 << 20)) return new Falha(ErroDeCopia.FICHEIRO_GRANDE_DEMAIS);
            } catch (IOException semDestino) {
                // Nem isso se consegue perguntar.
            }
            return new Falha(ErroDeCopia.DESTINO_INACESSIVEL);
        }

        /** Se correu bem, já não há parte. Se nem isto se conseguir, fica para a vez seguinte. */
        void limpar() {
            if (parte == null) return;
            try {
                DiscoDoDestino.apagarPasta(parte);
            } catch (IOException e) {
                LOG.warn("Ficou por apagar uma cópia incompleta no destino.");
            }
        }
    }

    /** Conta o que tentou escrever: o que não coube também diz porque é que não coube. */
    private static final class Contado extends OutputStream {
        private final OutputStream destino;
        private long total;

        Contado(OutputStream destino) {
            this.destino = destino;
        }

        @Override
        public void write(int octeto) throws IOException {
            total++;
            destino.write(octeto);
        }

        @Override
        public void write(byte[] octetos, int de, int quantos) throws IOException {
            total += quantos;
            destino.write(octetos, de, quantos);
        }
    }
}
