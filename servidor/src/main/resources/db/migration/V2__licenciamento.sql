-- O estado de cada módulo e a situação da licença calculam-se sempre: não há aqui coluna para eles.

-- Revisões aplicadas, só por acréscimo e por Instalação: com outra chave, a contagem recomeça. A maior impede voltar a uma anterior, mesmo que o
-- ficheiro da licença seja apagado.
CREATE TABLE licenca_revisao (
    instalacao   text        NOT NULL,
    revisao      integer     NOT NULL CHECK (revisao > 0),
    licenca_id   uuid        NOT NULL,
    sha256       bytea       NOT NULL CHECK (octet_length(sha256) = 32), -- do JWS completo
    aplicada_em  timestamptz NOT NULL,
    PRIMARY KEY (instalacao, revisao)
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON licenca_revisao EXECUTE FUNCTION recusar_alteracao();

-- Último instante visto pela Instalação, para detectar um relógio recuado.
CREATE TABLE relogio (
    unica           boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    ultimo_instante timestamptz NOT NULL
);

-- Cada ficheiro de desbloqueio serve uma só vez.
CREATE TABLE desbloqueio_aplicado (
    id          uuid        PRIMARY KEY,
    aplicado_em timestamptz NOT NULL
);

-- Ausência de linha = ligado. Só um administrador escreve aqui.
CREATE TABLE modulo_desligado (
    modulo        text        PRIMARY KEY,
    desligado_em  timestamptz NOT NULL,
    desligado_por uuid        NOT NULL
);
