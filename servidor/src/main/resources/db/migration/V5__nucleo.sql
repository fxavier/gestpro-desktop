-- Tabelas do módulo Núcleo: empresa, clientes, produtos, séries, IVA e contabilidade.

-- O nome e o NUIT não estão aqui: vêm da Licença.
CREATE TABLE empresa (
    unica      boolean PRIMARY KEY DEFAULT true CHECK (unica),
    endereco   text    NOT NULL,
    cidade     text    NOT NULL,
    provincia  text    NOT NULL,
    telefone   text,
    email      text,
    regime_iva text    NOT NULL CHECK (regime_iva IN ('NORMAL', 'SIMPLIFICADO', 'ISENTO'))
);

CREATE SEQUENCE cliente_codigo;
CREATE TABLE cliente (
    id             uuid        PRIMARY KEY,
    codigo         text        NOT NULL UNIQUE, -- CLI-0001
    nome           text        NOT NULL,
    tipo           text        NOT NULL CHECK (tipo IN ('FISICA', 'JURIDICA', 'REVENDEDOR')),
    nuit           text        NOT NULL UNIQUE CHECK (nuit ~ '^[0-9]{9}$'),
    email          text,
    telefone       text,
    endereco       text,
    cidade         text,
    dias_pagamento integer     NOT NULL DEFAULT 30 CHECK (dias_pagamento BETWEEN 0 AND 365),
    activo         boolean     NOT NULL DEFAULT true,
    criado_em      timestamptz NOT NULL
);

-- Cada taxa vale entre as duas datas, inclusive. O cliente não a altera: muda por migração ou, mais tarde, por pacote assinado.
CREATE TABLE taxa_iva (
    taxa          numeric(9,6) NOT NULL CHECK (taxa >= 0 AND taxa < 1),
    vigente_desde date         NOT NULL,
    vigente_ate   date         CHECK (vigente_ate >= vigente_desde),
    PRIMARY KEY (taxa, vigente_desde)
);
INSERT INTO taxa_iva (taxa, vigente_desde) VALUES (0, '2023-01-01'), (0.16, '2023-01-01');

CREATE TABLE produto (
    id             uuid          PRIMARY KEY,
    sku            text          NOT NULL UNIQUE,
    nome           text          NOT NULL,
    unidade_medida text          NOT NULL,
    preco_venda    numeric(18,2) NOT NULL CHECK (preco_venda >= 0),
    taxa_iva       numeric(9,6)  NOT NULL,
    activo         boolean       NOT NULL DEFAULT true,
    criado_em      timestamptz   NOT NULL
);

-- Uma série por tipo e ano civil de Maputo. A linha fica trancada desde que se pede o número até ao fim da transacção.
CREATE TABLE serie_documento (
    id             uuid    PRIMARY KEY,
    tipo           text    NOT NULL CHECK (tipo IN ('FATURA')),
    prefixo        text    NOT NULL,
    ano            integer NOT NULL,
    proximo_numero integer NOT NULL DEFAULT 1 CHECK (proximo_numero >= 1),
    ultima_data    date,   -- dia de Maputo do último documento numerado
    UNIQUE (tipo, ano),
    UNIQUE (prefixo, ano)
);
-- Um número usado não volta a sair, nem por engano de quem mexa na base.
CREATE FUNCTION so_avancar_serie() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Uma série não se apaga';
    END IF;
    IF NEW.proximo_numero < OLD.proximo_numero OR (OLD.ultima_data IS NOT NULL AND NEW.ultima_data IS DISTINCT FROM greatest(NEW.ultima_data, OLD.ultima_data))
        OR (NEW.id, NEW.tipo, NEW.prefixo, NEW.ano) IS DISTINCT FROM (OLD.id, OLD.tipo, OLD.prefixo, OLD.ano)
    THEN RAISE EXCEPTION 'Uma série só avança';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER so_avanca BEFORE UPDATE OR DELETE ON serie_documento FOR EACH ROW EXECUTE FUNCTION so_avancar_serie();
CREATE TRIGGER nao_se_esvazia BEFORE TRUNCATE ON serie_documento EXECUTE FUNCTION so_avancar_serie();

CREATE TABLE conta_pgc (
    codigo            text    PRIMARY KEY,
    nome              text    NOT NULL,
    classe            integer NOT NULL CHECK (classe BETWEEN 1 AND 8),
    tipo              text    NOT NULL,
    natureza          text    NOT NULL CHECK (natureza IN ('DEVEDORA', 'CREDORA')),
    nivel             integer NOT NULL,
    conta_mae         text    REFERENCES conta_pgc,
    aceita_lancamento boolean NOT NULL
);

CREATE TABLE diario (
    codigo text PRIMARY KEY,
    nome   text NOT NULL
);

-- Só acréscimos: um lançamento corrige-se com outro.
CREATE TABLE lancamento (
    id             uuid          PRIMARY KEY,
    diario         text          NOT NULL REFERENCES diario,
    periodo        text          NOT NULL CHECK (periodo ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'), -- mês de Maputo da data
    numero         integer       NOT NULL CHECK (numero >= 1),
    data           timestamptz   NOT NULL,
    origem         text          NOT NULL,
    documento_tipo text          NOT NULL,
    documento_id   uuid          NOT NULL,
    historico      text          NOT NULL,
    valor_total    numeric(18,2) NOT NULL CHECK (valor_total >= 0),
    criado_por     uuid          NOT NULL,
    criado_em      timestamptz   NOT NULL,
    UNIQUE (diario, periodo, numero)
);
CREATE INDEX lancamento_data ON lancamento (data);

CREATE TABLE partida (
    lancamento uuid          NOT NULL REFERENCES lancamento,
    ordem      integer       NOT NULL,
    conta      text          NOT NULL REFERENCES conta_pgc,
    lado       text          NOT NULL CHECK (lado IN ('DEBITO', 'CREDITO')),
    valor      numeric(18,2) NOT NULL CHECK (valor >= 0),
    historico  text          NOT NULL,
    PRIMARY KEY (lancamento, ordem)
);
CREATE INDEX partida_conta ON partida (conta);

CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON lancamento EXECUTE FUNCTION recusar_alteracao();
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON partida EXECUTE FUNCTION recusar_alteracao();

-- No COMMIT, cada lançamento novo tem de estar equilibrado e bater com o seu total.
CREATE FUNCTION exigir_equilibrio() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    alvo uuid := CASE TG_TABLE_NAME WHEN 'lancamento' THEN (to_jsonb(NEW) ->> 'id')::uuid ELSE (to_jsonb(NEW) ->> 'lancamento')::uuid END;
BEGIN
    IF NOT EXISTS (
        SELECT FROM lancamento l JOIN partida p ON p.lancamento = l.id WHERE l.id = alvo GROUP BY l.id
        HAVING sum(p.valor) FILTER (WHERE p.lado = 'DEBITO') = l.valor_total AND sum(p.valor) FILTER (WHERE p.lado = 'CREDITO') = l.valor_total
    ) THEN RAISE EXCEPTION 'Lançamento % desequilibrado', alvo;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER equilibrado AFTER INSERT ON lancamento DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_equilibrio();
CREATE CONSTRAINT TRIGGER equilibrado AFTER INSERT ON partida DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_equilibrio();
