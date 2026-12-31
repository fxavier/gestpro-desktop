-- Um cheque devolvido ou uma transferência que falhou: anula-se o recebimento, mas nunca houve dinheiro a devolver.
ALTER TABLE recebimento_anulacao
    ADD COLUMN nao_cobrado boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT nao_cobrado_sem_caixa CHECK (NOT nao_cobrado OR sessao_caixa IS NULL);
