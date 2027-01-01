package mz.gestpro.api;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import mz.gestpro.contratos.Csv;
import mz.gestpro.contratos.DadosExportaveis;
import mz.gestpro.contratos.DadosExportaveis.Ficheiro;
import mz.gestpro.contratos.DadosExportaveis.Pdf;
import mz.gestpro.contratos.Descarga.Escrita;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.TitularDaInstalacao;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Compõe o pacote da exportação integral (docs/contratos/exportacao.md). Em memória só há uma linha, um PDF e a lista dos ficheiros. */
@Component
class Exportacao {
    private static final ZoneId MAPUTO = ZoneId.of("Africa/Maputo");
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int LINHAS_DE_CADA_VEZ = 1000;

    private final List<DadosExportaveis> modulos;
    private final DSLContext bd;
    private final Ficheiros ficheiros;
    private final TitularDaInstalacao titular;
    private final Clock clock;
    private final String versao;
    private final TransactionTemplate fotografia;

    Exportacao(List<DadosExportaveis> modulos, DSLContext bd, Ficheiros ficheiros, TitularDaInstalacao titular, Clock clock, BuildProperties build, PlatformTransactionManager gestor) {
        this.modulos = modulos;
        this.bd = bd;
        this.ficheiros = ficheiros;
        this.titular = titular;
        this.clock = clock;
        this.versao = build.getVersion();
        // Uma só fotografia da base. Só lê, por isso não tranca nem espera por ninguém.
        this.fotografia = new TransactionTemplate(gestor);
        this.fotografia.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.fotografia.setReadOnly(true);
    }

    void escrever(OutputStream saida) throws IOException {
        try {
            fotografia.executeWithoutResult(t -> {
                try {
                    compor(saida);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private void compor(OutputStream saida) throws IOException {
        var agora = clock.instant();
        var tabelas = modulos.stream().flatMap(m -> m.ficheiros().stream()).sorted(Comparator.comparing(Ficheiro::nome)).toList();
        var contagens = new LinkedHashMap<Ficheiro, Integer>();
        var avisos = new ArrayList<String>();
        var quantosPdf = new int[1];
        var pacote = new Pacote(saida, agora.toEpochMilli());
        for (var f : tabelas) contagens.put(f, pacote.tabela(f));
        for (var m : modulos)
            m.pdfs(bd, pdf -> {
                try {
                    if (pacote.pdf(pdf, avisos)) quantosPdf[0]++;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        var leiame = new LeiaMe(DATA.format(agora.atZone(MAPUTO)), contagens, quantosPdf[0], avisos).texto();
        pacote.ficheiro("LEIA-ME.txt", s -> s.write(("\uFEFF" + leiame.replace("\n", "\r\n")).getBytes(StandardCharsets.UTF_8)));
        pacote.acabar();
    }

    static String caminho(Ficheiro f) {
        return "dados/" + f.nome() + ".csv";
    }

    static List<Field<?>> colunas(Ficheiro f) {
        return Stream.concat(f.aMais().stream(), f.tabela().fieldStream().filter(c -> !f.semColunas().containsKey(c))).toList();
    }

    /** O zip e, de cada ficheiro que nele entra, a linha do manifesto. */
    private final class Pacote {
        private final ZipOutputStream zip;
        private final long instante;
        private final StringBuilder manifesto = new StringBuilder();

        Pacote(OutputStream saida, long instante) {
            this.zip = new ZipOutputStream(saida, StandardCharsets.UTF_8);
            this.instante = instante;
        }

        void ficheiro(String nome, Escrita escrita) throws IOException {
            var entrada = new ZipEntry(nome);
            entrada.setTime(instante);
            zip.putNextEntry(entrada);
            var resumo = sha256();
            escrita.para(new DigestOutputStream(zip, resumo));
            zip.closeEntry();
            manifesto.append(HexFormat.of().formatHex(resumo.digest())).append("  ").append(nome).append('\n');
        }

        int tabela(Ficheiro f) throws IOException {
            var colunas = colunas(f);
            var linhas = new int[1];
            ficheiro(caminho(f), s -> {
                var csv = new Csv(s, colunas.stream().map(Field::getName).toList());
                // Por cursor: o driver só traz um lote de cada vez se a transacção estiver aberta e o lote tiver tamanho.
                try (var cursor = bd.select(colunas).from(f.tabela()).fetchSize(LINHAS_DE_CADA_VEZ).fetchLazy()) {
                    for (var r : cursor) {
                        csv.linha(r.intoList());
                        linhas[0]++;
                    }
                }
                csv.acabar();
            });
            return linhas[0];
        }

        /** Um que falte ou esteja estragado não impede o cliente de levar os outros. */
        boolean pdf(Pdf pdf, List<String> avisos) throws IOException {
            byte[] conteudo;
            try {
                conteudo = ficheiros.ler(pdf.caminho()).orElse(null);
            } catch (UncheckedIOException e) {
                avisos.add(pdf.nome() + ": o disco do Servidor não o deixou ler");
                return false;
            }
            if (conteudo == null) {
                avisos.add(pdf.nome() + ": falta no Servidor");
                return false;
            }
            if (!MessageDigest.isEqual(sha256().digest(conteudo), pdf.sha256())) avisos.add(pdf.nome() + ": não é o que se gravou, e pode ter sido alterado");
            ficheiro(pdf.nome(), s -> s.write(conteudo));
            return true;
        }

        void acabar() throws IOException {
            zip.putNextEntry(new ZipEntry("manifesto.sha256"));
            zip.write(manifesto.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private final class LeiaMe {
        private final String data;
        private final Map<Ficheiro, Integer> contagens;
        private final int pdfs;
        private final List<String> avisos;

        LeiaMe(String data, Map<Ficheiro, Integer> contagens, int pdfs, List<String> avisos) {
            this.data = data;
            this.contagens = contagens;
            this.pdfs = pdfs;
            this.avisos = avisos;
        }

        String texto() {
            var empresa = titular.titular().map(t -> t.nome() + ", NUIT " + t.nuit()).orElse("por saber (o nome e o NUIT vêm da Licença, e não há nenhuma)");
            return """
                EXPORTAÇÃO DO GESTPRO

                Empresa: %s
                Data: %s (hora de Maputo)
                Versão do GestPro: %s

                O QUE É
                Os dados da empresa em ficheiros que se abrem sem o GestPro. São todos do mesmo momento: o que
                se registou depois desta data não está cá.
                Não é uma cópia de segurança e não serve para repor o GestPro: para isso há as cópias de segurança.
                Também não é nenhum ficheiro oficial da Autoridade Tributária.
                Tem dados pessoais de clientes, fornecedores e trabalhadores. Guarde-o como guarda os documentos da
                empresa.

                COMO SE LÊ
                - dados/*.csv: uma tabela por ficheiro, com os nomes das colunas na primeira linha. UTF-8, separados
                  por «;», e o texto entre aspas.
                - Números: vírgula decimal e sem separador de milhares. Uma taxa de 0,160000 é 16%%.
                - Datas: AAAA-MM-DD, e com hora AAAA-MM-DDTHH:MM:SS+02:00, na hora de Maputo.
                - Sim ou não: sim, não.
                - Uma célula vazia não foi preenchida. Um par de aspas sem nada dentro é um texto vazio.
                - Um texto que comece por = + - @ ou ' (ou por uma tabulação ou mudança de linha) leva um ' a mais no
                  início, para a folha de cálculo não o tomar por uma fórmula. Para ter o original, tire esse ' e só
                  esse. Os números negativos não o levam.
                - O Excel mostra números compridos, como os códigos de barras, na forma 5,6E+12. O ficheiro está
                  certo: para os ver inteiros, use Dados > De Texto/CSV e escolha Texto nessas colunas. Não grave
                  por cima do original.
                - id é a chave de cada linha. Uma coluna com o nome de outra coisa (cliente, fatura, produto) tem o id
                  dela. As que dizem quem fez (autor, criado_por, emitida_por, e outras assim) têm o id em
                  dados/utilizadores.csv.
                - documentos/: os PDF fiscais, com o número do documento no nome e «-» no lugar de «/». Só há PDF dos
                  documentos a que alguém o pediu. Os outros estão por inteiro em dados/.
                - manifesto.sha256: o SHA-256 de cada ficheiro. Confere-se com «shasum -a 256 -c manifesto.sha256».

                OS FICHEIROS
                %s
                documentos/ — Os PDF fiscais guardados
                  Ficheiros: %d
                %s
                O QUE NÃO VAI
                Palavras-passe, PIN, códigos e chaves, nem protegidos, e a Licença. E ainda:
                %s""".formatted(empresa, data, versao, contagens.entrySet().stream().map(e -> ficheiro(e.getKey(), e.getValue())).collect(Collectors.joining("\n")), pdfs,
                avisos.isEmpty() ? "" : "\nPDF COM PROBLEMAS\n" + avisos.stream().map(a -> "- " + a + "\n").collect(Collectors.joining()), deFora());
        }

        private String ficheiro(Ficheiro f, int linhas) {
            var texto = new StringBuilder(caminho(f) + " — " + f.descricao() + "\n  Linhas: " + linhas + "\n  Colunas: "
                + colunas(f).stream().map(Field::getName).collect(Collectors.joining(", ")) + "\n");
            var ligacoes = f.tabela().getReferences().stream().flatMap(r -> porTabela(r.getKey().getTable()).map(alvo -> nomes(r.getFields()) + " → " + caminho(alvo) + " (" + nomes(r.getKey().getFields()) + ")")).distinct().sorted().toList();
            if (!ligacoes.isEmpty()) texto.append("  Ligações: ").append(String.join("; ", ligacoes)).append('\n');
            f.semColunas().forEach((coluna, razao) -> texto.append("  Sem ").append(coluna.getName()).append(": ").append(razao).append('\n'));
            return texto.toString();
        }

        private Stream<Ficheiro> porTabela(Table<?> tabela) {
            return contagens.keySet().stream().filter(f -> f.tabela().getName().equals(tabela.getName()));
        }

        private static String nomes(List<? extends Field<?>> campos) {
            return campos.stream().map(Field::getName).collect(Collectors.joining(", "));
        }

        private String deFora() {
            return modulos.stream().flatMap(m -> m.deFora().entrySet().stream()).map(e -> "- " + e.getKey().getName() + ": " + e.getValue() + "\n").sorted().collect(Collectors.joining());
        }
    }
}
