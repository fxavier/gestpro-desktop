-- Faturação: Factura-Recibo, segundo hash, notas de crédito e de débito, recebimentos.
-- Pago, em aberto, vencida, liquidada e cancelada calculam-se na leitura: não há coluna de estado.

ALTER TABLE fatura
    ADD tipo                text          NOT NULL DEFAULT 'FATURA' CHECK (tipo IN ('FATURA', 'FATURA_RECIBO')),
    ADD recebido_na_emissao numeric(18,2) NOT NULL DEFAULT 0,
    -- Cobre o que o hash do gespro deixa de fora, mais ele próprio e o hash_completo anterior da série.
    ADD hash_completo       text          CHECK (hash_completo ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT recebido_certo CHECK (recebido_na_emissao BETWEEN 0 AND total AND (tipo = 'FATURA' OR recebido_na_emissao = total)),
    ADD CONSTRAINT hash_completo_obrigatorio CHECK (hash_completo IS NOT NULL) NOT VALID;
    -- As emitidas antes desta migração não têm hash_completo, e não se alteram.

CREATE TABLE nota_credito (
    id                  uuid           PRIMARY KEY, -- escolhido pelo Posto
    serie               uuid           NOT NULL REFERENCES serie_documento,
    sequencia           integer        NOT NULL CHECK (sequencia >= 1),
    numero              text           NOT NULL UNIQUE, -- NC/2026/000001
    fatura              uuid           NOT NULL REFERENCES fatura,
    fatura_numero       text           NOT NULL, -- entra no hash
    motivo              text           NOT NULL,
    data_emissao        timestamptz(3) NOT NULL,
    subtotal            numeric(18,2)  NOT NULL,
    iva_total           numeric(18,2)  NOT NULL,
    total               numeric(18,2)  NOT NULL CHECK (total > 0),
    numero_de_linhas    integer        NOT NULL CHECK (numero_de_linhas >= 1),
    emitente_nome       text           NOT NULL,
    emitente_nuit       text           NOT NULL,
    emitente_morada     text           NOT NULL,
    emitente_contacto   text,
    emitente_regime_iva text           NOT NULL,
    cliente             uuid           NOT NULL REFERENCES cliente,
    cliente_nome        text           NOT NULL, -- nome, NUIT e morada: os da fatura
    cliente_nuit        text           NOT NULL,
    cliente_morada      text,
    hash                text           NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    hash_completo       text           NOT NULL CHECK (hash_completo ~ '^[0-9a-f]{64}$'),
    lancamento          uuid           NOT NULL UNIQUE REFERENCES lancamento,
    emitida_por         uuid           NOT NULL,
    emitida_em          timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK (total = subtotal + iva_total)
);
CREATE INDEX nota_credito_fatura ON nota_credito (fatura);
CREATE INDEX nota_credito_data ON nota_credito (data_emissao DESC, id);

CREATE TABLE nota_credito_linha (
    nota            uuid          NOT NULL REFERENCES nota_credito,
    ordem           integer       NOT NULL,
    fatura          uuid          NOT NULL,
    fatura_ordem    integer       NOT NULL, -- a linha da fatura que esta credita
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
    conta_vendas    text          NOT NULL REFERENCES conta_pgc, -- a da linha da fatura
    PRIMARY KEY (nota, ordem),
    UNIQUE (nota, fatura_ordem),
    FOREIGN KEY (fatura, fatura_ordem) REFERENCES fatura_linha,
    CHECK ((taxa_iva = 0) = (motivo_isencao IS NOT NULL)),
    CHECK (total = subtotal + iva)
);

CREATE TABLE nota_debito (
    id                  uuid           PRIMARY KEY,
    serie               uuid           NOT NULL REFERENCES serie_documento,
    sequencia           integer        NOT NULL CHECK (sequencia >= 1),
    numero              text           NOT NULL UNIQUE, -- ND/2026/000001
    fatura              uuid           REFERENCES fatura,
    fatura_numero       text,
    natureza            text           NOT NULL CHECK (natureza IN ('ACERTO_PRECO', 'JUROS_MORA', 'PENALIZACAO', 'DESPESAS_REPERCUTIDAS', 'OUTRO')),
    conta_credito       text           NOT NULL REFERENCES conta_pgc,
    motivo              text           NOT NULL,
    data_emissao        timestamptz(3) NOT NULL,
    subtotal            numeric(18,2)  NOT NULL,
    iva_total           numeric(18,2)  NOT NULL,
    total               numeric(18,2)  NOT NULL CHECK (total > 0),
    numero_de_linhas    integer        NOT NULL CHECK (numero_de_linhas >= 1),
    emitente_nome       text           NOT NULL,
    emitente_nuit       text           NOT NULL,
    emitente_morada     text           NOT NULL,
    emitente_contacto   text,
    emitente_regime_iva text           NOT NULL,
    cliente             uuid           NOT NULL REFERENCES cliente,
    cliente_nome        text           NOT NULL,
    cliente_nuit        text           NOT NULL,
    cliente_morada      text,
    hash                text           NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    hash_completo       text           NOT NULL CHECK (hash_completo ~ '^[0-9a-f]{64}$'),
    lancamento          uuid           NOT NULL UNIQUE REFERENCES lancamento,
    emitida_por         uuid           NOT NULL,
    emitida_em          timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK ((fatura IS NULL) = (fatura_numero IS NULL)),
    CHECK (total = subtotal + iva_total)
);
CREATE INDEX nota_debito_cliente ON nota_debito (cliente);
CREATE INDEX nota_debito_data ON nota_debito (data_emissao DESC, id);

CREATE TABLE nota_debito_linha (
    nota           uuid          NOT NULL REFERENCES nota_debito,
    ordem          integer       NOT NULL,
    descricao      text          NOT NULL,
    quantidade     numeric(18,4) NOT NULL CHECK (quantidade > 0),
    preco_unitario numeric(18,2) NOT NULL CHECK (preco_unitario >= 0),
    desconto       numeric(18,2) NOT NULL CHECK (desconto >= 0),
    taxa_iva       numeric(9,6)  NOT NULL,
    motivo_isencao text,
    subtotal       numeric(18,2) NOT NULL CHECK (subtotal >= 0),
    iva            numeric(18,2) NOT NULL CHECK (iva >= 0),
    total          numeric(18,2) NOT NULL,
    PRIMARY KEY (nota, ordem),
    CHECK ((taxa_iva = 0) = (motivo_isencao IS NOT NULL)),
    CHECK (total = subtotal + iva)
);

-- No COMMIT, as linhas de uma nota são exactamente as que ela diz ter e somam os seus totais.
CREATE FUNCTION exigir_linhas_da_nota() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    tabela text := regexp_replace(TG_TABLE_NAME, '_linha$', '');
    alvo   uuid := CASE WHEN tabela = TG_TABLE_NAME THEN (to_jsonb(NEW) ->> 'id')::uuid ELSE (to_jsonb(NEW) ->> 'nota')::uuid END;
    certa  boolean;
BEGIN
    EXECUTE format('SELECT EXISTS (SELECT FROM %1$I n JOIN %2$I l ON l.nota = n.id WHERE n.id = $1 GROUP BY n.id
        HAVING count(*) = n.numero_de_linhas AND sum(l.subtotal) = n.subtotal AND sum(l.iva) = n.iva_total)', tabela, tabela || '_linha') INTO certa USING alvo;
    IF NOT certa THEN RAISE EXCEPTION 'As linhas da nota % não batem com ela', alvo;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON nota_credito DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_nota();
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON nota_credito_linha DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_nota();
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON nota_debito DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_nota();
CREATE CONSTRAINT TRIGGER linhas_certas AFTER INSERT ON nota_debito_linha DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_linhas_da_nota();

-- Dinheiro que entrou depois da emissão. O que entrou nela está em fatura.recebido_na_emissao.
CREATE TABLE recebimento (
    id             uuid           PRIMARY KEY,
    fatura         uuid           REFERENCES fatura,
    nota_debito    uuid           REFERENCES nota_debito,
    valor          numeric(18,2)  NOT NULL CHECK (valor > 0),
    recebido_em    timestamptz(3) NOT NULL,
    meio           text           NOT NULL CHECK (meio IN ('DINHEIRO', 'TRANSFERENCIA', 'CHEQUE', 'MPESA', 'EMOLA')),
    conta_bancaria uuid           REFERENCES conta_bancaria,
    sessao_caixa   uuid,          -- sem chave estrangeira: é de outro módulo
    observacoes    text,
    lancamento     uuid           NOT NULL UNIQUE REFERENCES lancamento,
    autor          uuid           NOT NULL,
    registado_em   timestamptz    NOT NULL,
    CHECK (num_nonnulls(fatura, nota_debito) = 1),
    CHECK ((meio = 'DINHEIRO') = (sessao_caixa IS NOT NULL)),
    CHECK ((meio = 'DINHEIRO') = (conta_bancaria IS NULL))
);
CREATE INDEX recebimento_fatura ON recebimento (fatura);
CREATE INDEX recebimento_nota_debito ON recebimento (nota_debito);

CREATE TABLE recebimento_anulacao (
    recebimento  uuid        PRIMARY KEY REFERENCES recebimento,
    motivo       text        NOT NULL,
    sessao_caixa uuid,       -- de onde saiu o dinheiro, que pode não ser a sessão onde entrou
    lancamento   uuid        NOT NULL UNIQUE REFERENCES lancamento,
    autor        uuid        NOT NULL,
    anulado_em   timestamptz NOT NULL
);

-- O que se fez ao valor de uma nota de crédito: abater na fatura (sem lançamento) ou devolver.
CREATE TABLE nota_credito_liquidacao (
    id             uuid          PRIMARY KEY,
    nota           uuid          NOT NULL REFERENCES nota_credito,
    forma          text          NOT NULL CHECK (forma IN ('COMPENSACAO', 'DEVOLUCAO')),
    valor          numeric(18,2) NOT NULL CHECK (valor > 0),
    meio           text          CHECK (meio IN ('DINHEIRO', 'CARTAO', 'TRANSFERENCIA', 'CHEQUE', 'MPESA', 'EMOLA')),
    conta_bancaria uuid          REFERENCES conta_bancaria, -- vazia numa devolução do POS por outro meio: vale a 121
    sessao_caixa   uuid,
    lancamento     uuid          REFERENCES lancamento, -- o POS devolve por vários meios num só lançamento
    autor          uuid          NOT NULL,
    liquidada_em   timestamptz(3) NOT NULL,
    CHECK ((forma = 'COMPENSACAO') = (lancamento IS NULL)),
    CHECK ((forma = 'COMPENSACAO') = (meio IS NULL)),
    CHECK ((meio IS NOT DISTINCT FROM 'DINHEIRO') = (sessao_caixa IS NOT NULL)),
    CHECK (conta_bancaria IS NULL OR meio <> 'DINHEIRO')
);
CREATE INDEX nota_credito_liquidacao_nota ON nota_credito_liquidacao (nota);

CREATE TABLE nota_credito_cancelamento (
    nota         uuid        PRIMARY KEY REFERENCES nota_credito,
    motivo       text        NOT NULL,
    lancamento   uuid        NOT NULL UNIQUE REFERENCES lancamento,
    autor        uuid        NOT NULL,
    cancelada_em timestamptz NOT NULL
);
CREATE TABLE nota_debito_cancelamento (LIKE nota_credito_cancelamento INCLUDING ALL);
ALTER TABLE nota_debito_cancelamento ADD FOREIGN KEY (nota) REFERENCES nota_debito, ADD FOREIGN KEY (lancamento) REFERENCES lancamento;

CREATE TABLE nota_credito_pdf (
    nota      uuid        PRIMARY KEY REFERENCES nota_credito,
    sha256    bytea       NOT NULL CHECK (octet_length(sha256) = 32),
    gerado_em timestamptz NOT NULL
);
CREATE TABLE nota_debito_pdf (
    nota      uuid        PRIMARY KEY REFERENCES nota_debito,
    sha256    bytea       NOT NULL CHECK (octet_length(sha256) = 32),
    gerado_em timestamptz NOT NULL
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['nota_credito', 'nota_credito_linha', 'nota_credito_liquidacao', 'nota_credito_cancelamento', 'nota_credito_pdf',
        'nota_debito', 'nota_debito_linha', 'nota_debito_cancelamento', 'nota_debito_pdf', 'recebimento', 'recebimento_anulacao']
    LOOP EXECUTE format('CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON %I EXECUTE FUNCTION recusar_alteracao()', t);
    END LOOP;
END $$;
