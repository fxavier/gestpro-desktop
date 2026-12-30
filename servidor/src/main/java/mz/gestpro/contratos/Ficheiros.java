package mz.gestpro.contratos;

import java.util.Optional;

/** Ficheiros da Instalação. Desktop: pasta de dados. SaaS: S3. */
public interface Ficheiros {
    /** Caminho relativo, com «/»: segmentos de {@code [a-z0-9._-]}, nunca «..». */
    Optional<byte[]> ler(String caminho);

    /** Substitui por inteiro e de uma só vez: uma falha a meio deixa o conteúdo anterior. */
    void gravar(String caminho, byte[] conteudo);

    void apagar(String caminho);

    /** Em octetos. Sem limite conhecido, o máximo. */
    default long espacoLivre() {
        return Long.MAX_VALUE;
    }
}
