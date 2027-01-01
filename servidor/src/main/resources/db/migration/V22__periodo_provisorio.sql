-- O Período provisório (ADR 0002): a Licença da Instalação anterior, num computador novo. Uma vez por Instalação anterior e Revisão.
-- O fim e a situação calculam-se sempre: não há aqui coluna para eles.
CREATE TABLE periodo_provisorio (
    instalacao_anterior text        NOT NULL,
    revisao             integer     NOT NULL CHECK (revisao > 0),
    iniciado_em         timestamptz NOT NULL, -- o maior entre o relógio e o último instante visto
    iniciado_por        uuid        NOT NULL,
    PRIMARY KEY (instalacao_anterior, revisao)
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON periodo_provisorio EXECUTE FUNCTION recusar_alteracao();
