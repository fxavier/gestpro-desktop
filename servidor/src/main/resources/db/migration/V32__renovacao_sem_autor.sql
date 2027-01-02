-- Núcleo: a renovação automática importa a Licença e as taxas sem ninguém a pedir. Autor nulo quer dizer o próprio Servidor, e só aí:
-- no resto, a base continua a exigir quem foi.
ALTER TABLE pacote_taxas ALTER aplicado_por DROP NOT NULL;
ALTER TABLE registo_auditoria
    ALTER autor DROP NOT NULL,
    ADD CONSTRAINT registo_auditoria_autor_check CHECK (autor IS NOT NULL OR (operacao = 'IMPORTAR' AND entidade IN ('licenca_revisao', 'pacote_taxas')));
