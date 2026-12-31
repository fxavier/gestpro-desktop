package mz.gestpro.nucleo;

import java.util.Optional;

/**
 * A cópia do Registo externo de séries no destino das cópias de segurança. Não prova o último número, porque pode estar
 * atrasada; mas se estiver <b>à frente</b> do registo local, foi este que recuou. As Cópias implementam-na.
 */
public interface CopiaDoRegisto {
    /** O registo mudou. Não espera pelo destino: chama-se a meio de uma venda. */
    void mudou();

    /** O que lá está agora. Vazio se o destino faltar, for de outra Instalação ou não se ler. */
    Optional<byte[]> ler();
}
