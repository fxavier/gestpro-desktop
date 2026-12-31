-- Faturação: o registo de impressões. «2.ª via» calcula-se daqui: já houve outra que não se saiba ter falhado.

-- Só acréscimos. Conta também a entrega do PDF, porque quem tem o ficheiro o pode imprimir.
CREATE TABLE impressao (
    id               uuid        PRIMARY KEY, -- do Posto num talão: repetir o pedido devolve o mesmo
    documento_tipo   text        NOT NULL CHECK (documento_tipo IN ('FATURA', 'NOTA_CREDITO', 'NOTA_DEBITO')),
    documento_id     uuid        NOT NULL,
    formato          text        NOT NULL CHECK (formato IN ('TALAO', 'A4')),
    segunda_via      boolean     NOT NULL, -- o que se imprimiu; não se recalcula
    -- Com isto e a marca voltam a compor-se os mesmos octetos.
    colunas          integer     CHECK (colunas IN (32, 42, 48)),
    pagina_de_codigo text,
    numero_da_pagina integer     CHECK (numero_da_pagina BETWEEN 0 AND 255),
    pedida_por       uuid        NOT NULL,
    posto            uuid        NOT NULL,
    pedida_em        timestamptz NOT NULL,
    CHECK (num_nonnulls(colunas, pagina_de_codigo, numero_da_pagina) = CASE formato WHEN 'TALAO' THEN 3 ELSE 0 END)
);
CREATE INDEX impressao_documento ON impressao (documento_tipo, documento_id);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON impressao EXECUTE FUNCTION recusar_alteracao();

-- Só acréscimos, e um só por impressão. Sem linha, não se sabe: conta como impressa.
CREATE TABLE impressao_resultado (
    impressao     uuid        PRIMARY KEY REFERENCES impressao,
    resultado     text        NOT NULL CHECK (resultado IN ('IMPRESSA', 'SEM_CONFIRMACAO', 'FALHOU')),
    motivo        text,
    registado_por uuid        NOT NULL,
    registado_em  timestamptz NOT NULL
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON impressao_resultado EXECUTE FUNCTION recusar_alteracao();

-- Do Caixa: saber se um documento trouxe dinheiro, para abrir a gaveta.
CREATE INDEX movimento_caixa_documento ON movimento_caixa (documento_id);
