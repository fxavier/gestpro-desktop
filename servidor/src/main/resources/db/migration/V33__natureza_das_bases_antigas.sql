-- Núcleo: as bases que abriram séries ou registaram papéis antes de haver séries de ensaio são normais. A V26 olhou só às séries.
INSERT INTO natureza (ensaio) SELECT false
WHERE NOT EXISTS (SELECT FROM natureza) AND (EXISTS (SELECT FROM serie_documento) OR EXISTS (SELECT FROM fatura));
