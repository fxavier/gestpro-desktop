-- Núcleo: o que o Registo externo de séries precisa na base. O ficheiro series/registo.json vive fora dela, na pasta de dados.

ALTER TABLE serie_documento
    ADD ultimo_hash          text, -- do último documento; vazio nas séries sem cadeia (VENDA, SESSAO_CAIXA, CONTAGEM_STOCK)
    ADD ultimo_hash_completo text, -- o segundo hash (V13)
    ADD encerrada_em         timestamptz,
    ADD encerrada_por        uuid,
    ADD CHECK ((ultimo_hash IS NULL) = (ultimo_hash_completo IS NULL)),
    ADD CHECK ((encerrada_em IS NULL) = (encerrada_por IS NULL)),
    DROP CONSTRAINT serie_documento_tipo_ano_key;
CREATE UNIQUE INDEX serie_aberta ON serie_documento (tipo, ano) WHERE encerrada_em IS NULL;

-- Bases que já têm documentos: a cadeia continua do último de cada série. Se ele faltar, fica vazio e a emissão recusa, como até aqui.
UPDATE serie_documento s SET ultimo_hash = d.hash, ultimo_hash_completo = d.hash_completo
FROM (SELECT serie, sequencia, hash, hash_completo FROM fatura
      UNION ALL SELECT serie, sequencia, hash, hash_completo FROM nota_credito
      UNION ALL SELECT serie, sequencia, hash, hash_completo FROM nota_debito) d
WHERE d.serie = s.id AND d.sequencia = s.proximo_numero - 1;

CREATE OR REPLACE FUNCTION so_avancar_serie() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Uma série não se apaga';
    END IF;
    IF OLD.encerrada_em IS NOT NULL THEN RAISE EXCEPTION 'Uma série encerrada não numera nem reabre';
    END IF;
    IF NEW.proximo_numero < OLD.proximo_numero OR (OLD.ultima_data IS NOT NULL AND NEW.ultima_data IS DISTINCT FROM greatest(NEW.ultima_data, OLD.ultima_data))
        OR (NEW.id, NEW.tipo, NEW.prefixo, NEW.ano) IS DISTINCT FROM (OLD.id, OLD.tipo, OLD.prefixo, OLD.ano)
    THEN RAISE EXCEPTION 'Uma série só avança';
    END IF;
    IF NEW.proximo_numero = OLD.proximo_numero AND OLD.ultimo_hash IS NOT NULL
        AND (NEW.ultimo_hash, NEW.ultimo_hash_completo) IS DISTINCT FROM (OLD.ultimo_hash, OLD.ultimo_hash_completo)
    THEN RAISE EXCEPTION 'O hash do último documento de uma série não muda';
    END IF;
    RETURN NEW;
END $$;

-- Números que saíram e que um restauro perdeu. Só acréscimos.
CREATE TABLE serie_lacuna (
    serie         uuid        NOT NULL REFERENCES serie_documento,
    desde         integer     NOT NULL CHECK (desde >= 1),
    ate           integer     NOT NULL,
    -- Os do último perdido: sem eles não se confere o documento seguinte, que se encadeou neles.
    hash          text,
    hash_completo text,
    decidida_por  uuid        NOT NULL,
    decidida_em   timestamptz NOT NULL,
    PRIMARY KEY (serie, desde),
    CHECK (ate >= desde),
    CHECK ((hash IS NULL) = (hash_completo IS NULL))
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON serie_lacuna EXECUTE FUNCTION recusar_alteracao();

-- Cada vez que a base e o registo deixaram de bater certo. Enquanto houver um por decidir, nada se numera.
CREATE TABLE restauro (
    id           uuid        PRIMARY KEY,
    motivo       text        NOT NULL CHECK (motivo IN ('REPOSICAO', 'BASE_ATRASADA', 'REGISTO_EM_FALTA', 'REGISTO_DIVERGENTE')),
    detectado_em timestamptz NOT NULL,
    copia_de     timestamptz CHECK (copia_de IS NULL OR motivo = 'REPOSICAO'),
    decisao      text        CHECK (decisao IN ('CONTINUAR', 'ENCERRAR')),
    decidido_por uuid,
    decidido_em  timestamptz,
    CHECK (num_nulls(decisao, decidido_por, decidido_em) IN (0, 3))
);
CREATE UNIQUE INDEX um_restauro_por_decidir ON restauro ((true)) WHERE decidido_em IS NULL;

CREATE FUNCTION decidir_restauro_uma_vez() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.decidido_em IS NOT NULL THEN RAISE EXCEPTION 'Um restauro nasce por decidir';
        END IF;
    ELSIF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Um restauro não se apaga';
    ELSIF OLD.decidido_em IS NOT NULL OR NEW.decidido_em IS NULL
        OR (NEW.id, NEW.motivo, NEW.detectado_em, NEW.copia_de) IS DISTINCT FROM (OLD.id, OLD.motivo, OLD.detectado_em, OLD.copia_de)
    THEN RAISE EXCEPTION 'Um restauro decide-se uma só vez';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER uma_decisao BEFORE INSERT OR UPDATE OR DELETE ON restauro FOR EACH ROW EXECUTE FUNCTION decidir_restauro_uma_vez();
CREATE TRIGGER nao_se_esvazia BEFORE TRUNCATE ON restauro EXECUTE FUNCTION decidir_restauro_uma_vez();

-- As histórias desta base. Vale a última, e o ficheiro tem de dizer a mesma: o registo de outra história não prova nada.
-- Haver uma diz também que o registo já existiu: se faltar, não se volta a criar a partir da base.
CREATE TABLE registo_externo (
    ordem       bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY, -- e não a data: o relógio pode estar errado
    historia    uuid        NOT NULL UNIQUE,
    iniciada_em timestamptz NOT NULL
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON registo_externo EXECUTE FUNCTION recusar_alteracao();
