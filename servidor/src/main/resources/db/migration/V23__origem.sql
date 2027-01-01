-- De que pacote nasceu esta Instalação: de teste, ou normal. Está na base para ir também nas cópias, e nunca muda.
CREATE TABLE origem (
    unica boolean PRIMARY KEY DEFAULT true CHECK (unica),
    teste boolean NOT NULL
);
CREATE TRIGGER so_acrescimos BEFORE UPDATE OR DELETE OR TRUNCATE ON origem EXECUTE FUNCTION recusar_alteracao();
-- As que já existem são normais. Numa base nova, quem a cria é que o escreve (nucleo.Origem).
INSERT INTO origem (teste) SELECT false WHERE EXISTS (SELECT FROM utilizador);
