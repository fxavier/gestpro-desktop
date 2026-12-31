-- Facturas passadas em papel numa paragem, com o número e a data do papel. PROVISÓRIO até à resposta à questão C7 (docs/contratos/servidor.md).

-- Sem série: é o que as distingue. Não gastam números nossos nem entram no Registo externo. A sequência é a da cadeia de hashes delas.
ALTER TABLE fatura
    ALTER serie DROP NOT NULL,
    ADD CONSTRAINT contingencia CHECK (serie IS NOT NULL OR (tipo = 'FATURA' AND recebido_na_emissao = 0
        AND numero ~ '^[0-9A-Z][0-9A-Z ./-]{0,29}$' AND numero ~ '[0-9]'
        -- Um número com a forma dos nossos tomava o lugar a uma factura que ainda não saiu.
        AND numero !~ '^(FAT|FR)(-[0-9A-Z]{4})?/[0-9]{4}/[0-9]+$'));
CREATE UNIQUE INDEX fatura_contingencia ON fatura (sequencia) WHERE serie IS NULL;

INSERT INTO permissao (codigo, descricao) VALUES ('faturacao:contingencia:registar', 'Registar facturas passadas em papel numa paragem');
INSERT INTO papel_permissao (papel, permissao) VALUES
    ('ADMIN', 'faturacao:contingencia:registar'),
    ('GESTOR', 'faturacao:contingencia:registar'),
    ('FINANCEIRO', 'faturacao:contingencia:registar');
