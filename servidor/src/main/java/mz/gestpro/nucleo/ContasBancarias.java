package mz.gestpro.nucleo;

import java.util.UUID;

/** As contas de depósitos da empresa, para quem recebe ou devolve sem ser em dinheiro. */
public interface ContasBancarias {
    enum Tipo { BANCO, CARTEIRA_MOVEL }

    /** A conta do plano que lhe corresponde. Recusa com {@code CONTA_BANCARIA_INVALIDA} se não existir, estiver desactivada ou for de outro tipo. */
    String exigir(UUID contaBancaria, Tipo tipo);
}
