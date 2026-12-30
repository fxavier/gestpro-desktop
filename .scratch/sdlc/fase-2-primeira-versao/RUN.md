# RUN: fase-2-primeira-versao
graph: feature   size: L   started: 2026-12-30
request: Fase 2, primeira versão: Núcleo, Faturação, Inventário, Caixa, POS, periféricos e ficheiro mensal da AT. Critério de saída: venda completa com vários postos de sistemas diferentes; restauro sem números repetidos.
aprovação: «faz o merge do PR 29 quando o CI ficar verde. E continua a fazer as outras fases usando subagentes em paralelo», 2026-12-30. Valem as regras de `docs/prompts/01-fase-0-fundacao.md`. `main` só com pedido.

## Nodes
| id | node | branch | blocked-by | status |
| --- | --- | --- | --- | --- |
| M | instalador de macOS (fim da fase 1) | fase-1/instalador-macos | — | em curso |
| E1 | regras: inventário | — | — | em curso |
| E2 | regras: caixa e POS | — | — | em curso |
| E3 | regras: pagamentos, notas, importação e o resto da faturação | — | — | em curso |
| N1 | contratos, migrações e referências de paridade | fase-2/integracao | E1 E2 E3 | por fazer |

## Registo
