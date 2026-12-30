-- Núcleo: categorias com conta de vendas, dados de stock do produto e séries da fase 2.

CREATE TABLE categoria_produto (
    id           uuid        PRIMARY KEY,
    nome         text        NOT NULL UNIQUE,
    descricao    text,
    conta_vendas text        REFERENCES conta_pgc CHECK (conta_vendas LIKE '71%'), -- vazia: 711
    activa       boolean     NOT NULL DEFAULT true,
    criado_em    timestamptz NOT NULL
);

ALTER TABLE produto
    ADD categoria      uuid          REFERENCES categoria_produto, -- vazia: 711
    ADD codigo_barras  text          UNIQUE,
    ADD stock_minimo   numeric(18,4) NOT NULL DEFAULT 0 CHECK (stock_minimo >= 0),
    ADD controla_stock boolean       NOT NULL DEFAULT true; -- falso num serviço: vende-se sem baixar stock

ALTER TABLE serie_documento DROP CONSTRAINT serie_documento_tipo_check;
ALTER TABLE serie_documento ADD CONSTRAINT serie_documento_tipo_check CHECK (tipo IN ('FATURA', 'VENDA', 'SESSAO_CAIXA', 'CONTAGEM_STOCK'));

-- Permissões que o gespro não tem ou diz de outra forma (docs/contratos/paridade.md).
INSERT INTO permissao (codigo, descricao) VALUES ('caixa:fechar_de_outro', 'Fechar ou cancelar o caixa aberto por outra pessoa');
INSERT INTO papel_permissao (papel, permissao) VALUES
    ('ADMIN', 'caixa:fechar_de_outro'),
    ('GESTOR', 'caixa:fechar_de_outro'),
    -- No gespro, o OPERADOR cria e altera produtos com 'produtos:write'.
    ('OPERADOR', 'produtos:criar'),
    ('OPERADOR', 'produtos:editar');
