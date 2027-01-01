-- Tabelas do módulo Caixa. O caixa é do Terminal POS e tem um responsável, que o abre e fecha.

CREATE TABLE terminal_pos (
    id        uuid        PRIMARY KEY,
    codigo    text        NOT NULL UNIQUE,
    nome      text        NOT NULL,
    activo    boolean     NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL
);

CREATE TABLE sessao_caixa (
    id                  uuid          PRIMARY KEY, -- escolhido pelo Posto: repetir o pedido não abre dois
    numero              text          NOT NULL UNIQUE, -- CXS/2026/000001
    terminal            uuid          NOT NULL REFERENCES terminal_pos,
    responsavel         uuid          NOT NULL,
    estado              text          NOT NULL CHECK (estado IN ('ABERTA', 'FECHADA', 'CANCELADA')),
    fundo_inicial       numeric(18,2) NOT NULL CHECK (fundo_inicial >= 0),
    aberta_em           timestamptz   NOT NULL,
    terminada_em        timestamptz,
    terminada_por       uuid, -- quem fechou ou cancelou, que pode não ser o responsável
    -- Fotografia do fecho. Enquanto está aberta, os totais somam-se dos movimentos.
    contado             numeric(18,2) CHECK (contado >= 0),
    total_entradas      numeric(18,2),
    total_saidas        numeric(18,2),
    diferenca           numeric(18,2),
    observacoes         text,
    motivo_cancelamento text,
    CHECK ((estado = 'ABERTA') = (terminada_em IS NULL)),
    CHECK ((terminada_em IS NULL) = (terminada_por IS NULL)),
    CHECK ((estado = 'CANCELADA') = (motivo_cancelamento IS NOT NULL)),
    CHECK (CASE WHEN estado = 'FECHADA' THEN num_nulls(contado, total_entradas, total_saidas, diferenca) = 0
                ELSE num_nonnulls(contado, total_entradas, total_saidas, diferenca) = 0 END),
    CHECK (diferenca = contado - (fundo_inicial + total_entradas - total_saidas))
);
CREATE UNIQUE INDEX um_caixa_aberto ON sessao_caixa (terminal) WHERE estado = 'ABERTA';

-- Um caixa terminado não volta a abrir nem muda.
CREATE FUNCTION caixa_terminado_nao_muda() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN RAISE EXCEPTION 'Um caixa não se apaga';
    END IF;
    IF OLD.estado <> 'ABERTA' OR (NEW.id, NEW.numero, NEW.terminal, NEW.responsavel, NEW.fundo_inicial, NEW.aberta_em)
        IS DISTINCT FROM (OLD.id, OLD.numero, OLD.terminal, OLD.responsavel, OLD.fundo_inicial, OLD.aberta_em)
    THEN RAISE EXCEPTION 'Um caixa terminado não muda';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER terminado_nao_muda BEFORE UPDATE OR DELETE ON sessao_caixa FOR EACH ROW EXECUTE FUNCTION caixa_terminado_nao_muda();
CREATE TRIGGER nao_se_esvazia BEFORE TRUNCATE ON sessao_caixa EXECUTE FUNCTION caixa_terminado_nao_muda();

-- Só acréscimos. O valor é sempre positivo: o sentido vem do tipo.
CREATE TABLE movimento_caixa (
    id             uuid          PRIMARY KEY, -- numa sangria ou reforço, escolhido pelo Posto
    sessao         uuid          NOT NULL REFERENCES sessao_caixa,
    tipo           text          NOT NULL CHECK (tipo IN ('ABERTURA', 'VENDA', 'RECEBIMENTO', 'REFORCO', 'SANGRIA', 'DEVOLUCAO', 'PAGAMENTO', 'FECHAMENTO')),
    valor          numeric(18,2) NOT NULL CHECK (valor > 0 OR (valor = 0 AND tipo IN ('ABERTURA', 'FECHAMENTO'))),
    descricao      text          NOT NULL,
    documento_tipo text,
    documento_id   uuid,
    criado_por     uuid          NOT NULL,
    criado_em      timestamptz   NOT NULL,
    CHECK ((documento_tipo IS NULL) = (documento_id IS NULL))
);
CREATE INDEX movimento_caixa_sessao ON movimento_caixa (sessao, criado_em);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON movimento_caixa EXECUTE FUNCTION recusar_alteracao();

-- Nem por baixo do serviço cai dinheiro num caixa terminado. A tranca faz esperar por um fecho que esteja a meio.
CREATE FUNCTION exigir_caixa_aberto() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM FROM sessao_caixa WHERE id = NEW.sessao AND estado = 'ABERTA' FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Um caixa terminado não aceita movimentos';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER so_com_caixa_aberto BEFORE INSERT ON movimento_caixa FOR EACH ROW EXECUTE FUNCTION exigir_caixa_aberto();

-- O gespro não gere terminais, por isso não tem esta permissão.
INSERT INTO permissao (codigo, descricao) VALUES ('caixa:configurar', 'Criar e alterar Terminais POS');
INSERT INTO papel_permissao (papel, permissao) VALUES ('ADMIN', 'caixa:configurar'), ('GESTOR', 'caixa:configurar');
