-- Identidade: as folhas salariais e os recibos de todos não se mostram a quem só opera ou só consulta. Diferença declarada em docs/contratos/paridade.md.
DELETE FROM papel_permissao WHERE permissao = 'rh:payroll:read' AND papel IN ('OPERADOR', 'LEITURA');
