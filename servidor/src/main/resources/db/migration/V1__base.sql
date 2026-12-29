-- Uma Instalação serve uma só empresa: a tabela tem no máximo uma linha.
CREATE TABLE instalacao (
    unica      boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    criada_em  timestamptz NOT NULL DEFAULT now()
);
