-- Um cheque devolvido ou uma transferência que falhou: anula-se o recebimento, mas nunca houve dinheiro a devolver.
ALTER TABLE recebimento_anulacao
    ADD COLUMN nao_cobrado boolean NOT NULL DEFAULT false,
    -- Como o não cobrado deixou a factura: o que ficou recebido e o que já se tinha devolvido. É até aqui que um engano
    -- lançado depois se pode anular. Vazio nas outras anulações e nas de notas de débito, de que nunca se devolve nada.
    ADD COLUMN ficou_recebido numeric(18,2),
    ADD COLUMN ficou_devolvido numeric(18,2),
    ADD CONSTRAINT nao_cobrado_sem_caixa CHECK (NOT nao_cobrado OR sessao_caixa IS NULL),
    ADD CONSTRAINT nao_cobrado_como_ficou CHECK (num_nonnulls(ficou_recebido, ficou_devolvido) IN (0, 2) AND (nao_cobrado OR ficou_recebido IS NULL));
