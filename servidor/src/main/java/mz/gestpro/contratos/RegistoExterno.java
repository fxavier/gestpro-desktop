package mz.gestpro.contratos;

/** O Registo externo de séries, visto pelo ponto único. O que ele garante está em docs/contratos/servidor.md. */
public interface RegistoExterno {
    /** Antes de abrir a transacção. Só faz alguma coisa se o arranque não o conseguiu ler ou criar. */
    void iniciar();

    /**
     * Dentro da transacção de uma emissão, ou de outra operação que, repetida, devolva um número: depois do COMMIT e antes da resposta, o registo tem de ficar com tudo o que a
     * base tem. Repetir um pedido devolve um documento sem numerar, e por isso não chega fazê-lo ao numerar.
     */
    void confirmarNoFim();

    /** Recusa com {@code SERIES_POR_CONFIRMAR} enquanto houver uma decisão das séries por tomar. */
    void exigirSeriesDecididas();
}
