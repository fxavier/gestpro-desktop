-- Núcleo: os cinco tipos de série de Compras e das contas a pagar. Não têm cadeia de hashes nem exigem datas crescentes (Series.Tipo).
ALTER TABLE serie_documento DROP CONSTRAINT serie_documento_tipo_check;
ALTER TABLE serie_documento ADD CONSTRAINT serie_documento_tipo_check CHECK (tipo IN ('FATURA', 'FATURA_RECIBO', 'NOTA_CREDITO', 'NOTA_DEBITO',
    'VENDA', 'SESSAO_CAIXA', 'CONTAGEM_STOCK', 'REQUISICAO_COMPRA', 'COTACAO_RFQ', 'PEDIDO_COMPRA', 'CONTA_PAGAR', 'PAGAMENTO'));
