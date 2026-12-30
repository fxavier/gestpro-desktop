-- Tabelas do módulo Faturação. Um documento emitido não se altera nem se apaga.

CREATE TABLE fatura (
    id               uuid          PRIMARY KEY, -- escolhido pelo Posto: repetir o pedido não emite duas vezes
    serie            uuid          NOT NULL REFERENCES serie_documento,
    sequencia        integer       NOT NULL CHECK (sequencia >= 1),
    numero           text          NOT NULL UNIQUE, -- FAT/2026/000001
    cliente          uuid          NOT NULL REFERENCES cliente,
    data_emissao     timestamptz(3) NOT NULL, -- ao milissegundo, como entra no hash
    data_vencimento  timestamptz(3) NOT NULL,
    subtotal         numeric(18,2) NOT NULL,
    iva_total        numeric(18,2) NOT NULL,
    total            numeric(18,2) NOT NULL,
    numero_de_linhas integer       NOT NULL CHECK (numero_de_linhas >= 1),
    observacoes      text,
    -- Quem emitiu e a quem, tal como eram na emissão. O PDF sai daqui, mesmo que seja gerado mais tarde.
    emitente_nome    text          NOT NULL,
    emitente_nuit    text          NOT NULL,
    emitente_morada  text          NOT NULL,
    emitente_contacto text,
    emitente_regime_iva text       NOT NULL,
    cliente_nome     text          NOT NULL,
    cliente_nuit     text          NOT NULL,
    cliente_morada   text,
    hash             text          NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    lancamento       uuid          NOT NULL UNIQUE REFERENCES lancamento,
    emitida_por      uuid          NOT NULL,
    emitida_em       timestamptz   NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK (data_vencimento >= data_emissao),
    CHECK (total = subtotal + iva_total)
);
CREATE INDEX fatura_cliente ON fatura (cliente);
CREATE INDEX fatura_data ON fatura (data_emissao DESC, id);

CREATE TABLE fatura_linha (
    fatura          uuid          NOT NULL REFERENCES fatura,
    ordem           integer       NOT NULL,
    produto         uuid          REFERENCES produto,
    descricao       text          NOT NULL,
    quantidade      numeric(18,4) NOT NULL CHECK (quantidade > 0),
    preco_unitario  numeric(18,2) NOT NULL CHECK (preco_unitario >= 0),
    desconto        numeric(18,2) NOT NULL CHECK (desconto >= 0),
    taxa_iva        numeric(9,6)  NOT NULL,
    motivo_isencao  text,
    subtotal        numeric(18,2) NOT NULL CHECK (subtotal >= 0),
    iva             numeric(18,2) NOT NULL CHECK (iva >= 0),
    total           numeric(18,2) NOT NULL,
    conta_vendas    text          NOT NULL REFERENCES conta_pgc,
    PRIMARY KEY (fatura, ordem),
    CHECK ((taxa_iva = 0) = (motivo_isencao IS NOT NULL)),
    CHECK (total = subtotal + iva)
);

-- No COMMIT, as linhas são exactamente as que a fatura diz ter e somam os seus totais. Impede também acrescentar uma depois.
CREATE FUNCTION exigir_linhas_da_fatura() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    alvo uuid := CASE TG_TABLE_NAME WHEN 'fatura' THEN (to_jsonb(NEW) ->> 'id')::uuid ELSE (to_jsonb(NEW) ->> 'fatura')::uuid END;
BEGIN
    IF NOT EXISTS (
        SELECT FROM fatura f JOIN fatura_linha l ON l.fatura = f.id WHERE f.id = alvo GROUP BY f.id
        HAVING count(*) = f.numero_de_linhas AND sum(l.subtotal) = f.subtotal AND sum(l.iva) = f.iva_total
    ) THEN RAISE EXCEPTION 'As linhas da fatura % não batem com ela', alvo;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON fatura DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_fatura();
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON fatura_linha DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_fatura();

-- O PDF guarda-se uma só vez, em faturas/<id>.pdf. Sem linha aqui, ainda não foi gerado.
CREATE TABLE fatura_pdf (
    fatura    uuid        PRIMARY KEY REFERENCES fatura,
    sha256    bytea       NOT NULL CHECK (octet_length(sha256) = 32),
    gerado_em timestamptz NOT NULL
);

CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON fatura EXECUTE FUNCTION recusar_alteracao();
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON fatura_linha EXECUTE FUNCTION recusar_alteracao();
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON fatura_pdf EXECUTE FUNCTION recusar_alteracao();
