-- Núcleo: se as séries desta base são de ensaio, com «ENS-» antes do prefixo. Fixa-se com a primeira série e nunca muda.
CREATE TABLE natureza (
    unica  boolean PRIMARY KEY DEFAULT true CHECK (unica),
    ensaio boolean NOT NULL
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON natureza EXECUTE FUNCTION recusar_alteracao();
-- As que já numeraram fizeram-no sem a marca.
INSERT INTO natureza (ensaio) SELECT false WHERE EXISTS (SELECT FROM serie_documento);

-- Faturação: um papel também não pode ter a forma de um número de ensaio. Os que já lá estão ficam (NOT VALID): uma factura não se muda, e
-- verificá-los impedia a base de se actualizar.
ALTER TABLE fatura
    DROP CONSTRAINT contingencia,
    ADD CONSTRAINT contingencia CHECK (serie IS NOT NULL OR (tipo = 'FATURA' AND recebido_na_emissao = 0
        AND numero ~ '^[0-9A-Z][0-9A-Z ./-]{0,29}$' AND numero ~ '[0-9]'
        AND numero !~ '^(ENS-)?(FAT|FR)(-[0-9A-Z]{4})?/[0-9]{4}/[0-9]+$')) NOT VALID;
