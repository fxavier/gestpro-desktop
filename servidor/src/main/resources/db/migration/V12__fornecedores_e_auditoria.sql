-- Núcleo: Consumidor Final, limite de crédito, fornecedores, contas bancárias, estornos, auditoria e importações.

ALTER TABLE cliente ADD limite_credito numeric(18,2) NOT NULL DEFAULT 0 CHECK (limite_credito >= 0); -- zero: sem limite
-- Cliente técnico das vendas sem cliente identificado, com o NUIT que o gespro usa. Ninguém o altera.
INSERT INTO cliente (id, codigo, nome, tipo, nuit, dias_pagamento, criado_em)
    VALUES ('00000000-0000-4000-8000-000000000999', 'CF-000000', 'Consumidor Final', 'FISICA', '999999999', 0, now());

CREATE TABLE fornecedor (
    id             uuid        PRIMARY KEY,
    codigo         text        NOT NULL UNIQUE, -- escolhido por quem o cria
    nome           text        NOT NULL,
    tipo           text        NOT NULL CHECK (tipo IN ('FISICA', 'JURIDICA')),
    nuit           text        NOT NULL UNIQUE CHECK (nuit ~ '^[0-9]{9}$'),
    email          text,
    telefone       text,
    endereco       text,
    cidade         text,
    dias_pagamento integer     NOT NULL DEFAULT 30 CHECK (dias_pagamento BETWEEN 0 AND 365),
    activo         boolean     NOT NULL DEFAULT true,
    criado_em      timestamptz NOT NULL
);

-- Sem saldo: o que há numa conta é o que o razão disser.
CREATE TABLE conta_bancaria (
    id        uuid        PRIMARY KEY,
    nome      text        NOT NULL UNIQUE,
    tipo      text        NOT NULL CHECK (tipo IN ('BANCO', 'CARTEIRA_MOVEL')),
    conta     text        NOT NULL REFERENCES conta_pgc CHECK (conta LIKE '12%'),
    activa    boolean     NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL
);

ALTER TABLE lancamento ADD estorna uuid UNIQUE REFERENCES lancamento;

-- Quem mudou o quê. Só acréscimos, na transacção da mudança.
CREATE TABLE registo_auditoria (
    id           uuid        PRIMARY KEY,
    entidade     text        NOT NULL, -- nome da tabela
    entidade_id  text        NOT NULL,
    operacao     text        NOT NULL,
    antes        jsonb,
    depois       jsonb,
    autor        uuid        NOT NULL,
    registado_em timestamptz NOT NULL
);
CREATE INDEX registo_auditoria_data ON registo_auditoria (registado_em DESC, id);
CREATE INDEX registo_auditoria_entidade ON registo_auditoria (entidade, entidade_id);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON registo_auditoria EXECUTE FUNCTION recusar_alteracao();

CREATE TABLE importacao (
    id            uuid        PRIMARY KEY,
    tipo          text        NOT NULL CHECK (tipo IN ('PRODUTOS', 'CLIENTES', 'FORNECEDORES', 'STOCK_INICIAL')),
    sha256        bytea       NOT NULL CHECK (octet_length(sha256) = 32),
    nome_ficheiro text        NOT NULL,
    linhas        integer     NOT NULL CHECK (linhas >= 1),
    autor         uuid        NOT NULL,
    importada_em  timestamptz NOT NULL,
    UNIQUE (tipo, sha256) -- o mesmo ficheiro não entra duas vezes
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON importacao EXECUTE FUNCTION recusar_alteracao();

ALTER TABLE serie_documento DROP CONSTRAINT serie_documento_tipo_check;
ALTER TABLE serie_documento ADD CONSTRAINT serie_documento_tipo_check
    CHECK (tipo IN ('FATURA', 'FATURA_RECIBO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'VENDA', 'SESSAO_CAIXA', 'CONTAGEM_STOCK'));
