CREATE TABLE utilizador (
    id                  uuid        PRIMARY KEY,
    nome_utilizador     text        NOT NULL CHECK (nome_utilizador = lower(nome_utilizador) AND nome_utilizador ~ '^[a-z0-9._-]{3,64}$'),
    nome                text        NOT NULL CHECK (length(btrim(nome)) BETWEEN 1 AND 120),
    palavra_passe       text        NOT NULL, -- Argon2id
    activo              boolean     NOT NULL DEFAULT true,
    criado_em           timestamptz NOT NULL,
    CONSTRAINT utilizador_nome_unico UNIQUE (nome_utilizador)
);

-- Tentativas falhadas por nome escrito, exista a conta ou não: separá-las diria quais existem.
-- Guarda-se o SHA-256 do nome, porque às vezes escreve-se ali a palavra-passe. Apagam-se passados 15 minutos.
CREATE TABLE falha_entrada (
    nome_sha256   bytea       PRIMARY KEY CHECK (octet_length(nome_sha256) = 32),
    falhas        integer     NOT NULL CHECK (falhas > 0),
    ultima_em     timestamptz NOT NULL,
    bloqueado_ate timestamptz
);
CREATE INDEX falha_entrada_ultima_em ON falha_entrada (ultima_em);

CREATE TABLE permissao (
    codigo    text PRIMARY KEY,
    descricao text NOT NULL
);

CREATE TABLE papel (
    codigo    text PRIMARY KEY,
    descricao text NOT NULL
);

CREATE TABLE papel_permissao (
    papel     text NOT NULL REFERENCES papel,
    permissao text NOT NULL REFERENCES permissao,
    PRIMARY KEY (papel, permissao)
);

CREATE TABLE utilizador_papel (
    utilizador uuid NOT NULL REFERENCES utilizador,
    papel      text NOT NULL REFERENCES papel,
    PRIMARY KEY (utilizador, papel)
);

-- Guarda-se o SHA-256 do testemunho, nunca o testemunho.
CREATE TABLE sessao (
    testemunho_sha256 bytea       PRIMARY KEY CHECK (octet_length(testemunho_sha256) = 32),
    utilizador        uuid        NOT NULL REFERENCES utilizador,
    criada_em         timestamptz NOT NULL,
    ultimo_uso_em     timestamptz NOT NULL,
    expira_em         timestamptz NOT NULL
);
CREATE INDEX sessao_utilizador ON sessao (utilizador);

-- Código de recuperação: repõe o acesso do administrador. Só o Argon2id; usado uma vez, é substituído.
CREATE TABLE codigo_recuperacao (
    unica     boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    codigo    text        NOT NULL,
    criado_em timestamptz NOT NULL
);

-- Trilho de acessos: entradas, falhas, bloqueios e alterações de contas. Só por acréscimo.
CREATE TABLE registo_acesso (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instante   timestamptz NOT NULL,
    accao      text        NOT NULL,
    utilizador uuid        REFERENCES utilizador, -- a conta visada; nulo se não existe
    autor      uuid        REFERENCES utilizador  -- quem o fez; nulo antes de haver sessão
);
CREATE INDEX registo_acesso_instante ON registo_acesso (instante);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON registo_acesso EXECUTE FUNCTION recusar_alteracao();
