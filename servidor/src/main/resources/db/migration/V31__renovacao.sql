-- Licenciamento: a renovação da Licença pela internet, ligada por omissão. O que se envia e quando está em docs/contratos/renovacao-cliente.md.
CREATE TABLE renovacao (
    unica       boolean PRIMARY KEY DEFAULT true CHECK (unica),
    ligada      boolean NOT NULL,
    -- Nulo: nunca ninguém mexeu, e mudada_em é o primeiro arranque com esta função. Daí contam os dias sem contacto enquanto não houver nenhum.
    mudada_por  uuid,
    mudada_em   timestamptz NOT NULL,
    tentada_em  timestamptz,
    resultado   text CHECK (resultado IN ('RENOVADA', 'NADA_DE_NOVO', 'SEM_LIGACAO', 'RECUSADA')),
    -- A última vez que o serviço respondeu.
    contacto_em timestamptz,
    CHECK ((tentada_em IS NULL) = (resultado IS NULL))
);
INSERT INTO renovacao (ligada, mudada_em) VALUES (true, now());
