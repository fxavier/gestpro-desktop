-- RASCUNHO. Tabelas do módulo Compras. Sem número de migração. Aplica-se depois de nucleo-dividas.sql e inventario-recepcao.sql.
-- Um utilizador refere-se pelo id, sem chave estrangeira: é da Identidade. O nome de quem pede, decide e recebe fica gravado.

CREATE TABLE circuito_aprovacao (
    id        uuid        PRIMARY KEY,
    tipo      text        NOT NULL CHECK (tipo IN ('REQUISICAO_COMPRA', 'PEDIDO_COMPRA')),
    nome      text        NOT NULL UNIQUE,
    activo    boolean     NOT NULL,
    criado_em timestamptz NOT NULL
);
CREATE UNIQUE INDEX um_circuito_activo ON circuito_aprovacao (tipo) WHERE activo;

CREATE TABLE circuito_nivel (
    circuito uuid          NOT NULL REFERENCES circuito_aprovacao,
    nivel    integer       NOT NULL CHECK (nivel >= 1),
    nome     text          NOT NULL,
    minimo   numeric(18,2) NOT NULL CHECK (minimo >= 0),
    maximo   numeric(18,2) NOT NULL,
    quorum   text          NOT NULL CHECK (quorum IN ('QUALQUER_UM', 'TODOS', 'MAIORIA')),
    PRIMARY KEY (circuito, nivel),
    CHECK (maximo > minimo)
);
CREATE TABLE circuito_aprovador (
    circuito   uuid    NOT NULL,
    nivel      integer NOT NULL,
    utilizador uuid    NOT NULL,
    PRIMARY KEY (circuito, nivel, utilizador),
    FOREIGN KEY (circuito, nivel) REFERENCES circuito_nivel ON DELETE CASCADE
);

CREATE TABLE requisicao_compra (
    id               uuid           PRIMARY KEY, -- escolhido pelo Posto
    serie            uuid           NOT NULL REFERENCES serie_documento,
    sequencia        integer        NOT NULL CHECK (sequencia >= 1),
    numero           text           NOT NULL UNIQUE, -- REQ/2027/000001
    data             timestamptz(3) NOT NULL,
    solicitante      uuid           NOT NULL,
    solicitante_nome text           NOT NULL,
    departamento     text           NOT NULL,
    prioridade       text           NOT NULL CHECK (prioridade IN ('BAIXA', 'MEDIA', 'ALTA', 'URGENTE')),
    justificacao     text           NOT NULL CHECK (length(justificacao) >= 10),
    entrega_desejada date,
    observacoes      text,
    total            numeric(18,2)  NOT NULL CHECK (total >= 0), -- estimativa, sem IVA: a soma das linhas
    estado           text           NOT NULL CHECK (estado IN ('RASCUNHO', 'EM_APROVACAO', 'APROVADA', 'REJEITADA', 'CANCELADA', 'CONVERTIDA')),
    motivo_fim       text,          -- da rejeição ou do cancelamento
    criada_em        timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK ((estado IN ('REJEITADA', 'CANCELADA')) = (motivo_fim IS NOT NULL))
);
CREATE INDEX requisicao_compra_data ON requisicao_compra (criada_em DESC, id);
CREATE TABLE requisicao_compra_linha (
    requisicao      uuid          NOT NULL REFERENCES requisicao_compra,
    ordem           integer       NOT NULL CHECK (ordem >= 1),
    produto         uuid          REFERENCES produto,
    descricao       text          NOT NULL,
    unidade_medida  text          NOT NULL,
    quantidade      numeric(18,4) NOT NULL CHECK (quantidade > 0),
    preco_estimado  numeric(18,2) NOT NULL CHECK (preco_estimado >= 0),
    subtotal        numeric(18,2) NOT NULL,
    observacoes     text,
    PRIMARY KEY (requisicao, ordem)
);

CREATE TABLE cotacao_compra (
    id          uuid           PRIMARY KEY,
    serie       uuid           NOT NULL REFERENCES serie_documento,
    sequencia   integer        NOT NULL CHECK (sequencia >= 1),
    numero      text           NOT NULL UNIQUE, -- RFQ/2027/000001
    data        timestamptz(3) NOT NULL,
    requisicao  uuid           REFERENCES requisicao_compra,
    valida_ate  date           NOT NULL, -- o último dia, de Maputo, em que se responde e adjudica. «Vencida» calcula-se
    estado      text           NOT NULL CHECK (estado IN ('RASCUNHO', 'ENVIADA', 'RESPONDIDA', 'ADJUDICADA', 'CANCELADA')),
    vencedor    uuid,
    observacoes text,
    motivo_fim  text,
    criada_por  uuid           NOT NULL,
    criada_em   timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK ((estado = 'ADJUDICADA') = (vencedor IS NOT NULL)),
    CHECK ((estado = 'CANCELADA') = (motivo_fim IS NOT NULL))
);
CREATE INDEX cotacao_compra_requisicao ON cotacao_compra (requisicao);
CREATE TABLE cotacao_compra_linha (
    cotacao        uuid          NOT NULL REFERENCES cotacao_compra,
    ordem          integer       NOT NULL CHECK (ordem >= 1),
    produto        uuid          REFERENCES produto,
    descricao      text          NOT NULL,
    unidade_medida text          NOT NULL,
    quantidade     numeric(18,4) NOT NULL CHECK (quantidade > 0),
    especificacoes text,
    PRIMARY KEY (cotacao, ordem)
);
-- O convite e, quando chega, o cabeçalho da resposta.
CREATE TABLE cotacao_compra_fornecedor (
    cotacao             uuid          NOT NULL REFERENCES cotacao_compra,
    fornecedor          uuid          NOT NULL REFERENCES fornecedor,
    respondida_em       timestamptz,
    total               numeric(18,2) CHECK (total >= 0), -- 0,001 × 4,00 dá 0,00
    prazo_entrega_dias  integer       CHECK (prazo_entrega_dias > 0),
    condicoes_pagamento text,
    observacoes         text,
    PRIMARY KEY (cotacao, fornecedor),
    CHECK (num_nulls(respondida_em, total, prazo_entrega_dias) IN (0, 3))
);
ALTER TABLE cotacao_compra ADD FOREIGN KEY (id, vencedor) REFERENCES cotacao_compra_fornecedor (cotacao, fornecedor);
CREATE TABLE cotacao_compra_resposta (
    cotacao            uuid          NOT NULL,
    fornecedor         uuid          NOT NULL,
    ordem              integer       NOT NULL,
    preco_unitario     numeric(18,2) NOT NULL CHECK (preco_unitario > 0),
    subtotal           numeric(18,2) NOT NULL,
    prazo_entrega_dias integer       NOT NULL CHECK (prazo_entrega_dias > 0),
    marca              text,
    observacoes        text,
    PRIMARY KEY (cotacao, fornecedor, ordem),
    FOREIGN KEY (cotacao, fornecedor) REFERENCES cotacao_compra_fornecedor,
    FOREIGN KEY (cotacao, ordem) REFERENCES cotacao_compra_linha
);

CREATE TABLE pedido_compra (
    id                  uuid           PRIMARY KEY,
    serie               uuid           NOT NULL REFERENCES serie_documento,
    sequencia           integer        NOT NULL CHECK (sequencia >= 1),
    numero              text           NOT NULL UNIQUE, -- PC/2027/000001
    data                timestamptz(3) NOT NULL,
    fornecedor          uuid           NOT NULL REFERENCES fornecedor,
    -- Só a conversão os põe, sempre aos dois. Cada requisição e cada cotação dão um só pedido, mesmo que ele se cancele.
    requisicao          uuid           UNIQUE REFERENCES requisicao_compra,
    cotacao             uuid           UNIQUE REFERENCES cotacao_compra,
    subtotal            numeric(18,2)  NOT NULL,
    desconto            numeric(18,2)  NOT NULL CHECK (desconto BETWEEN 0 AND subtotal),
    iva                 numeric(18,2)  NOT NULL CHECK (iva >= 0),
    -- Arredonda-se de uma vez, como no gespro: pode diferir um cêntimo de subtotal − desconto + iva (G-17).
    total               numeric(18,2)  NOT NULL CHECK (abs(total - (subtotal - desconto + iva)) <= 0.01),
    condicoes_pagamento text           NOT NULL, -- só texto: o vencimento sai dos dias de pagamento do fornecedor
    prazo_entrega_dias  integer        NOT NULL CHECK (prazo_entrega_dias > 0),
    entrega_prevista    date           NOT NULL,
    endereco_entrega    text           NOT NULL,
    observacoes         text,
    estado              text           NOT NULL CHECK (estado IN ('RASCUNHO', 'ENVIADO', 'CONFIRMADO', 'EM_TRANSITO', 'RECEBIDO_PARCIAL', 'RECEBIDO_TOTAL', 'FECHADO_EM_FALTA', 'CANCELADO')),
    motivo_fim          text,          -- do cancelamento, da rejeição ou do fecho em falta
    criado_por          uuid           NOT NULL,
    criado_em           timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK ((requisicao IS NULL) = (cotacao IS NULL)),
    CHECK ((estado IN ('FECHADO_EM_FALTA', 'CANCELADO')) = (motivo_fim IS NOT NULL))
);
CREATE INDEX pedido_compra_data ON pedido_compra (criado_em DESC, id);
CREATE INDEX pedido_compra_fornecedor ON pedido_compra (fornecedor);
CREATE TABLE pedido_compra_linha (
    pedido         uuid          NOT NULL REFERENCES pedido_compra,
    ordem          integer       NOT NULL CHECK (ordem >= 1),
    produto        uuid          REFERENCES produto,
    descricao      text          NOT NULL,
    unidade_medida text          NOT NULL,
    quantidade     numeric(18,4) NOT NULL CHECK (quantidade > 0),
    preco_unitario numeric(18,2) NOT NULL CHECK (preco_unitario > 0),
    desconto       numeric(18,2) NOT NULL CHECK (desconto >= 0), -- valor da linha inteira
    taxa_iva       numeric(9,6)  NOT NULL CHECK (taxa_iva >= 0 AND taxa_iva < 1),
    total          numeric(18,2) NOT NULL, -- com IVA
    observacoes    text,
    PRIMARY KEY (pedido, ordem),
    CHECK (desconto <= quantidade * preco_unitario)
);

-- Fotografia do circuito no momento de submeter ou enviar: mudar ou desactivar o circuito não mexe no que já corre.
-- O nível corrente é o primeiro, por ordem, sem quórum. Só nesse se decide.
CREATE TABLE aprovacao_nivel (
    id         uuid    PRIMARY KEY,
    requisicao uuid    REFERENCES requisicao_compra,
    pedido     uuid    REFERENCES pedido_compra,
    nivel      integer NOT NULL,
    nome       text    NOT NULL,
    quorum     text    NOT NULL CHECK (quorum IN ('QUALQUER_UM', 'TODOS', 'MAIORIA')),
    CHECK (num_nonnulls(requisicao, pedido) = 1),
    UNIQUE (requisicao, nivel),
    UNIQUE (pedido, nivel)
);
CREATE TABLE aprovacao_aprovador (
    nivel           uuid NOT NULL REFERENCES aprovacao_nivel,
    utilizador      uuid NOT NULL,
    utilizador_nome text NOT NULL,
    PRIMARY KEY (nivel, utilizador)
);
CREATE TABLE aprovacao_decisao (
    nivel       uuid        NOT NULL,
    utilizador  uuid        NOT NULL,
    aprovada    boolean     NOT NULL,
    observacoes text,
    decidida_em timestamptz NOT NULL,
    PRIMARY KEY (nivel, utilizador),
    FOREIGN KEY (nivel, utilizador) REFERENCES aprovacao_aprovador,
    CHECK (aprovada OR observacoes IS NOT NULL)
);

CREATE TABLE recepcao_compra (
    id               uuid           PRIMARY KEY, -- escolhido pelo Posto: repetir o pedido não recebe duas vezes
    pedido           uuid           NOT NULL REFERENCES pedido_compra,
    data             timestamptz(3) NOT NULL, -- a da mercadoria: é a da dívida, do lançamento e do período
    armazem          uuid           REFERENCES armazem, -- como veio no pedido; só é obrigatório se algo do que se aceitou controlar stock
    guia             text,          -- número da guia de remessa; não é a factura
    observacoes      text,
    responsavel      uuid           NOT NULL,
    responsavel_nome text           NOT NULL,
    registada_em     timestamptz    NOT NULL -- o stock entra neste instante
);
CREATE INDEX recepcao_compra_pedido ON recepcao_compra (pedido, registada_em);
CREATE INDEX recepcao_compra_data ON recepcao_compra (data);
CREATE TABLE recepcao_compra_linha (
    recepcao        uuid          NOT NULL REFERENCES recepcao_compra,
    ordem           integer       NOT NULL CHECK (ordem >= 1),
    pedido          uuid          NOT NULL,
    pedido_ordem    integer       NOT NULL,
    recebida        numeric(18,4) NOT NULL CHECK (recebida > 0),
    aceite          numeric(18,4) NOT NULL CHECK (aceite >= 0),
    rejeitada       numeric(18,4) NOT NULL CHECK (rejeitada >= 0),
    motivo_rejeicao text,
    observacoes     text,
    PRIMARY KEY (recepcao, ordem),
    FOREIGN KEY (pedido, pedido_ordem) REFERENCES pedido_compra_linha,
    CHECK (aceite + rejeitada = recebida)
);
CREATE INDEX recepcao_compra_linha_pedido ON recepcao_compra_linha (pedido, pedido_ordem);

-- Última barreira: nunca se aceita mais do que se pediu, e a linha é do pedido da recepção.
CREATE FUNCTION exigir_recepcao_dentro_do_pedido() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM FROM pedido_compra WHERE id = NEW.pedido FOR NO KEY UPDATE;
    IF NOT EXISTS (SELECT FROM recepcao_compra WHERE id = NEW.recepcao AND pedido = NEW.pedido)
        OR (SELECT sum(aceite) FROM recepcao_compra_linha WHERE pedido = NEW.pedido AND pedido_ordem = NEW.pedido_ordem)
            > (SELECT quantidade FROM pedido_compra_linha WHERE pedido = NEW.pedido AND ordem = NEW.pedido_ordem)
    THEN RAISE EXCEPTION 'A recepção não cabe no pedido';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER dentro_do_pedido AFTER INSERT ON recepcao_compra_linha FOR EACH ROW EXECUTE FUNCTION exigir_recepcao_dentro_do_pedido();

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['requisicao_compra_linha', 'cotacao_compra_linha', 'pedido_compra_linha', 'aprovacao_nivel', 'aprovacao_aprovador',
        'aprovacao_decisao', 'recepcao_compra', 'recepcao_compra_linha']
    LOOP EXECUTE format('CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON %I EXECUTE FUNCTION recusar_alteracao()', t);
    END LOOP;
END $$;
