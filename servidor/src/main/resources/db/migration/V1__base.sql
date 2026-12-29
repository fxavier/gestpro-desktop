-- Para as tabelas que só crescem.
CREATE FUNCTION recusar_alteracao() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A tabela % só aceita acréscimos', TG_TABLE_NAME;
END $$;
