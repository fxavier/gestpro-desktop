-- Pacotes de taxas (docs/contratos/taxas-v1.md): cada taxa tem uma categoria, e o produto guarda a categoria em vez da taxa.

ALTER TABLE taxa_iva ADD categoria text;
UPDATE taxa_iva SET categoria = CASE taxa WHEN 0 THEN 'ISENTA' WHEN 0.05 THEN 'REDUZIDA' WHEN 0.16 THEN 'NORMAL' END;
ALTER TABLE taxa_iva
    ALTER categoria SET NOT NULL,
    ADD CONSTRAINT taxa_iva_categoria_check CHECK (categoria IN ('NORMAL', 'REDUZIDA', 'ISENTA')),
    ADD CONSTRAINT taxa_iva_isenta_check CHECK ((categoria = 'ISENTA') = (taxa = 0)),
    -- Duas categorias podem ter a mesma taxa desde o mesmo dia.
    DROP CONSTRAINT taxa_iva_pkey,
    ADD PRIMARY KEY (categoria, vigente_desde),
    -- Uma só taxa por categoria em cada dia. Uma restrição para cada uma: juntar «categoria WITH =» ao período, tal como
    -- o WITHOUT OVERLAPS do PostgreSQL 18, exigia a extensão btree_gist.
    ADD CONSTRAINT taxa_iva_normal_sem_sobreposicao EXCLUDE USING gist (daterange(vigente_desde, vigente_ate, '[]') WITH &&) WHERE (categoria = 'NORMAL'),
    ADD CONSTRAINT taxa_iva_reduzida_sem_sobreposicao EXCLUDE USING gist (daterange(vigente_desde, vigente_ate, '[]') WITH &&) WHERE (categoria = 'REDUZIDA'),
    ADD CONSTRAINT taxa_iva_isenta_sem_sobreposicao EXCLUDE USING gist (daterange(vigente_desde, vigente_ate, '[]') WITH &&) WHERE (categoria = 'ISENTA');

-- Só acréscimos. O último é o que está em uso; sem nenhum, valem as taxas das migrações, que contam como pacote 0.
CREATE TABLE pacote_taxas (
    numero       integer     PRIMARY KEY CHECK (numero >= 1),
    emitido_em   timestamptz NOT NULL,
    ficheiro     text        NOT NULL, -- o JWS inteiro, com o IRPS e o INSS por interpretar
    aplicado_por uuid        NOT NULL,
    aplicado_em  timestamptz NOT NULL
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON pacote_taxas EXECUTE FUNCTION recusar_alteracao();

-- Uma taxa que não esteja na tabela não tem categoria: a migração pára no NOT NULL, em vez de adivinhar.
ALTER TABLE produto ADD categoria_iva text;
UPDATE produto SET categoria_iva = (SELECT t.categoria FROM taxa_iva t WHERE t.taxa = produto.taxa_iva);
ALTER TABLE produto
    ALTER categoria_iva SET NOT NULL,
    ADD CONSTRAINT produto_categoria_iva_check CHECK (categoria_iva IN ('NORMAL', 'REDUZIDA', 'ISENTA')),
    DROP taxa_iva;
