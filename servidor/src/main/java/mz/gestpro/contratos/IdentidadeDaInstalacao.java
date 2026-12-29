package mz.gestpro.contratos;

/** Quem é esta Instalação. É a isto que a Licença se liga. */
public interface IdentidadeDaInstalacao {
    /** Por exemplo GP-7F3K-92QX. Calculado da chave pública: muda se e só se ela mudar. */
    String id();

    /** Ed25519, em SubjectPublicKeyInfo. É a da chave privada que esta máquina tem de facto. */
    byte[] chavePublica();
}
