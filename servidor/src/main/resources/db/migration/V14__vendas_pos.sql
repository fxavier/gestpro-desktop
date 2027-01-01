-- Tabelas do módulo Vendas e POS. Uma venda não se altera: anula-se ou devolve-se com uma nota de crédito.

-- De que armazém vende cada Terminal POS. É daqui, porque o Caixa não conhece o Inventário.
CREATE TABLE terminal_armazem (
    terminal uuid PRIMARY KEY REFERENCES terminal_pos,
    armazem  uuid NOT NULL REFERENCES armazem
);

CREATE TABLE sessao_pos (
    id           uuid        PRIMARY KEY,
    sessao_caixa uuid        NOT NULL REFERENCES sessao_caixa,
    operador     uuid        NOT NULL,
    aberta_em    timestamptz NOT NULL,
    fechada_em   timestamptz -- vazia: aberta. Fecha-a o operador ou o fecho do caixa
);
CREATE UNIQUE INDEX uma_sessao_pos_aberta ON sessao_pos (sessao_caixa, operador) WHERE fechada_em IS NULL;

CREATE TABLE venda (
    id               uuid          PRIMARY KEY, -- escolhido pelo Posto, e é também o da fatura
    numero           text          NOT NULL UNIQUE, -- VND/2026/000001
    sessao_pos       uuid          NOT NULL REFERENCES sessao_pos,
    armazem          uuid          NOT NULL REFERENCES armazem,
    cliente          uuid          REFERENCES cliente, -- vazio: Consumidor Final
    fatura           uuid          NOT NULL UNIQUE REFERENCES fatura,
    vendida_em       timestamptz(3) NOT NULL,
    total            numeric(18,2) NOT NULL CHECK (total > 0),
    CHECK (fatura = id)
);
CREATE INDEX venda_data ON venda (vendida_em DESC, id);
CREATE INDEX venda_sessao ON venda (sessao_pos);

-- As linhas são as da fatura. Aqui só o que ela não guarda: o desconto em percentagem, como se escreveu.
CREATE TABLE venda_linha (
    venda                uuid          NOT NULL REFERENCES venda,
    ordem                integer       NOT NULL,
    produto              uuid          NOT NULL REFERENCES produto,
    quantidade           numeric(18,4) NOT NULL CHECK (quantidade > 0),
    desconto_percentagem numeric(5,2)  NOT NULL DEFAULT 0 CHECK (desconto_percentagem BETWEEN 0 AND 100),
    PRIMARY KEY (venda, ordem)
);

CREATE TABLE venda_pagamento (
    venda      uuid          NOT NULL REFERENCES venda,
    ordem      integer       NOT NULL,
    meio       text          NOT NULL CHECK (meio IN ('DINHEIRO', 'CARTAO', 'TRANSFERENCIA', 'MPESA', 'EMOLA', 'CREDITO')),
    valor      numeric(18,2) NOT NULL CHECK (valor > 0), -- sem o troco
    troco      numeric(18,2) NOT NULL DEFAULT 0 CHECK (troco >= 0 AND (troco = 0 OR meio = 'DINHEIRO')),
    referencia text,
    PRIMARY KEY (venda, ordem)
);

-- Anulação (tudo) ou devolução (parte). O que voltou está nas linhas da nota de crédito.
CREATE TABLE venda_devolucao (
    id           uuid        PRIMARY KEY, -- escolhido pelo Posto, e é também o da nota de crédito
    venda        uuid        NOT NULL REFERENCES venda,
    anulacao     boolean     NOT NULL,
    nota_credito uuid        NOT NULL UNIQUE REFERENCES nota_credito,
    sessao_caixa uuid        REFERENCES sessao_caixa, -- de onde saiu dinheiro, se saiu
    motivo       text        NOT NULL,
    autor        uuid        NOT NULL,
    aprovada_por uuid, -- supervisor, se o autor não tinha a permissão
    feita_em     timestamptz NOT NULL,
    CHECK (nota_credito = id)
);
CREATE UNIQUE INDEX uma_anulacao ON venda_devolucao (venda) WHERE anulacao;
CREATE INDEX venda_devolucao_venda ON venda_devolucao (venda);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['venda', 'venda_linha', 'venda_pagamento', 'venda_devolucao']
    LOOP EXECUTE format('CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON %I EXECUTE FUNCTION recusar_alteracao()', t);
    END LOOP;
END $$;

INSERT INTO permissao (codigo, descricao) VALUES ('pos:configurar', 'Dizer de que armazém vende cada Terminal POS');
INSERT INTO papel_permissao (papel, permissao) VALUES ('ADMIN', 'pos:configurar'), ('GESTOR', 'pos:configurar');
