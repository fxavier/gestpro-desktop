# RUN: fase-2-primeira-versao
graph: feature   size: L   started: 2026-12-30
request: Fase 2, primeira versão: Núcleo, Faturação, Inventário, Caixa, POS, periféricos e ficheiro mensal da AT. Critério de saída: venda completa com vários postos de sistemas diferentes; restauro sem números repetidos.
aprovação: «faz o merge do PR 29 quando o CI ficar verde. E continua a fazer as outras fases usando subagentes em paralelo», 2026-12-30. Valem as regras de `docs/prompts/01-fase-0-fundacao.md`. `main` só com pedido.

## Nodes
| id | node | branch | blocked-by | status |
| --- | --- | --- | --- | --- |
| M | instalador de macOS (fim da fase 1) | fase-1/instalador-macos | — | em curso |
| E1 | regras: inventário | — | — | fechado |
| E2 | regras: caixa e POS | — | — | fechado |
| E3 | regras: pagamentos, notas, importação e o resto da faturação | — | — | fechado |
| E4 | desenho: Postos, PIN, cópias, periféricos | — | — | em curso |
| P | referência de paridade: inventário, caixa e POS | fase-2/paridade | E1 E2 | em curso |
| N1a | contratos de inventário e caixa (V9 a V11) | fase-2/integracao | E1 E2 | fechado |
| N1b | contratos de faturação e POS | fase-2/integracao | E3 | em curso |
| N1c | contratos de Postos, PIN, cópias e periféricos | fase-2/integracao | E4 | por fazer |
| I | inventário, categorias e produto | fase-2/inventario | N1a | em curso |
| C | caixa e terminais | fase-2/caixa | N1a | em curso |

## Registo
- 2026-12-30: o utilizador aceitou as recomendações para caixa e POS («aceito as tuas recomendações para o caixa e POS. E depois implementa a fase 2»): Q-1 a Q-11 de `regras/caixa-e-pos.md`. Q-1: o caixa é do terminal, com um responsável que o abre e fecha, e cada operador vende nele com a sua sessão POS.
- As dúvidas do inventário (`regras/inventario.md`, secção 10) ainda não têm resposta do utilizador.
- Pressupostos até resposta do utilizador, tirados das recomendações: inventário 1 a 10 (sem custo das vendas; custo do stock inicial guardado; 4 casas; `controla_stock`; só armazéns; contagem corrigida; justificar exige contagem e aprovação; sem encomendas; armazém por Terminal POS; OPERADOR cria produtos) e faturação Q-1 a Q-11.
- N1a, prova local: servidor 349 testes (348 na corrida completa, com uma expectativa errada corrigida e reconfirmada à parte), cliente 186, sem falhas. O `x-por-construir` do OpenAPI marca o que cada pista ainda deve; não pode restar nenhum no fecho.
