-- RASCUNHO. Núcleo: dívidas a fornecedores e pagamentos. Sem número de migração: dá-o o coordenador.
-- Aplica-se antes de compras.sql. Não há coluna de estado: aberta, paga em parte, paga, vencida e cancelada calculam-se.

ALTER TABLE serie_documento DROP CONSTRAINT serie_documento_tipo_check;
ALTER TABLE serie_documento ADD CONSTRAINT serie_documento_tipo_check CHECK (tipo IN ('FATURA', 'FATURA_RECIBO', 'NOTA_CREDITO', 'NOTA_DEBITO',
    'VENDA', 'SESSAO_CAIXA', 'CONTAGEM_STOCK', 'REQUISICAO_COMPRA', 'COTACAO_RFQ', 'PEDIDO_COMPRA', 'CONTA_PAGAR', 'PAGAMENTO'));

CREATE TABLE conta_pagar (
    id               uuid           PRIMARY KEY, -- escolhido pelo Posto; numa recepção, pelo servidor
    serie            uuid           NOT NULL REFERENCES serie_documento,
    sequencia        integer        NOT NULL CHECK (sequencia >= 1),
    numero           text           NOT NULL UNIQUE, -- CP/2027/000001
    fornecedor       uuid           NOT NULL REFERENCES fornecedor,
    fornecedor_nome  text           NOT NULL, -- os do dia do registo
    fornecedor_nuit  text           NOT NULL,
    descricao        text           NOT NULL,
    valor            numeric(18,2)  NOT NULL CHECK (valor > 0),
    base             numeric(18,2)  CHECK (base >= 0), -- o que se debitou em conta_debito; por taxa, em conta_pagar_iva
    iva              numeric(18,2)  CHECK (iva >= 0),  -- o que se debitou em 44311
    conta_debito     text           NOT NULL REFERENCES conta_pgc,
    data_emissao     timestamptz(3) NOT NULL, -- numa recepção, a data dela
    data_vencimento  timestamptz(3) NOT NULL,
    -- O documento do fornecedor. Numa recepção fica vazio: a guia não é a factura.
    tipo_aquisicao   text           CHECK (tipo_aquisicao IN ('INVENTARIOS', 'ATIVOS', 'OUTROS_BENS_SERVICOS')), -- para onde o IVA há-de passar: 44321, 44322, 44323
    documento_numero text           CHECK (documento_numero = upper(btrim(documento_numero)) AND documento_numero <> ''),
    documento_data   timestamptz(3),
    -- De onde nasceu, sem chave estrangeira: é de outro módulo. Vazia numa conta lançada à mão.
    origem_tipo      text           CHECK (origem_tipo IN ('RecebimentoCompra')),
    origem_id        uuid,
    observacoes      text,
    lancamento       uuid           NOT NULL UNIQUE REFERENCES lancamento,
    criada_por       uuid           NOT NULL,
    criada_em        timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    UNIQUE (origem_tipo, origem_id),
    CHECK ((origem_tipo IS NULL) = (origem_id IS NULL)),
    CHECK (data_vencimento >= data_emissao),
    CHECK ((base IS NULL) = (iva IS NULL)),
    CHECK (base + iva = valor),
    CHECK ((documento_numero IS NULL) = (documento_data IS NULL)),
    CHECK (tipo_aquisicao IS NULL OR documento_numero IS NOT NULL)
);
CREATE INDEX conta_pagar_fornecedor ON conta_pagar (fornecedor);
CREATE INDEX conta_pagar_vencimento ON conta_pagar (data_vencimento, id);
CREATE INDEX conta_pagar_por_documento ON conta_pagar (fornecedor, documento_numero);

-- A base e o IVA de cada taxa, como vieram na factura ou na recepção. Só informa: o lançamento não depende disto.
CREATE TABLE conta_pagar_iva (
    conta uuid          NOT NULL REFERENCES conta_pagar,
    taxa  numeric(9,6)  NOT NULL CHECK (taxa >= 0 AND taxa < 1),
    base  numeric(18,2) NOT NULL CHECK (base >= 0),
    iva   numeric(18,2) NOT NULL CHECK (iva >= 0),
    PRIMARY KEY (conta, taxa),
    CHECK (base + iva > 0)
);

CREATE TABLE conta_pagar_cancelamento (
    conta        uuid        PRIMARY KEY REFERENCES conta_pagar,
    motivo       text        NOT NULL,
    lancamento   uuid        NOT NULL UNIQUE REFERENCES lancamento,
    autor        uuid        NOT NULL,
    cancelada_em timestamptz NOT NULL
);

-- O documento de uma dívida que nasceu sem ele, a registar uma só vez. Ninguém o escreve nesta entrega (dúvida 2, aceite):
-- fica aqui o lugar, e o lançamento que passa o IVA de 44311 para 4432x.
CREATE TABLE conta_pagar_documento (
    conta          uuid           PRIMARY KEY REFERENCES conta_pagar,
    tipo_aquisicao text           NOT NULL CHECK (tipo_aquisicao IN ('INVENTARIOS', 'ATIVOS', 'OUTROS_BENS_SERVICOS')),
    numero         text           NOT NULL CHECK (numero = upper(btrim(numero)) AND numero <> ''),
    data           timestamptz(3) NOT NULL,
    lancamento     uuid           NOT NULL UNIQUE REFERENCES lancamento,
    autor          uuid           NOT NULL,
    registado_em   timestamptz    NOT NULL
);

CREATE TABLE pagamento_fornecedor (
    id             uuid           PRIMARY KEY, -- escolhido pelo Posto
    serie          uuid           NOT NULL REFERENCES serie_documento,
    sequencia      integer        NOT NULL CHECK (sequencia >= 1),
    numero         text           NOT NULL UNIQUE, -- PAG/2027/000001
    conta          uuid           NOT NULL REFERENCES conta_pagar,
    valor          numeric(18,2)  NOT NULL CHECK (valor > 0),
    pago_em        timestamptz(3) NOT NULL,
    meio           text           NOT NULL CHECK (meio IN ('DINHEIRO', 'TRANSFERENCIA', 'CHEQUE', 'MPESA', 'EMOLA')),
    conta_bancaria uuid           REFERENCES conta_bancaria,
    sessao_caixa   uuid,          -- sem chave estrangeira: é de outro módulo
    referencia     text,
    observacoes    text,
    lancamento     uuid           NOT NULL UNIQUE REFERENCES lancamento,
    autor          uuid           NOT NULL,
    registado_em   timestamptz    NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK ((meio = 'DINHEIRO') = (sessao_caixa IS NOT NULL)),
    CHECK ((meio = 'DINHEIRO') = (conta_bancaria IS NULL))
);
CREATE INDEX pagamento_fornecedor_conta ON pagamento_fornecedor (conta);

-- Última barreira: nunca se paga mais do que se deve, nem uma conta cancelada, nem se cancela uma paga.
-- Quem chama já trancou a linha da conta; a tranca daqui protege de quem escreva por fora.
CREATE FUNCTION exigir_divida_em_aberto() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    devido numeric;
BEGIN
    SELECT valor INTO devido FROM conta_pagar WHERE id = NEW.conta FOR NO KEY UPDATE;
    IF TG_TABLE_NAME = 'pagamento_fornecedor' AND EXISTS (SELECT FROM conta_pagar_cancelamento WHERE conta = NEW.conta)
    THEN RAISE EXCEPTION 'Uma conta cancelada não se paga';
    END IF;
    IF TG_TABLE_NAME = 'conta_pagar_cancelamento' AND EXISTS (SELECT FROM pagamento_fornecedor WHERE conta = NEW.conta)
    THEN RAISE EXCEPTION 'Uma conta com pagamentos não se cancela';
    END IF;
    IF (SELECT coalesce(sum(valor), 0) FROM pagamento_fornecedor WHERE conta = NEW.conta) > devido
    THEN RAISE EXCEPTION 'Pagou-se mais do que se devia';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER em_aberto AFTER INSERT ON pagamento_fornecedor FOR EACH ROW EXECUTE FUNCTION exigir_divida_em_aberto();
CREATE TRIGGER em_aberto AFTER INSERT ON conta_pagar_cancelamento FOR EACH ROW EXECUTE FUNCTION exigir_divida_em_aberto();

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['conta_pagar', 'conta_pagar_iva', 'conta_pagar_cancelamento', 'conta_pagar_documento', 'pagamento_fornecedor']
    LOOP EXECUTE format('CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON %I EXECUTE FUNCTION recusar_alteracao()', t);
    END LOOP;
END $$;
