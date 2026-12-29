-- Para as tabelas que só crescem.
CREATE FUNCTION recusar_alteracao() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A tabela % só aceita acréscimos', TG_TABLE_NAME;
END $$;

-- Uma Instalação serve uma só empresa: a tabela tem no máximo uma linha.
-- Escrita no primeiro arranque; a chave privada fica na pasta de dados e nunca aqui.
CREATE TABLE instalacao (
    unica          boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    id             text        NOT NULL CHECK (id ~ '^GP-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$'),
    chave_publica  bytea       NOT NULL, -- Ed25519, X.509 SubjectPublicKeyInfo
    criada_em      timestamptz NOT NULL
);
