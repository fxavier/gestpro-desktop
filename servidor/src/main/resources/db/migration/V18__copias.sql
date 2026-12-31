-- Módulo copias: as chaves, a escolha do cliente e o que correu bem ou mal. As cópias em si vivem no destino.

CREATE TABLE chave_das_copias (
    unica           boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    publica         bytea       NOT NULL, -- SubjectPublicKeyInfo
    privada_cifrada bytea       NOT NULL, -- PKCS#8 cifrado com o Código de recuperação
    -- Também muda quando só se troca o código: a cópia seguinte tem de levar a chave cifrada com o novo.
    mudada_em       timestamptz NOT NULL
);

-- A resposta do cliente à chave do fornecedor (ADR 0003). Sem linha, ainda não respondeu e não se fazem cópias.
CREATE TABLE copia_config (
    unica               boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    chave_do_fornecedor boolean     NOT NULL,
    decidido_por        uuid        NOT NULL,
    decidido_em         timestamptz NOT NULL
);

-- Uma linha no fim de cada tentativa; não há «em curso».
CREATE TABLE copia (
    ordem                bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY, -- e não a data: o relógio pode ter andado para trás
    tipo                 text        NOT NULL CHECK (tipo IN ('COPIA', 'TESTE')),
    iniciada_em          timestamptz NOT NULL,
    terminada_em         timestamptz NOT NULL,
    pasta                text,
    documentos_em_falta  integer     NOT NULL DEFAULT 0 CHECK (documentos_em_falta >= 0),
    -- Nulo se correu bem. Um código, nunca a saída do pg_dump, que pode trazer dados.
    erro                 text        CHECK (erro ~ '^[A-Z_]{1,40}$'),
    CHECK (pasta IS NOT NULL OR erro IS NOT NULL)
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON copia EXECUTE FUNCTION recusar_alteracao();

-- O destino das cópias mostrou que o registo local está atrasado. Guarda-se: a pen pode desaparecer antes de se decidir, e o
-- registo local não volta a servir de prova por isso.
ALTER TABLE restauro ADD desmentido_em timestamptz;

CREATE OR REPLACE FUNCTION decidir_restauro_uma_vez() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.decidido_em IS NOT NULL THEN RAISE EXCEPTION 'Um restauro nasce por decidir';
        END IF;
    ELSIF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Um restauro não se apaga';
    ELSIF OLD.decidido_em IS NOT NULL
        OR (NEW.id, NEW.motivo, NEW.detectado_em, NEW.copia_de) IS DISTINCT FROM (OLD.id, OLD.motivo, OLD.detectado_em, OLD.copia_de)
        OR (OLD.desmentido_em IS NOT NULL AND NEW.desmentido_em IS DISTINCT FROM OLD.desmentido_em)
        OR (NEW.decidido_em IS NULL AND (OLD.desmentido_em IS NOT NULL OR NEW.desmentido_em IS NULL))
    THEN RAISE EXCEPTION 'Um restauro decide-se uma só vez';
    END IF;
    RETURN NEW;
END $$;
