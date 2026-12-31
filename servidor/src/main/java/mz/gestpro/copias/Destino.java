package mz.gestpro.copias;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import mz.gestpro.copias.ErroDeCopia.Falha;

/** A pasta onde ficam as cópias de uma Instalação. Só se escreve nela enquanto lá estiver o ficheiro que a marca. */
record Destino(Path raiz, String instalacao) {
    /** Leva o {@code id} da Instalação. Uma pen retirada deixa uma pasta vazia, que não o tem. */
    static final String MARCA = "gestpro-destino.txt";
    static final String REGISTO = "registo-series.json";
    static final String DOCUMENTOS = "documentos";
    static final String PARTE = ".parte";
    private static final int RECENTES = 30;
    private static final int MESES = 12;
    private static final Pattern NOME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{6}Z");
    private static final DateTimeFormatter FORMATO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    /** Sem dois pontos, que o Windows não aceita. A ordem dos nomes é a das datas. */
    static String nome(Instant quando) {
        return FORMATO.format(quando);
    }

    void exigir() throws Falha {
        String marca;
        try {
            marca = Files.readString(raiz.resolve(MARCA), StandardCharsets.UTF_8).strip();
        } catch (NoSuchFileException e) {
            throw new Falha(ErroDeCopia.DESTINO_EM_FALTA);
        } catch (IOException e) {
            throw new Falha(ErroDeCopia.DESTINO_INACESSIVEL);
        }
        if (!marca.equals(instalacao)) throw new Falha(ErroDeCopia.DESTINO_DE_OUTRA_INSTALACAO);
    }

    /** Repetir na mesma pasta não faz nada. A de outra Instalação recusa-se: as cópias das duas misturavam-se. */
    void preparar() throws IOException, Falha {
        Files.createDirectories(raiz);
        try {
            Files.writeString(raiz.resolve(MARCA), instalacao + "\n", java.nio.file.StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException e) {
            exigir();
        }
    }

    Path pasta(String nome) {
        return raiz.resolve(nome);
    }

    /** As completas, da mais recente para a mais antiga. */
    List<String> copias() throws IOException {
        try (var tudo = Files.list(raiz)) {
            return tudo.filter(Files::isDirectory).map(p -> p.getFileName().toString()).filter(n -> NOME.matcher(n).matches()).sorted(Comparator.reverseOrder()).toList();
        }
    }

    /** O que ficou de tentativas que não acabaram. Só o que tem a forma dos nossos nomes. */
    void limparPartes() throws IOException {
        List<Path> partes;
        try (var tudo = Files.list(raiz)) {
            partes = tudo.filter(p -> p.getFileName().toString().endsWith(PARTE) && NOME.matcher(p.getFileName().toString().replace(PARTE, "")).matches()).toList();
        }
        for (var parte : partes) DiscoDoDestino.apagarPasta(parte);
        var documentos = raiz.resolve(DOCUMENTOS);
        if (Files.notExists(documentos)) return;
        try (var tudo = Files.walk(documentos)) {
            for (var parte : tudo.filter(p -> p.getFileName().toString().endsWith(PARTE)).toList()) Files.deleteIfExists(parte);
        }
    }

    /** A mais recente. Uma de data futura, de quando o relógio esteve adiantado, só se não houver outra. */
    Optional<String> ultima(Instant agora) throws IOException {
        var copias = copias();
        return copias.stream().filter(n -> n.compareTo(nome(agora)) <= 0).findFirst().or(() -> copias.stream().findFirst());
    }

    /**
     * Ficam as mais recentes e a primeira de cada mês. Conta-se pelas que há e não pela data de hoje: um relógio adiantado
     * apagava-as quase todas. As de data futura, de quando ele esteve adiantado, contam à parte: senão, passavam por ser as
     * mais recentes durante anos, e as verdadeiras apagavam-se.
     *
     * @param nunca as que não se apagam em caso nenhum: a que se acabou de fazer e a última que passou o teste
     */
    void aplicarRetencao(Set<String> nunca, Instant agora) throws IOException {
        var copias = copias();
        var ficam = new HashSet<>(nunca);
        copias.stream().collect(Collectors.partitioningBy(n -> n.compareTo(nome(agora)) > 0)).values().forEach(parte -> ficam.addAll(asQueFicam(parte)));
        for (var nome : copias) {
            if (ficam.contains(nome)) continue;
            // Primeiro deixa de parecer uma cópia: a meio de apagar, já não está completa.
            var parte = raiz.resolve(nome + PARTE);
            DiscoDoDestino.apagarPasta(parte);
            Files.move(raiz.resolve(nome), parte);
            DiscoDoDestino.apagarPasta(parte);
        }
        apagarDocumentosSemCopia();
    }

    private static Set<String> asQueFicam(List<String> copias) {
        var ficam = copias.stream().limit(RECENTES).collect(Collectors.toCollection(HashSet::new));
        copias.stream().collect(Collectors.toMap(n -> n.substring(0, 7), n -> n, (a, b) -> a.compareTo(b) < 0 ? a : b)).entrySet().stream()
            .sorted((a, b) -> b.getKey().compareTo(a.getKey())).limit(MESES).forEach(m -> ficam.add(m.getValue()));
        return ficam;
    }

    /** Cada conjunto de chaves tem a sua pasta de documentos: apaga-se com a última cópia que a usa. */
    private void apagarDocumentosSemCopia() throws IOException {
        var usadas = new HashSet<String>();
        for (var nome : copias()) {
            try {
                usadas.add(CopiaGuardada.abrir(pasta(nome)).manifesto().documentos());
            } catch (Falha e) {
                return; // sem saber o que esta usa, não se apaga nada
            }
        }
        var documentos = raiz.resolve(DOCUMENTOS);
        if (Files.notExists(documentos)) return;
        List<Path> pastas;
        try (var tudo = Files.list(documentos)) {
            pastas = tudo.filter(p -> CopiaGuardada.CONJUNTO.matcher(p.getFileName().toString()).matches() && !usadas.contains(p.getFileName().toString())).toList();
        }
        for (var pasta : pastas) DiscoDoDestino.apagarPasta(pasta);
    }
}
