package mz.gestpro.caixa;

import java.util.UUID;

/**
 * O que outro módulo tem de fechar antes de o caixa terminar, seja por fecho ou por cancelamento.
 * Corre na transacção do fecho, <b>antes</b> de o Caixa trancar a sua linha, porque uma venda tranca primeiro a sessão POS.
 * Corre também com esse módulo em Leitura ou desligado. Uma {@code Recusa} impede o fecho.
 */
public interface AoTerminarCaixa {
    void antesDeTerminar(UUID sessaoCaixa);
}
