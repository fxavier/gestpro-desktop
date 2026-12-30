-- Tabelas do módulo Identidade: Postos e PIN.

CREATE TABLE posto (
    id              uuid        PRIMARY KEY,
    nome            text        NOT NULL CHECK (length(btrim(nome)) BETWEEN 1 AND 60),
    segredo_sha256  bytea       NOT NULL UNIQUE CHECK (octet_length(segredo_sha256) = 32),
    emparelhado_em  timestamptz NOT NULL,
    autorizado_por  uuid        REFERENCES utilizador, -- nulo: código de arranque ou de recuperação
    ultimo_uso_em   timestamptz NOT NULL,              -- ao minuto, como na sessão
    desactivado_em  timestamptz,                       -- nulo = activo; não se reactiva, emparelha-se de novo
    desactivado_por uuid        REFERENCES utilizador  -- nulo também se foi a recuperação a substituí-lo
);
CREATE UNIQUE INDEX posto_nome_activo ON posto (lower(nome)) WHERE desactivado_em IS NULL;

-- Gasta-se com DELETE ... RETURNING: só um pedido o apanha.
CREATE TABLE codigo_emparelhamento (
    codigo_sha256 bytea       PRIMARY KEY CHECK (octet_length(codigo_sha256) = 32),
    criado_por    uuid        NOT NULL REFERENCES utilizador,
    expira_em     timestamptz NOT NULL
);

CREATE TABLE pin (
    utilizador  uuid        PRIMARY KEY REFERENCES utilizador,
    pin         text        NOT NULL, -- Argon2id
    falhas      integer     NOT NULL DEFAULT 0 CHECK (falhas BETWEEN 0 AND 5), -- 5 = bloqueado
    definido_em timestamptz NOT NULL
);

DELETE FROM sessao; -- as antigas não têm Posto
ALTER TABLE sessao
    ADD posto  uuid NOT NULL UNIQUE REFERENCES posto, -- uma sessão por Posto
    ADD origem text NOT NULL CHECK (origem IN ('PALAVRA_PASSE', 'PIN'));

-- Do módulo Caixa. Mudar o Terminal de computador é mudar esta coluna.
ALTER TABLE terminal_pos ADD posto uuid UNIQUE REFERENCES posto;
