package mz.gestpro.nucleo;

import java.time.YearMonth;
import java.util.List;
import mz.gestpro.contratos.Impedimento;

/**
 * O que um módulo tem por acabar num mês, e que não o deixa fechar. Define-a o Núcleo e implementa-a quem tem o que acabar. Corre na
 * transacção do fecho, com o mês já tomado: só lê, e não pede trancas. Conta também com o módulo desligado ou em Leitura.
 */
public interface ImpedimentosDoFecho {
    List<Impedimento> doMes(YearMonth mes);
}
