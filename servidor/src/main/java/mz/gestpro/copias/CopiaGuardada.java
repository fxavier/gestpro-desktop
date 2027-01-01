package mz.gestpro.copias;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Optional;
import java.util.regex.Pattern;
import mz.gestpro.contratos.DocumentosGuardados.Documento;
import mz.gestpro.copias.ErroDeCopia.Falha;
import tools.jackson.databind.json.JsonMapper;

/** Uma cópia completa, lida do destino. */
record CopiaGuardada(Path pasta, Manifesto manifesto) {
    static final String BASE = "base.cms";
    static final String CHAVE = "chave.p8";
    static final String LICENCA = "licenca.cms";
    /** O nome da pasta de documentos vem do manifesto, que qualquer pessoa pode alterar: não sai desta forma. */
    static final Pattern CONJUNTO = Pattern.compile("[0-9a-f]{16}");
    private static final int MAIOR_MANIFESTO = 1 << 20;

    static CopiaGuardada abrir(Path pasta) throws IOException, Falha {
        var ficheiro = pasta.resolve(Manifesto.NOME);
        if (!Files.isRegularFile(ficheiro) || Files.size(ficheiro) > MAIOR_MANIFESTO) throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
        Manifesto m;
        try {
            m = JsonMapper.shared().readValue(Files.readAllBytes(ficheiro), Manifesto.class);
        } catch (RuntimeException e) {
            throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
        }
        if (m == null || m.feitaEm() == null || m.tamanho() < 0 || m.documentosEmFalta() < 0 || m.ficheiros() == null || !m.ficheiros().containsKey(BASE) || m.documentos() != null && !CONJUNTO.matcher(m.documentos()).matches())
            throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
        return new CopiaGuardada(pasta, m);
    }

    /** Os ficheiros são os que o manifesto diz. Apanha um disco estragado, não quem altere os dois. */
    void conferir() throws IOException, Falha {
        for (var f : manifesto.ficheiros().entrySet()) {
            var nome = f.getKey();
            if (!nome.matches("[a-z0-9-]+\\.(cms|p8|json)") || f.getValue() == null) throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
            var ficheiro = pasta.resolve(nome);
            if (!Files.isRegularFile(ficheiro) || !resumo(ficheiro).equals(f.getValue().sha256())) throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
        }
    }

    /** Sem a chave não se pode abrir, mas vê-se para quem está cifrada. */
    void exigirPara(PublicKey chave) throws IOException, Falha {
        try (var cifrado = ler(pasta.resolve(BASE))) {
            if (!Cifra.eDestinatario(cifrado, chave)) throw new Falha(ErroDeCopia.COPIA_NAO_CONFERE);
        }
    }

    static String resumo(Path ficheiro) throws IOException {
        var sha256 = Cifra.sha256();
        try (var lido = new DigestInputStream(Files.newInputStream(ficheiro), sha256)) {
            lido.transferTo(OutputStream.nullOutputStream());
        }
        return Cifra.hex(sha256.digest());
    }

    void decifrarBase(PrivateKey chave, OutputStream destino) throws IOException, Cifra.NaoAbre {
        try (var cifrado = ler(pasta.resolve(BASE))) {
            Cifra.decifrar(cifrado, chave, destino);
        }
    }

    /** A que estava em vigor quando se fez a cópia. Vazio se não havia. */
    Optional<byte[]> licenca(PrivateKey chave) throws IOException, Cifra.NaoAbre {
        if (!manifesto.ficheiros().containsKey(LICENCA)) return Optional.empty();
        var claro = new ByteArrayOutputStream();
        try (var cifrado = ler(pasta.resolve(LICENCA))) {
            Cifra.decifrar(cifrado, chave, claro);
        }
        return Optional.of(claro.toByteArray());
    }

    /** Vazio não: ou é o PDF que a base refere, ou não abre. */
    byte[] documento(Documento documento, PrivateKey chave) throws IOException, Cifra.NaoAbre {
        var claro = new ByteArrayOutputStream();
        try (var cifrado = ler(ficheiroDoDocumento(pasta.resolveSibling(Destino.DOCUMENTOS).resolve(manifesto.documentos()), documento))) {
            Cifra.decifrar(cifrado, chave, claro);
        }
        var pdf = claro.toByteArray();
        if (!MessageDigest.isEqual(Cifra.sha256().digest(pdf), documento.sha256())) throw new Cifra.NaoAbre("não é o documento");
        return pdf;
    }

    static Path ficheiroDoDocumento(Path conjunto, Documento documento) {
        return conjunto.resolve(documento.caminho() + ".cms");
    }

    private static InputStream ler(Path ficheiro) throws IOException {
        return new BufferedInputStream(Files.newInputStream(ficheiro), 1 << 16);
    }
}
