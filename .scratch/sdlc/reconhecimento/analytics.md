# ANALYTICS: regras do gespro (commit 4362766)

Referências (relativas a `apps/erp/src`): `as` = server/services/plataforma/analytics.service.ts · `ai` = analytics.interface.ts · `rs` = relatorios.service.ts · `es` = export.service.ts · `pg` = app/(dashboard)/analytics/page.tsx · `db` = app/dashboard/page.tsx · `mod` = lib/modulos.ts. Testes: `TA` = plataforma/__tests__/analytics.service.test.ts (com mocks) · `I397` = test/integration/analytics-caixa-cp-397-398.test.ts.
Destino: **P** portar · **D** diferença esperada (vai para paridade.md com teste) · **N** não portar. Java em c103b99. Escrito só por leitura; nada foi executado.

## 0. Âmbito e tamanho

- `as` 517, `ai` 239, `rs` 146, `es` 128 linhas; `pg` 381; exportação integral 347; `server/analytics/plausible.ts` 244 (+217 de teste).
- **É do Analytics:** a rota `/analytics` e os `kpi*Impl` que ela usa.
- **Não é:** `/dashboard` (Núcleo, `mod`:68-70; existe sem Analytics licenciado, ADR-0051:216) · `contagensOnboarding` (`as`:508-517, Núcleo, N) · `rs` (os relatórios de produção e de clientes vivem em `/producao/relatorios` e `/clientes/relatorios`: são desses módulos) · `es` (datasets de clientes e de ordens de produção: idem) · exportação integral (Termos §5, Núcleo/plataforma) · `plausible.ts` (medição do site de marketing, ADR-0008: N).
- O Java tem só `analytics/package-info.java` (dependências permitidas: `contratos` e `nucleo`). Não há operações, ecrãs nem consultas de agregação publicadas.

### 0.1 Os «43 pontos» da análise
**Confirmado:** `as` tem 34 leituras Prisma, 33 fora de `prisma.user` (que é da plataforma), e `rs` tem 10: 33 + 10 = **43**. Os 33 incluem 3 do onboarding (`as`:511-513), que não é do Analytics. Não contam chamadas a contratos (`creditoUtilizadoPorCliente`, `rs`:89), nem 6 leituras de `configuracaoFiscal` em `tenant-admin`/`assinatura`. A contagem foi por padrão textual `prisma*.modelo.find|count|aggregate|groupBy`.

## 1. Indicadores (tabela principal)

M = módulo dono. «Java» = existe hoje uma consulta que o Analytics possa chamar (interface pública em `contratos`/`nucleo`).

| # | Indicador | Fórmula exacta (`as`) | Lê (M) | O módulo dono teria de publicar | Java |
|---|---|---|---|---|---|
| 1 | Vendas do mês | Σ `Venda.total` (com IVA), `status≠CANCELADA`, `dataVenda≥som` (:59-67) | Venda (VENDAS_POS) | vendas do período: base, IVA, total, líquidas de NC (FATURACAO) | Não. Só o HTTP `/faturacao/documentos-do-mes`, por documento |
| 2 | Homólogo | o mesmo no mês inteiro de há um ano (:28-32, :68-75) | idem | idem, outro período | Não |
| 3 | Variação % | `(mês−ano)/ano×100`; **0 se ano=0** (:97) | derivado | — | — |
| 4 | Nº de vendas | `count` de #1 (:66) | Venda | contagem de documentos | Não |
| 5 | Ticket médio | `total/qty` ou `0.00` (:104) | derivado | — | — |
| 6 | Clientes activos 90 d | `clienteId` distintos, `≠CANCELADA`, `dataVenda≥agora−90×24h` (:78-87) | Venda | clientes com documento no período | Não |
| 7 | Comissões a pagar | Σ `valorComissao` PENDENTE+APROVADA, sem período (:88-91) | Comissao (VENDAS_POS) | saldo de comissões | Não há comissões no Java |
| 8 | Valor em stock | Σ `saldo×precoCompra` actual, todos os produtos (:121-129) | SaldoStock (INVENTARIO), Produto (NÚCLEO) | valorização de stock | Não. `produto` **não tem `preco_compra`** (V5:39-48) |
| 9 | Abaixo do mínimo | nº de **linhas de saldo** com `saldo<stockMinimo` (:131-133) | idem | alertas (contagem) | Há `Produtos.stockMinimos()`; a regra está em `ConsultasDeStock.alertas` (:62-71), **privada** e HTTP `/stock/alertas` |
| 10 | «Rotatividade 30 d» | `nº movimentos SAIDA+TRANSFERENCIA_SAIDA / nº produtos activos ×100` (:143-157) | MovimentoStock, Produto | — | Não |
| 11 | Sem movimento 90 d | `max(0, activos − produtos distintos com movimento)` (:137-152) | idem | produtos sem movimento desde X | Não |
| 12 | Compras do mês | Σ `PedidoCompra.valorTotal`, `≠CANCELADO`, `createdAt≥som` (:177-184) | COMPRAS | total encomendado/recebido | Módulo vazio |
| 13 | Pedidos pendentes | `count` RASCUNHO+ENVIADO (:185-190) | COMPRAS | pedidos em andamento | Módulo vazio |
| 14 | Contas a pagar vencidas | Σ `valorRestante`, em dívida, `dataVencimento<` início do dia de Maputo (:191-200) | ContaPagar (**NÚCLEO**) | vencido a pagar | Não há contas a pagar no Java |
| 15 | «Aging médio» | média de `max(0, agora−vencimento)` em dias sobre **todas** as contas em dívida, arredondada (:208-216) | idem | idade das contas | Não há |
| 16 | Saldo de caixa | Σ por sessão ABERTA de `fundo+entradas−saídas` (:237-256; lib/caixa-movimentos `totaisSessaoCaixa`) | CAIXA | saldo esperado das sessões abertas | Não (`Caixas` só dá a situação de uma sessão) |
| 17 | «Receita do mês» | Σ movimentos de caixa VENDA+RECEBIMENTO+**REFORCO** (:264-271) | CAIXA | entradas/saídas de caixa por tipo | Não |
| 18 | «Despesa do mês» | Σ SANGRIA+DEVOLUCAO+PAGAMENTO (:273-280) | CAIXA | idem | Não |
| 19 | «Resultado líquido» | #17−#18 (:295) | derivado | — | — |
| 20 | Reconciliação `x/y` | movimentos bancários reconciliados / todos, **desde sempre** (:282-285) | TESOURARIA | rácio do período | Módulo vazio |
| 21 | Colaboradores activos | `status=ACTIVO` (:318) | RH | resumo de RH | Módulo vazio |
| 22 | Ausências hoje | `RegistoAssiduidade` tipo AUSENCIA no dia (:319-321) | RH | idem | idem |
| 23 | Férias pendentes | `SolicitacaoFerias` PENDENTE (:322) | RH | idem | idem |
| 24 | Projectos em curso | `status=EM_ANDAMENTO` (:323) | PROJETOS | resumo de projectos | Módulo vazio |
| 25 | Horas do mês | Σ `duracaoHoras`, `data≥som`, qualquer estado (:324-327) | PROJETOS | horas aprovadas do período | idem |
| 26 | Tickets abertos | ABERTO, EM_PROGRESSO, AGUARDANDO_CLIENTE (:358-360) | TICKETS | abertos / em atraso | Módulo vazio |
| 27 | Dentro / fora de SLA | idem com `slaDataLimiteResposta ≥ / < agora` (:361-374) | TICKETS | idem | idem |
| 28 | Viaturas disponíveis / em missão / manutenção | `count` por `estado` (:375-377) | TRANSPORTE | viaturas por estado | Módulo vazio |
| 29 | Actividades hoje | `Atividade` PLANEADA/EM_CURSO com início previsto hoje (:378-384) | TRANSPORTE | actividades do dia | idem |
| R1 | Relatório de clientes | total, activos, dívida (facturas em aberto − NC EMITIDA, faturacao.service.ts:944-969), limite, categorias, top 5 (`rs`:88-126) | NÚCLEO + FATURACAO | dívida por cliente | `DividaDeClientes` só responde sim/não; há `/clientes/{id}/conta-corrente` |
| R2 | Relatório de produção | ordens por estado, custos estimado/realizado, taxa de qualidade, progresso médio, **tudo desde sempre** (`rs`:40-78) | PRODUCAO | pertence a Produção | Módulo vazio |

## 1.1 Regras

**Datas e períodos**
- N-1 «Mês» = `new Date(ano, mês, 1)` no **fuso do processo** (`as`:24-26); «hoje» idem (:307-308, :346-347). Só as contas vencidas usam o dia de Maputo (:197). O `.env.example` não fixa `TZ` e não li o Dockerfile: em UTC (suposição), o que se faz entre as 00:00 e as 02:00 de Maputo no dia 1 cai no mês anterior. Sem teste. **D**: tudo por `mz.gestpro.nucleo.Maputo`, como `DocumentosDoMes`.
- N-2 O mês corrente não tem limite superior (`gte: som`): datas futuras contam. **D**: `[início, início do mês seguinte[`.
- N-3 «Variação» compara o mês **em curso** com o mês **inteiro** homólogo (:28-32). TA:152. **D**: comparar com os mesmos dias, ou rotular «mês completo».
- N-4 Sem base de comparação devolve 0 (:97); o `isNaN` do ecrã (`pg`:91) nunca actua. **D**: `null`, mostrado «sem base».
- N-5 90 e 30 dias são janelas de 24 h a contar do instante (`as`:34-36). **D**: dias civis de Maputo.

**Receita**
- N-6 Só conta `Venda`: POS, troca e encomenda (`venda.create` só em venda.service.ts:563, troca.service.ts:209, encomenda.service.ts:679). **As facturas emitidas na Faturação não entram em «Vendas do Mês».** Sem teste. **D**.
- N-7 Com IVA. Notas de crédito e de débito não entram. **D**: ver Q1.
- N-8 Exclui só CANCELADA. Entram RASCUNHO/PENDENTE (encomendas) e DEVOLVIDA (`as`:62). A anulação POS passa a venda a CANCELADA (venda.service.ts:1031), por isso sai; a devolução não altera a venda (devolucao.service.ts não faz `venda.update`). TA:127 (só o filtro). **D**.
- N-9 A troca cria segunda venda CONCLUIDA (troca.service.ts:209-216) e a original fica: conta em dobro pelo valor do artigo devolvido. **D** (a partir de documentos, a NC resolve).
- N-10 Quem somar facturas **mais** vendas POS conta a venda duas vezes: no Java `venda.fatura = venda.id` (V14, `CHECK (fatura = id)`). A fonte de receita são **só os documentos fiscais**; a venda serve para cortes por terminal, operador e meio. **P** como regra de desenho.

**Stock**
- N-11 Valor = `precoCompra` de catálogo, não custo médio, apesar de `ai`:64 dizer «custo médio». Não há `custoMedio` no código; a recepção de compras não escreve `precoCompra` (só o catálogo). TA:185. **D**: não mostrar valor em v1 (Q3).
- N-12 «Abaixo do mínimo» conta linhas produto×variante×armazém, ignora produto sem linha de saldo e o `stockMinimo` por omissão é 0 (lib/validations/produtos.ts:50). O Java soma por produto e trata a falta de saldo como 0 (`ConsultasDeStock`:64-67). **D**: usar a regra do Java.
- N-13 «Rotatividade» é contagem de movimentos sobre contagem de produtos, sem quantidade nem valor. **N** (Q4).
- N-14 «Sem movimento» subtrai produtos com movimento, incluindo inactivos e apagados, ao número de activos: subconta, e o `max(0,…)` esconde-o. **D**: anti-junção sobre os activos que controlam stock.

**Caixa**
- N-15 Saldo das abertas derivado dos movimentos; ABERTURA e FECHAMENTO não somam. TA:329,353,375; I397 (1450,00 e 400,25). **P**.
- N-16 «Receita/Despesa/Resultado» são fluxos **de numerário**: o reforço conta como receita, a sangria como despesa, e M-Pesa, cartão e transferência não entram (só o dinheiro vai à caixa, venda.service.ts:674-684). **D**: chamar «Entradas e saídas de caixa», separar reforços e sangrias, sem «resultado».

**Contas a pagar**
- N-17 Vencidas: dia civil de Maputo. I397 (3500,00 e 1000,00), TA:230. **P** quando houver contas a pagar.
- N-18 Aging dilui com as não vencidas (contam 0) e mede por instante. TA:212. **D**: média só das vencidas, em dias civis; melhor ainda por escalões.

**Visibilidade, permissão, cache**
- N-19 Secção visível só com o módulo-fonte ACTIVO ou LEITURA (`mod`:461-467; lib/__tests__/modulos-kpi.test.ts). Leituras de cálculo não filtram (ADR-0051:216-218). **P**.
- N-20 A porta das secções é um só módulo (`pg`:309-378): «Finanças» abre com CAIXA mas traz Tesouraria (#20); «RH» traz Projectos (#24-25); «Operações» abre com TICKETS e traz Transporte: **sem Tickets, o Transporte desaparece; sem Transporte, mostra zeros**. **D**: porta por indicador.
- N-21 A única permissão é `analytics:ver` (lib/permissoes-rotas.ts:43): quem a tem vê RH e caixa sem permissão desses módulos. **D** (Q2).
- N-22 Desligado/Indisponível: a secção some, sem aviso. Leitura: mostra os dados como em Activo. **P**, com a etiqueta «em leitura».
- N-23 `unstable_cache` de 60 s por tenant (`as`:447-497); as acções de Compras invalidam `compras:*` e não a etiqueta `compras`. **N**: num servidor local, consulta directa sem cache.
- N-24 Dinheiro em `Number` e `toFixed(2)` (`as`:38-45, 126-129, 248-253; `rs`:24-28); o ecrã volta a `parseFloat`. **D**: `BigDecimal`/`numeric` somado no SQL.
- N-25 Exportação: `/analytics` não exporta e `analytics:exportar` não é usada por nada (só prisma/seed/rbac.ts:383). O `es` corta em 5000 linhas sem avisar (`es`:17-30). Ver Q5.

## 2. Estados
Não tem estados nem tabelas. Não escreve nada.

## 3. Lançamentos
Não lança nada.

## 4. Numeração
Não numera. Nenhuma operação é M.

## 5. Permissões e ecrãs

| Permissão | ADMIN | GESTOR | FINANCEIRO | OPERADOR | LEITURA |
|---|---|---|---|---|---|
| `analytics:ver` | sim | sim | sim | sim | sim |
| `analytics:exportar` (nada a usa no gespro) | sim | sim | sim | sim | sim |

Fonte: V4__papeis_e_permissoes.sql:337, 653, 949, 1068, 1217 (já semeadas no Java). O prefixo `analytics` está em `Modulo.ANALYTICS`.

Ecrãs: **um**, `/analytics`, com 6 secções: Vendas (4 cartões e barras mês/homólogo), Stock (4), Compras (4), Finanças (4 e barras), RH (3), Operações (4 e barras). Não tem filtro de período, detalhe nem exportação.

**`/dashboard` (Núcleo, à parte):** 4 cartões principais e 3 secundários de `dashboardGeralImpl` (`as`:403-441). Defeitos: rotula «vs. mês anterior» um valor homólogo (`db`:81); basta um de Vendas, Inventário ou Compras para aparecerem os quatro cartões, incluindo Compras e caixa de módulos desligados (`db`:73-108, 176-185).

**Estado do módulo no Java.** Analytics é só CONSULTA: passa com a instalação em Leitura (`PontoUnico`:104). Nunca grava, logo não implementa `UsoDoModulo`: fora da licença fica **Indisponível**, nunca Leitura (`EstadoDosModulos`). `EstadoDeModulo` só tem `exigirActivo`, que recusa Leitura: **falta uma consulta «estado deste módulo»** em `contratos` para aplicar N-19.

## 6. Dependências
- Não escreve em ninguém. Só exige o Núcleo; todas as outras fontes são opcionais (`mod`:318-373).
- `analytics` só pode depender de `contratos` e `nucleo`. Por isso cada consulta é uma **interface em `contratos` ou `nucleo` implementada pelo módulo dono** (o padrão de `DocumentosComIva` e `StockDeProdutos`), recolhida por injecção. Os módulos estão sempre carregados; quem filtra é o estado.
- Sugestão de interfaces da v1: `IndicadoresDeVendas` (Faturação: documentos do período por dia, tipo, cliente, produto), `IndicadoresDeVendaPos` (Vendas e POS: por terminal, operador, meio), `IndicadoresDeCaixa`, `IndicadoresDeStock`, `ContasAReceber` (Faturação: saldo e vencido calculado na leitura). Nomes por decidir.
- Nenhuma interface genérica «KPI(nome) → valor»: tipos concretos, para a paridade poder verificá-los.

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| G-1 | Facturas directas fora das vendas | `as`:59-67 | receita muito subestimada | documentos fiscais (N-6) |
| G-2 | NC ignorada; devolvidas e trocas contam | `as`:62; troca.service.ts:209 | receita inflacionada | líquido de NC (N-7..9) |
| G-3 | Rascunhos/pendentes contam | `as`:62 | idem | só emitidos |
| G-4 | Mês e dia no fuso do processo | `as`:24-26, 307 | fronteira errada em 2 h | Maputo |
| G-5 | «Receita/Resultado» são numerário, com reforços e sangrias | `as`:264-280 | gestor lê lucro onde há gaveta | renomear (N-16) |
| G-6 | Valor em stock a preço de catálogo, em vírgula flutuante | `as`:121-129 | não bate com a contabilidade | sem valor em v1 |
| G-7 | «Rotatividade» não é rotatividade | `as`:143-157 vs `ai`:68 | número sem sentido | não portar |
| G-8 | Pendentes = RASCUNHO+ENVIADO; esquece CONFIRMADO, EM_TRANSITO | `as`:188 | errado face a Compras (N-12 de compras.md) | «em andamento» |
| G-9 | «Compras do mês» soma rascunhos, por data de criação; a interface diz «recebidas» | `as`:177-184; `ai`:76 | inflacionado | pedidos enviados ou recepções |
| G-10 | Horas incluem pendentes e rejeitadas | `as`:324 (J-27 de projetos.md) | inflacionado | só aprovadas |
| G-11 | SLA pelo prazo de resposta mesmo já respondido; falta AGUARDANDO_TERCEIRO | `as`:358-374 (K-23 de tickets.md) | falsos atrasos | regra do módulo |
| G-12 | Viaturas por estado que se muda à mão com viagem em curso | `as`:375-377 (G-5 de transporte.md) | contagem enganadora | Transporte corrige na origem |
| G-13 | Porta de secção por um só módulo; sem permissão por fonte | `pg`:345, 369 | fuga e secções que somem | N-20, N-21 |
| G-14 | Dashboard calcula os 6 domínios, visíveis ou não, e o stock carrega todos os saldos para memória | `as`:403-411, 121 | desperdício | agregar em SQL, só o visível |

Valores escritos à mão ou inventados: não encontrei. Sempre zero por construção: a variação sem homólogo (primeiro ano de qualquer cliente). Quase sempre zero: «abaixo do mínimo» sem mínimos configurados.

**Margem e custo.** O gespro não mostra margem. Não há custo por venda: só `precoCompra` de catálogo (`Produto.margemLucro` deriva dele, catalogo.service.ts:229-230) e o CMV periódico de `regularizacao-inventario.service.ts`. No Java há apenas `movimento_stock.custo_unitario` do stock inicial (V10:30-34). **Margem fica fora.**

## 8. O que já existe no Java e o que falta
- **Existe:** permissões e prefixo; `Maputo`; `Produtos.stockMinimos()`; documentos imutáveis com `data_emissao`, `subtotal`, `iva_total`, `total` e cancelamentos de NC/ND; `movimento_caixa`, `movimento_stock`; e consultas HTTP dos donos (`/faturacao/documentos-do-mes`, `/stock/alertas`, `/contabilidade/balancete`, `/clientes/{id}/conta-corrente`). São classes privadas: o Analytics não as chama. Podem servir o ecrã directamente, mas com as permissões do dono.
- **Falta:** todas as interfaces de agregação; a consulta de estado de módulo; `preco_compra`/custo; contas a pagar; os sete módulos vazios (Compras, Tesouraria, RH, Projectos, Tickets, Transporte, Produção).

### 8.1 O que já tem valor só com os módulos da primeira versão
1. Vendas do mês e por dia (base, IVA, total), líquidas de NC/ND, com comparação; nº de documentos, ticket médio, clientes activos.
2. Por produto, por meio de pagamento, por terminal e operador (cortes novos, o gespro não os tem: fora da paridade, decidir se entram).
3. IVA liquidado do mês.
4. Caixa: esperado das sessões abertas, entradas e saídas por tipo, diferenças de fecho.
5. Stock: abaixo do mínimo, sem movimento.
6. A receber: saldo e vencido (o CLAUDE.md já manda calcular o vencimento na leitura).

Fora da v1: valor de stock, margem, contas a pagar, compras, comissões e secções 4-6 de módulos vazios.

## 9. Proposta
**Tabelas:** nenhuma. **Operações** (todas C): `GET /analytics/vendas?de&ate` · `GET /analytics/caixa?de&ate` · `GET /analytics/stock` · `GET /analytics/a-receber` (`analytics:ver`) · `GET /analytics/exportacao?seccao` (`analytics:exportar`, CSV, se Q5). Uma operação por secção evita calcular o que não se mostra e permite a porta por estado. **Trancas:** nenhuma; ler numa transacção só de leitura com fotografia única (`REPEATABLE READ`), para o total bater com as parcelas. Índices `fatura_data` e `nota_credito_data` já existem; medir antes de criar cache.

### 9.1 Cenário de paridade (à mão): Março de 2027, IVA 16 %, preços sem IVA

| Passo | Documento | Base | IVA | Total |
|---|---|---|---|---|
| Fevereiro, 15/02 | factura 48 × 100,00 | 4 800,00 | 768,00 | 5 568,00 |
| a) emitida 28/02 23:30 UTC = **01/03** 01:30 Maputo | factura 1 × 100,00 | 100,00 | 16,00 | 116,00 |
| b) 05/03 | factura a crédito 10 × 1 000,00 | 10 000,00 | 1 600,00 | 11 600,00 |
| c) 10/03 | NC sobre b), 2 unidades | −2 000,00 | −320,00 | −2 320,00 |
| d) 12/03 | venda POS 3 × 500,00, dinheiro | 1 500,00 | 240,00 | 1 740,00 |
| e) 12/03 | venda POS 1 × 500,00, dinheiro | 500,00 | 80,00 | 580,00 |
| f) 13/03 | anulação de e) (NC) | −500,00 | −80,00 | −580,00 |
| g) 15/03 e 16/03 | nota de débito sobre b) 200,00, depois cancelada | 0,00 | 0,00 | 0,00 |

Esperado no Java (regra proposta): base **9 600,00**, IVA **1 536,00**, total **11 136,00** (confere: 9 600 × 1,16). Nº de documentos de venda não anulados por inteiro: a, b, d = **3**; ticket médio (base) **3 200,00**. Variação contra Fevereiro: **+100,00 %**. Homólogo (Março de 2026) sem dados: `null`.
Caixa, sessão aberta com fundo 1 000,00: entradas 1 740 + 580 = **2 320,00**; saídas **580,00**; esperado **2 740,00**.

O gespro com os mesmos passos (deduzido do código, não executado): «Vendas do Mês» **1 740,00** (só d: a venda e) está CANCELADA), 1 venda, ticket 1 740,00, variação `0.00`; «Receita» 2 320,00, «Despesa» 580,00, «Resultado» **1 740,00**; saldo 2 740,00. Diferença esperada em vendas: 11 136,00 − 1 740,00 = 9 396,00 com IVA. Os números de caixa têm de ser iguais; os de vendas entram em `paridade.md`.
Segundo caso (devolução parcial de d, 1 unidade): o Java desce 500,00 de base; o gespro continua em 1 740,00.
Conferência recomendada: comparar a base com o movimento das contas de proveitos no razão para os mesmos documentos (suposição: a NC debita a conta de vendas do produto; confirmar antes de fazer o teste).

## 10. Dúvidas

| # | Pergunta | Recomendação | Muda | Custo de desfazer |
|---|---|---|---|---|
| Q1 | Receita com ou sem IVA, e que data conta? | Base sem IVA como número principal, total ao lado; FT+FR+ND−NC pela data de cada documento | todos os números de vendas | baixo (só leitura) |
| Q2 | Basta `analytics:ver`? | Não: exigir também a permissão de leitura da fonte por secção (o OPERADOR tem `analytics:ver`; o resumo de caixa é deliberadamente cego, api-v1.yaml:1945) | quem vê o quê | médio: retirar visibilidade depois gera queixas |
| Q3 | Valor de stock sem custo? | Omitir até haver custo médio (decisão do Inventário/Compras); se exigido, «a preço de compra de referência» | coluna nova no Produto | o custo do passado **não se recupera** (V10:30) |
| Q4 | Rotatividade? | Não portar | um cartão | baixo |
| Q5 | Exportar? | CSV por secção, sem limite silencioso; senão retirar `analytics:exportar` do ecrã | 1 operação | baixo |
| Q6 | Nota de crédito **cancelada** num mês posterior? | Excluir sempre (o mês passado muda); alternativa: somar de volta no mês do cancelamento | histórico | baixo |
| Q7 | Anulação num mês diferente da venda? | A NC conta no seu mês | meses fechados ficam estáveis | baixo |
| Q8 | O Analytics entra como módulo a seguir à v1, só com fontes da v1? | Sim: não depende de módulos vazios; as restantes secções entram com o módulo de cada uma | ordem de trabalho | baixo |
| Q9 | Conteúdo do `/dashboard` (Núcleo) sem Analytics? | Planear à parte; não partilhar a licença | 1 ecrã | médio |

**Difícil de desfazer:** só o que é dos donos: gravar o custo nas entradas de stock antes do piloto, se algum dia se quiser margem.
**Riscos:** números que não batem com o balancete ou com o ficheiro mensal da AT destroem a confiança (definir uma só regra de receita e testá-la contra ambos); as interfaces tocam em Faturação, Caixa, Inventário e POS, em curso noutras frentes.

## 11. Estimativa relativa a Compras (= 1,0)

| Medida | Compras | Analytics (fontes v1) | Rácio |
|---|---|---|---|
| Linhas de serviço | 2 280 | ~390 no gespro (`as`:52-441), das quais ~150 tocam fontes v1 (:52-165, :237-280); mais consultas novas, ~400 ao todo (suposição) | 0,18 |
| Tabelas | ~17 | 0 | 0 |
| Operações | ~30 | 5 | 0,17 |
| Grupos de ecrãs | 7 | 1,5 | 0,2 |
| Lançamentos | vários | 0 | 0 |
| Peças novas noutros módulos | — | 5 interfaces + consulta de estado | — |

**Factor: 0,2** para a fatia v1; **0,3** somando, ao longo das fases seguintes, as consultas e secções dos outros módulos (cerca de 7 × 0,015).

## 12. Lido e suposto
- **Inteiros:** `as`, `ai`, `rs`, `es`, `pg`, layout, os gráficos `kpi-charts.tsx`, `mod`, exportacao-integral.service, a rota `/api/export/[modulo]`, a análise e arquitectura, `ConsultasDeStock`, `DocumentosDoMes`, `Modulo`, `Maputo`, `EstadoDosModulos`, `EstadoDeModulo`.
- **Em parte ou só pesquisados:** `db`, as duas páginas de relatórios, ADR-0051 (§ dos módulos, §4), venda/troca/encomenda/devolução, I397 e títulos de TA, esquema Prisma, migrações V5, V10, V11, V13, V14, V16, V4 (linhas de `analytics`), `api-v1.yaml` (caminhos e trechos), relatórios já aceites (linhas citadas).
- **Não abertos:** `wave3-integration.test.ts` e `kpis-paginas-746.test.ts` (só títulos), `plausible.ts`, o Dockerfile do gespro (o caminho que tentei não existe), os `.tsx` de gráficos de relatórios, `graficos.tsx` (visto só por junto na saída), o cliente React do Java.
- **Comandos recusados:** três comandos Bash ficaram sem avaliação do classificador do modo automático porque um hook os reescreve; não os repeti e li os ficheiros com `Read`. Um quarto, sem avaliação só por ir junto com eles, reemiti igual e correu. Ficaram por obter: contagem de linhas de `db` e gráficos, e a procura de `TZ` fora do `.env.example`.
- **Suposições:** fuso UTC do servidor (N-1); conta debitada pela NC (9.1); linhas novas em Java (§11).

## 13. Conferido pelo orquestrador
Lido no código: N-1 a N-4, N-6, N-8, N-11 a N-18, G-1 a G-9 e o rótulo errado do `/dashboard`. A contagem de 43 pontos foi repetida: 34 − 1 (`user`) + 10. Cenário do §9.1 refeito e certo. O valor do gespro é deduzido do código: falta corrê-lo na paridade.
