package mz.gestpro.arranque;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Só a conta do serviço: 700/600 em POSIX, e em Windows uma ACL com uma única entrada. */
final class Permissoes {
    private Permissoes() {}

    static boolean posix(Path caminho) {
        return caminho.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    /** Já nasce fechada: não há um instante em que outra conta lhe possa chegar. */
    static void criarDirectorio(Path pasta) throws IOException {
        FileAttribute<?> atributo = posix(pasta)
            ? PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
            : acl(List.of(soEla(contaDoServico(pasta.getParent()), true)));
        Files.createDirectory(pasta, atributo);
    }

    /** Em Windows, o ficheiro herda a ACL da pasta, que já está fechada. */
    static Path criarTemporario(Path pasta) throws IOException {
        // O «~» não existe nos caminhos de Ficheiros: um temporário nunca colide com um ficheiro pedido.
        if (!posix(pasta)) return Files.createTempFile(pasta, "~", "~");
        return Files.createTempFile(pasta, "~", "~", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    }

    /** Corrige o que estiver aberto de mais; se não conseguir, o servidor não arranca. */
    static void proteger(Path caminho) {
        try {
            var pasta = Files.isDirectory(caminho, NOFOLLOW_LINKS);
            // Se não se conseguir criar aqui um temporário, também não se vai mexer nas permissões.
            var conta = contaDoServico(pasta ? caminho : caminho.getParent());
            if (!Files.getOwner(caminho, NOFOLLOW_LINKS).equals(conta)) throw recusa(caminho, "pertence a outra conta", null);
            if (posix(caminho)) {
                Set<PosixFilePermission> pretendidas = PosixFilePermissions.fromString(pasta ? "rwx------" : "rw-------");
                if (!Files.getPosixFilePermissions(caminho, NOFOLLOW_LINKS).equals(pretendidas))
                    Files.setPosixFilePermissions(caminho, pretendidas);
                if (!Files.getPosixFilePermissions(caminho, NOFOLLOW_LINKS).equals(pretendidas))
                    throw recusa(caminho, "as permissões não mudaram", null);
            } else {
                var vista = Files.getFileAttributeView(caminho, AclFileAttributeView.class, NOFOLLOW_LINKS);
                if (vista == null) throw recusa(caminho, "o sistema de ficheiros não tem permissões", null);
                if (!soDe(vista.getAcl(), conta)) vista.setAcl(List.of(soEla(conta, pasta)));
                if (!soDe(vista.getAcl(), conta)) throw recusa(caminho, "a ACL não mudou", null);
            }
        } catch (IOException e) {
            throw recusa(caminho, e instanceof FileSystemException f && f.getReason() != null ? f.getReason() : e.getClass().getSimpleName(), e);
        }
    }

    private static boolean soDe(List<AclEntry> acl, UserPrincipal conta) {
        return !acl.isEmpty() && acl.stream().allMatch(e -> e.principal().equals(conta));
    }

    /** O dono do que este processo cria. */
    private static UserPrincipal contaDoServico(Path pasta) throws IOException {
        var sonda = Files.createTempFile(pasta, "~", "~");
        try {
            return Files.getOwner(sonda);
        } finally {
            Files.delete(sonda);
        }
    }

    private static AclEntry soEla(UserPrincipal conta, boolean pasta) {
        var entrada = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(conta)
            .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if (pasta) entrada.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT);
        return entrada.build();
    }

    private static FileAttribute<List<AclEntry>> acl(List<AclEntry> entradas) {
        return new FileAttribute<>() {
            @Override
            public String name() {
                return "acl:acl";
            }

            @Override
            public List<AclEntry> value() {
                return entradas;
            }
        };
    }

    private static IllegalStateException recusa(Path caminho, String motivo, Exception causa) {
        return new IllegalStateException("Não é possível proteger «" + caminho + "»: " + motivo
            + ". Só a conta do serviço pode ter acesso: corrija o dono e as permissões, ou indique outra pasta de dados.", causa);
    }
}
