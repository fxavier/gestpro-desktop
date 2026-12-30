-- Tabelas do módulo Inventário. O saldo é a soma dos movimentos, guardada para se poder trancar.

CREATE TABLE armazem (
    id        uuid        PRIMARY KEY,
    codigo    text        NOT NULL UNIQUE,
    nome      text        NOT NULL,
    endereco  text,
    activo    boolean     NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL
);

CREATE TABLE saldo_stock (
    produto uuid          NOT NULL REFERENCES produto,
    armazem uuid          NOT NULL REFERENCES armazem,
    saldo   numeric(18,4) NOT NULL DEFAULT 0 CHECK (saldo >= 0),
    PRIMARY KEY (produto, armazem)
);

-- Só acréscimos: um movimento corrige-se com outro.
CREATE TABLE movimento_stock (
    id             uuid          PRIMARY KEY,
    pedido         uuid          NOT NULL, -- escolhido pelo Posto numa entrada, saída ou transferência; nos outros, o documento
    produto        uuid          NOT NULL REFERENCES produto,
    armazem        uuid          NOT NULL REFERENCES armazem,
    tipo           text          NOT NULL CHECK (tipo IN ('ENTRADA', 'SAIDA', 'TRANSFERENCIA_ENTRADA', 'TRANSFERENCIA_SAIDA')),
    quantidade     numeric(18,4) NOT NULL CHECK (quantidade > 0),
    documento_tipo text          NOT NULL CHECK (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario', 'StockInicial', 'Perda', 'Manual')),
    documento_id   uuid,         -- sem chave estrangeira: a venda é de outro módulo
    motivo         text,
    custo_unitario numeric(18,6) CHECK (custo_unitario >= 0), -- só do stock inicial; nada o lê ainda, e depois não se recupera
    criado_por     uuid          NOT NULL,
    criado_em      timestamptz   NOT NULL,
    CHECK ((documento_id IS NOT NULL) = (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario'))),
    CHECK (custo_unitario IS NULL OR documento_tipo = 'StockInicial'),
    CHECK (tipo NOT LIKE 'TRANSFERENCIA%' OR documento_tipo = 'Manual')
);
CREATE INDEX movimento_stock_pedido ON movimento_stock (pedido);
CREATE INDEX movimento_stock_produto ON movimento_stock (produto, criado_em);
CREATE INDEX movimento_stock_data ON movimento_stock (criado_em DESC, id);
CREATE INDEX movimento_stock_documento ON movimento_stock (documento_id);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON movimento_stock EXECUTE FUNCTION recusar_alteracao();

CREATE TABLE contagem_stock (
    id                  uuid        PRIMARY KEY,
    numero              text        NOT NULL UNIQUE, -- CTG/2026/000001
    armazem             uuid        NOT NULL REFERENCES armazem,
    categoria           uuid        REFERENCES categoria_produto,
    cega                boolean     NOT NULL,
    estado              text        NOT NULL CHECK (estado IN ('EM_CONTAGEM', 'RECONCILIADA', 'CONCLUIDA', 'CANCELADA')),
    observacoes         text,
    motivo_cancelamento text,
    aberta_por          uuid        NOT NULL,
    aberta_em           timestamptz NOT NULL,
    reconciliada_por    uuid, -- foi quem aprovou as diferenças grandes, se as havia
    reconciliada_em     timestamptz,
    terminada_em        timestamptz,
    CHECK ((estado = 'CANCELADA') = (motivo_cancelamento IS NOT NULL)),
    CHECK ((estado IN ('RECONCILIADA', 'CONCLUIDA')) = (reconciliada_em IS NOT NULL)),
    CHECK ((reconciliada_em IS NULL) = (reconciliada_por IS NULL)),
    CHECK ((estado IN ('CONCLUIDA', 'CANCELADA')) = (terminada_em IS NOT NULL))
);
CREATE UNIQUE INDEX uma_contagem_aberta ON contagem_stock (armazem) WHERE estado = 'EM_CONTAGEM';

CREATE TABLE contagem_stock_item (
    contagem      uuid          NOT NULL REFERENCES contagem_stock,
    produto       uuid          NOT NULL REFERENCES produto,
    saldo_sistema numeric(18,4) NOT NULL, -- o da abertura e, ao contar, o desse momento
    contada       numeric(18,4) CHECK (contada >= 0),
    estado        text          NOT NULL CHECK (estado IN ('PENDENTE', 'CONTADO', 'JUSTIFICADO', 'AJUSTADO')),
    justificacao  text,
    movimento     uuid          REFERENCES movimento_stock,
    ultimo_pedido uuid,         -- o da última contagem deste item: repetido, não volta a fixar o saldo
    PRIMARY KEY (contagem, produto),
    CHECK ((estado = 'PENDENTE') = (contada IS NULL)),
    CHECK ((estado = 'AJUSTADO') = (movimento IS NOT NULL)),
    CHECK (estado <> 'JUSTIFICADO' OR justificacao IS NOT NULL)
);
