package mz.gestpro.identidade;

import java.util.Optional;

/**
 * O Código de recuperação também abre as cópias de segurança. As Cópias implementam-na, e corre na transacção que muda o
 * código: ou mudam os dois, ou nenhum.
 */
public interface AoMudarCodigoDeRecuperacao {
    /**
     * Os códigos vêm normalizados ({@link Codigo#normalizar}).
     *
     * @param anterior vazio se ninguém o indicou: o que ele protegia não se pode voltar a cifrar
     */
    void mudou(Optional<String> anterior, String novo);
}
