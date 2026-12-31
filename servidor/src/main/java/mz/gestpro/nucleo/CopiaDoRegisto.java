package mz.gestpro.nucleo;

import java.util.Optional;

/**
 * A cópia do Registo externo de séries no destino das cópias de segurança. Não prova o último número, porque pode estar
 * atrasada; mas se estiver <b>à frente</b> do registo local, foi este que recuou. As Cópias implementam-na.
 */
public interface CopiaDoRegisto {
    /** {@code AUSENTE}: há um destino, mas não está ligado ou não é o desta Instalação. {@code SEM_RESPOSTA}: o disco pendurou. {@code ILEGIVEL}: está lá e não se percebe o que diz. */
    enum Estado { VISTO, AUSENTE, SEM_RESPOSTA, ILEGIVEL }

    /** @param octetos vazio se não houver cópia do registo, ou não houver destino nenhum configurado */
    record Leitura(Estado estado, Optional<byte[]> octetos) {}

    /** O registo mudou. Não espera pelo destino: chama-se a meio de uma venda. */
    void mudou();

    /** O que lá está agora. Pode demorar uns segundos: nunca com uma ligação à base presa. */
    Leitura ler();
}
