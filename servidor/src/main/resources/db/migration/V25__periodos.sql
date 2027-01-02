-- Núcleo: apuramento do IVA e fecho do mês. Só acréscimos, e o estado de um mês calcula-se: não há coluna para ele (docs/contratos/periodos.md).

CREATE TABLE apuramento_iva (
    id                  uuid          PRIMARY KEY,
    periodo             text          NOT NULL CHECK (periodo ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    versao              integer       NOT NULL CHECK (versao >= 1),
    lancamento          uuid          UNIQUE REFERENCES lancamento, -- vazio se não há partidas
    liquidado           numeric(18,2) NOT NULL, -- estes três podem ser negativos
    dedutivel           numeric(18,2) NOT NULL,
    regularizacoes      numeric(18,2) NOT NULL,
    credito_anterior    numeric(18,2) NOT NULL CHECK (credito_anterior >= 0),
    saldo               numeric(18,2) NOT NULL, -- positivo: a favor do Estado
    sem_iva_das_compras boolean       NOT NULL,
    por                 uuid          NOT NULL,
    em                  timestamptz   NOT NULL,
    UNIQUE (periodo, versao),
    CHECK (saldo = liquidado - dedutivel + regularizacoes - credito_anterior)
);
CREATE TABLE apuramento_iva_linha (
    apuramento  uuid          NOT NULL REFERENCES apuramento_iva,
    ordem       integer       NOT NULL,
    conta       text          NOT NULL REFERENCES conta_pgc,
    taxa        numeric(9,6),
    base        numeric(18,2),
    imposto     numeric(18,2) NOT NULL,
    divergencia numeric(18,2),
    PRIMARY KEY (apuramento, ordem)
);
CREATE TABLE apuramento_iva_estorno (
    apuramento uuid        PRIMARY KEY REFERENCES apuramento_iva,
    lancamento uuid        UNIQUE REFERENCES lancamento, -- vazio se o apuramento também não tem
    motivo     text        NOT NULL,
    por        uuid        NOT NULL,
    em         timestamptz NOT NULL
);
CREATE TABLE apuramento_iva_declaracao (
    apuramento  uuid        PRIMARY KEY REFERENCES apuramento_iva,
    entregue_em date        NOT NULL,
    referencia  text        NOT NULL,
    por         uuid        NOT NULL,
    em          timestamptz NOT NULL
);

CREATE TABLE fecho_periodo (
    id                    uuid        PRIMARY KEY, -- escolhido pelo Posto
    periodo               text        NOT NULL CHECK (periodo ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    versao                integer     NOT NULL CHECK (versao >= 1),
    apuramento            uuid        NOT NULL REFERENCES apuramento_iva, -- aquele em que o fecho assentou
    balancete             jsonb       NOT NULL,
    sem_custo_das_vendas  boolean     NOT NULL,
    integridade_aceite    text,       -- porque se fechou com a verificação em falha; vazio no caso normal
    por                   uuid        NOT NULL,
    em                    timestamptz NOT NULL,
    UNIQUE (periodo, versao)
);
CREATE TABLE reabertura_periodo (
    fecho  uuid        PRIMARY KEY REFERENCES fecho_periodo,
    motivo text        NOT NULL,
    por    uuid        NOT NULL,
    em     timestamptz NOT NULL
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['apuramento_iva', 'apuramento_iva_linha', 'apuramento_iva_estorno', 'apuramento_iva_declaracao', 'fecho_periodo', 'reabertura_periodo']
    LOOP EXECUTE format('CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON %I EXECUTE FUNCTION recusar_alteracao()', t);
    END LOOP;
END $$;

-- Última barreira: num mês fechado, ou anterior a um fechado, não se lança nada. Não substitui as trancas: dois pedidos cruzados passavam por aqui.
-- Só olha para o fecho. Um mês apurado e por fechar ainda recebe lançamentos, entre eles o do próprio apuramento e o do estorno dele.
CREATE FUNCTION recusar_mes_fechado() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT FROM fecho_periodo f WHERE f.periodo >= NEW.periodo AND NOT EXISTS (SELECT FROM reabertura_periodo r WHERE r.fecho = f.id))
    THEN RAISE EXCEPTION 'O mês % está fechado', NEW.periodo;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER mes_aberto BEFORE INSERT ON lancamento FOR EACH ROW EXECUTE FUNCTION recusar_mes_fechado();
