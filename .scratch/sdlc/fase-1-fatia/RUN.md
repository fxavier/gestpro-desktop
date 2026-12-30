# RUN: fase-1-fatia
graph: feature   size: L   started: 2026-12-30
request: Uma fatura a crédito com paridade total. Regras: `docs/prompts/03-fase-1-fatia-vertical.md`, com as de `01-fase-0-fundacao.md`.
aprovação: o utilizador aprovou o plano e as cinco decisões em 2026-12-30, e autorizou commit, push, PR e merge das pistas para `fase-1/integracao`. `main` não se toca.

## Decisões aprovadas
1. O NUIT do emitente vem da licença e não se edita. A morada e o resto são do administrador; sem eles não se emite.
2. IVA a 0% e 16% por migração, numa tabela com vigência.
3. Conta de vendas 711 para tudo, gravada em cada linha.
4. Auditoria e histórico do cliente ficam para a fase 2.
5. PDF com Apache PDFBox; compara-se o conteúdo, não os bytes. Se o PDF falhar, a fatura mantém-se.

## Nodes
| id | node | branch | blocked-by | status | iter |
| --- | --- | --- | --- | --- | --- |
| N1 | bancada de paridade | fase-1/integracao | — | fechado | 2 |
| N2 | contratos e migrações | fase-1/integracao | N1 | em curso | 1 |
| A | cadastros | fase-1/cadastros | N2 | por começar | 0 |
| B | séries | fase-1/series | N2 | por começar | 0 |
| C | contabilidade | fase-1/contabilidade | N2 | por começar | 0 |
| D | interface | fase-1/interface | N2 | por começar | 0 |
| N3 | emissão | fase-1/emissao | A B C | por começar | 0 |
| N4 | PDF | fase-1/pdf | N3 | por começar | 0 |
| N5 | paridade e fecho | fase-1/fecho | D N4 | por começar | 0 |

## Gates
| gate | node | verdict | evidence | decided by |
| --- | --- | --- | --- | --- |
| G1 G2 G3 | — | PASS | «Sim aprovo», 2026-12-30 | utilizador |
| G4 | N1 | PASS local | duas corridas com o mesmo resultado; com um cêntimo alterado na referência, `gerar.sh` sai com erro e mostra a linha | máquina |

## Registo
- 2026-12-30: o `pnpm-lock.yaml` do commit `4362766` repete quatro blocos de `@radix-ui` e o pnpm recusa-o. A bancada tira só as repetições, na cópia descartável.
- 2026-12-30: a primeira versão da bancada dependia do mês em que corria: em Dezembro, o `bootstrapSeriesDocumento` acrescenta a série do ano seguinte, e a emissão em 2028 passava. Corrigida. Na referência, um ano sem série é recusado com `SERIE_NAO_ENCONTRADA`.
