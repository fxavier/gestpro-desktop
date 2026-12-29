package mz.gestpro.contratos;

/** Quem é esta Instalação. É a isto que a Licença se liga. */
public interface IdentidadeDaInstalacao {
    /** Por exemplo GP-7F3K-92QX. */
    String id();

    /** Ed25519, em SubjectPublicKeyInfo. A privada correspondente foi provada no arranque. */
    byte[] chavePublica();
}
