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
| N2 | contratos e migrações | fase-1/integracao | N1 | fechado | 2 |
| A | cadastros | fase-1/cadastros (PR #22) | N2 | fechado | 2 |
| B | séries (feita com os contratos) | fase-1/integracao | N2 | fechado | 1 |
| C | contabilidade | fase-1/contabilidade (PR #23) | N2 | fechado | 2 |
| D | interface | fase-1/interface (PR #24) | N2 | fechado | 2 |
| N3 | emissão | fase-1/emissao (PR #25) | A B C | fechado | 2 |
| N4 | PDF (na pista da emissão) | fase-1/emissao | N3 | fechado | 2 |
| N5 | paridade e fecho | fase-1/integracao | D N4 | fechado | 3 |

## Gates
| gate | node | verdict | evidence | decided by |
| --- | --- | --- | --- | --- |
| G1 G2 G3 | — | PASS | «Sim aprovo», 2026-12-30 | utilizador |
| G4 | N1 | PASS local | duas corridas com o mesmo resultado; com um cêntimo alterado na referência, `gerar.sh` sai com erro e mostra a linha | máquina |
| G5 | N1 N2 B | REQUEST-CHANGES | 29fe001: nove achados (PDF sem caminho até à janela, limite do corpo, PDF estragável por dois pedidos, último número em falta por detectar, linhas acrescentáveis, repetição simultânea, valores que rebentam, passos sem paridade, teste frágil) | revisor de contexto limpo |
| G4 | N1 N2 B | PASS local | corrigidos os nove; servidor 275 testes, cliente 94, nativo 24 | máquina |
| G5 | A | REQUEST-CHANGES, corrigido | resposta ao alterar cliente, provas da falta do titular e do fim de vigência (c58def7) | revisor de contexto limpo |
| G5 | C | PASS | datas do balancete deixam de aceitar fuso (14345a2) | revisor de contexto limpo |
| G5 | D | REQUEST-CHANGES, corrigido | onze achados, um grave: confirmava-se um total e emitia-se outro (79e1a95) | revisor de contexto limpo |
| G5 | N3 N4 | REQUEST-CHANGES, corrigido | dez achados (fcc2547); o segundo hash dos campos que o gespro deixa de fora é decisão do utilizador | revisor de contexto limpo |
| G4 | N3 N4 D | PASS local | fcc2547: servidor 344 testes (1 saltado, só do Windows), cliente 186, ponta a ponta pela API, jOOQ sem diferenças | máquina |
| G6 | conjunto | REQUEST-CHANGES, corrigido | sete achados em c4df137: recuar a série calava a verificação; lançamento repetido por detectar; 500 quando falta a fatura anterior; documentos e provas incompletos | revisor de contexto limpo |
| G4 | conjunto | FAIL no CI de c4df137 | https://github.com/fxavier/gestpro-desktop/actions/runs/52728096299: oito trabalhos verdes, servidor em macOS Intel vermelho por tempo esgotado nos PDF pesados | máquina |
| G6 | conjunto | PASS | APPROVE de a2fba7e, com três pontos baixos, corrigidos no commit seguinte: falhas da verificação limitadas a 1000, emissão com a série recuada recusada, teste do isolamento | revisor de contexto limpo |
| G6 | CI de c62aa2c | PASS | https://github.com/fxavier/gestpro-desktop/actions/runs/52732405329: servidor e cliente em Windows, Ubuntu, macOS Apple Silicon e macOS Intel, e janela real em Ubuntu | GitHub Actions |
| G7 | — | PASS | continuar com a opção A; PR #26 integrado em `main` (75a6bbf) | utilizador |

## Métricas
- Decorrido: 1 h 46 min, das 09:01 às 10:47 UTC de 2026-12-30. Nenhum nó esgotou o orçamento de iterações.
- Portado: cerca de 2 000 a 2 100 linhas de TypeScript. Escrito: 2 181 de Java, 733 de SQL (504 são o plano de contas), 2 201 de testes Java, 1 792 de código do cliente, 924 de testes do cliente e 217 de Rust.

## Registo
- 2026-12-30: o `pnpm-lock.yaml` do commit `4362766` repete quatro blocos de `@radix-ui` e o pnpm recusa-o. A bancada tira só as repetições, na cópia descartável.
- 2026-12-30: a primeira versão da bancada dependia do mês em que corria: em Dezembro, o `bootstrapSeriesDocumento` acrescenta a série do ano seguinte, e a emissão em 2028 passava. Corrigida. Na referência, um ano sem série é recusado com `SERIE_NAO_ENCONTRADA`.
- 2026-12-30: fora do plano, a dizer ao utilizador no G7: o fecho de períodos fica para depois (coluna de estado sem escritor) e o contacto do cliente é opcional.
- 2026-12-30: por confirmar pelo utilizador: IVA a 16% com vigência desde 2023-01-01. Data futura por engano prende a série até esse dia, como no gespro.
- 2026-12-30: CI de 87e68f4, https://github.com/fxavier/gestpro-desktop/actions/runs/52725226538: Windows, Ubuntu e janela real verdes; os macOS não chegaram a correr, porque a execução foi cancelada ao ser ultrapassada.
- 2026-12-30: 92% do tempo de um PDF era a procura de ligaduras do PDFBox, que não se usam. Desligada: de 2,6 s para 0,12 s num PDF de 200 linhas cheias.
- 2026-12-30: excepção à regra «nenhuma coluna lida sem quem a escreva»: `taxa_iva.vigente_ate` só a escreverá uma migração ou o pacote assinado de taxas. O `TaxasDeIvaTest` faz com `UPDATE` e `INSERT` o que essa migração fará. A confirmar pelo utilizador no G7.
- 2026-12-30, decisões do G7: segundo hash para os campos que o do gespro não cobre, no início da fase 2; aceite a excepção de `taxa_iva.vigente_ate` até haver pacote assinado; as menções do PDF validam-se antes do piloto, por quem ainda não se indicou; além de 0% e 16%, há IVA reduzido de 5%.
- 2026-12-30: os 5% vêm do artigo 17.º-A do Código do IVA (Lei n.º 22/2022), desde 2023-01-01, segundo fontes secundárias. Por conferir no Boletim da República: que continuam em vigor depois da Lei n.º 10/2025 e que não dão direito a dedução.
