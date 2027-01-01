-- RASCUNHO. Inventário: a entrada de stock de uma recepção de compra. Sem número de migração.

-- Os nomes dos três CHECK de V10 são os que o PostgreSQL 18 lhes deu (confirmados numa base com V1 a V23).
ALTER TABLE movimento_stock
    DROP CONSTRAINT movimento_stock_documento_tipo_check,
    DROP CONSTRAINT movimento_stock_check,
    DROP CONSTRAINT movimento_stock_check1,
    ADD CONSTRAINT movimento_stock_documento_tipo_check CHECK (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario', 'StockInicial', 'Perda', 'Manual', 'RecebimentoCompra')),
    ADD CONSTRAINT movimento_stock_documento_check CHECK ((documento_id IS NOT NULL) = (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario', 'RecebimentoCompra'))),
    ADD CONSTRAINT movimento_stock_custo_check CHECK (custo_unitario IS NULL OR documento_tipo IN ('StockInicial', 'RecebimentoCompra')),
    ADD CONSTRAINT movimento_stock_recepcao_check CHECK (documento_tipo <> 'RecebimentoCompra' OR (tipo = 'ENTRADA' AND custo_unitario IS NOT NULL));
