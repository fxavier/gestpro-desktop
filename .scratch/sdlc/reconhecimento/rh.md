# RH: regras do gespro (commit 4362766)

Pastas: `pp/` = services/pessoas-projetos · `C` = pp/payroll-calculo.ts · `S` = pp/payroll.service.ts · `H` = pp/rh.service.ts · `B` = pp/beneficios.service.ts · `K` = services/comercial/comissao-folha.interface.ts · `seed` = prisma/seed.
Testes (número = linha): `TC` payroll-calculo · `TS` payroll.service (pp/__tests__) · `TI26` irps-2026-710 · em test/integration: `TP` payroll-pagar-folha · `T555` folha-pagamento-concorrente-555 · `T569` folha-data-referencia-569 · `T613` folha-mes-futuro-613 · `TA` payroll-recalcular-ajustes-159 · `T590` payroll-ajuste-tranca-590 · `TB` payroll-beneficios · `TK` comissao-folha-751 · `TD` irps-dependentes-710.
Destino: **P** portar · **D** diferença esperada (vai para paridade.md com teste) · **N** não portar.
Java visto em c103b99. Não corri nada: tudo vem de leitura. Suposições marcadas «(suposição)».

## 0. Âmbito e tamanho

- `wc -l`: S 1565, C 332, payroll.interface 107, H 1289, rh.interface 293, B 513 + 121, recrutamento.service 845 + 41, ficheiro-pessoal 58 = **5164**. K (217) é de Vendas e POS. Validações: payroll 166, rh 455, beneficios 137, recrutamento 228. Ecrãs `/rh`: ~13 000 linhas de TSX.
- `comunicacao.service.ts` (100) **não é RH**: são actas de projecto. `pessoas-projetos.prisma` mistura RH, Projectos e Produção (ADR-0025, «Proposto», não aplicado).
- Catálogo (`Modulo.java`): `RH`, prefixo `rh`, depende só de NUCLEO.
- **Essencial para processar salários** (~2 600 linhas): ficha do colaborador (H 35-376), assiduidade e ausências (H 540-703), C, S, tabelas IRPS/INSS, mapas, recibo, documentos/ficheiro pessoal.
- **Acessório** (~2 500): recrutamento (886), benefícios (634), avaliações e formação (H ~705-1040), saldo de férias (H 378-538; não toca na folha). Recomendo fora da 1.ª entrega; `departamento`/`cargo` como texto ou tabelas mínimas.

## 1. Regras

### 1.1 Colaborador
- R-1 Únicos `codigo`, `nuit`, `bi`, `email`, também entre arquivados (`H:63-88`); o código é escrito à mão. test integ. colaborador-duplicados-160. **P**
- R-2 Estados: ver §2. A omissão depende da porta: formulário `ACTIVO` (validations/rh, `status.default`), serviço sem valor `PERIODO_EXPERIMENTAL` (`H:125`), admissão pelo recrutamento sempre `PERIODO_EXPERIMENTAL` (`recrutamento.service.ts:763`). Ver D-1.
- R-3 `INACTIVO` grava `dataDemissao = agora` (`H:196`) e é terminal. `dataAdmissao` e `dataDemissao` **não entram em cálculo nenhum** (`git grep` em src). **D** (D-3).
- R-4 Dados salariais: `salarioBase`, 4 subsídios, `numeroDependentes` (≥0), sem histórico nem data de efeito; a folha usa o valor actual (`S:884-899`). **D**: guardar no recibo o que se usou.
- R-5 Documentos: ficheiro tem de estar na pasta do colaborador; remover apaga o ficheiro e marca o registo, com trilho (`H:274-375`, ficheiro-pessoal). test integ. rh-documento-remover-750. **P** (pasta local + SHA-256).

### 1.2 Assiduidade, ausências, férias
- R-6 Um registo por colaborador e dia; `horasTrabalhadas = saida − entrada`, `horasExtras = max(0, horas − 8)` em vírgula flutuante, coluna `Decimal(9,6)` (`H:629-665`). O almoço é gravado e ignorado. Feriado e fim-de-semana contam como dia normal. **D** (D-2).
- R-7 Horas extra do mês = soma de `horasExtras` com `data` no mês (`S:348-385`). Valor = `arredondar2(salarioBase/208 × horas × 1,5)` (`C:202-212`); 208 e 50% estão no código (o comentário cita a Lei 23/2007, art. 90; não li a lei). TC:163. **P** com os parâmetros num só sítio.
- R-8 Ausência: dias = `ceil(fim − início) + 1`, dias de calendário (`H:546-548`). Só descontam as `APROVADA` com `dataInicio` no mês e (`FALTA` não justificada ou `LICENCA_SEM_VENCIMENTO`); todos os dias contam no mês do início (`S:364-376`). Os outros tipos não mexem no salário. Sem teste directo. **D**: repartir por mês.
- R-9 Desconto de falta = `arredondar2(salarioBase/30 × dias)` (`C:218-221`). TC:178. **P**
- R-10 Férias: período com dias escritos à mão; pedido recusa se `dias > disponíveis − usados − pendentes`; aprovar soma aos usados, com guarda de estado (`H:382-479`). Não há subsídio de férias nem efeito na folha. test integ. ferias-aprovar-156. Acessório.

### 1.3 Cálculo do recibo (por esta ordem)
- R-11 Cada provento e desconto é arredondado a 2 casas HALF_UP **antes** de somar (`C:240-249, 274-278`). TC:72,340. **P**
- R-12 `bruto` = base + alimentação + transporte + habitação + outros subsídios + horas extra + comissões + bónus + outros proventos + benefícios tributáveis (`C:251-261`). **Não há isenções**: os subsídios entram inteiros. TC:191. **P**
- R-13 `baseInss = min(bruto, teto)`; trabalhador e entidade arredondados cada um (`C:264-267`). TC:207,319. **P**
- R-14 `baseIrps = bruto`; o INSS **não** se deduz (`C:269-271`, cita art. 65-A CIRPS, Lei 11/2025). TC:191. **P**
- R-15 IRPS = 1.º escalão (por `ordem`) com `base ≤ limiteSuperior`; `arredondar2(base × taxa − parcelaAbater)`, mínimo 0 (`C:129-146`). TC:84-158. **P**
- R-16 Coluna = maior coluna carregada ≤ `numeroDependentes` (4 serve 4 ou mais); sem nenhuma, `TABELA_IRPS_EM_FALTA` (`C:166-192`). TD:262. **P**
- R-17 Outros descontos, depois dos impostos, sem reduzir bases: falta, parte do colaborador nos benefícios, linhas manuais (adiantamento, penhora, outro) (`S:447-481`). TC:218. **D** para a falta (D-4).
- R-18 `líquido = bruto − INSS − IRPS − outros`; `custo = bruto + INSS entidade` (`C:281-282`). TC:307,355. **P**
- R-19 Líquido negativo: recusado ao recalcular, ajustar e processar (`S:750-755, 1012-1021`); o lote grava-o PENDENTE. TS:515, TA:265. **P**
- R-20 Comissões: ligação `User`↔`Colaborador` pelo **e-mail** (`S:508-531`); aprovadas do mês mais as transitadas; saldo nunca negativo (`K:49, 77-85`); ao processar, tranca e recusa `COMISSOES_ALTERADAS` se mudou (`K:123-150`). Mês em UTC (`S:730, 876`). TK. **P** quando houver comissões; interface em §6.
- R-21 Benefícios: atribuições `ACTIVO` que toquem o mês, só `MENSAL`; parte da empresa entra no bruto só se `tributavel`; parte do colaborador é sempre desconto (`B:429-470`, `S:409-437`). Sem pro-rata. TB:249-336. Acessório.
- R-22 Não existem: empréstimos, prestações de adiantamento, penhoras com saldo, 13.º, subsídio de férias, rescisão/indemnização, salário proporcional (`git grep` sem resultados). «Adiantamento» é só uma linha manual.

### 1.4 Tabelas IRPS e INSS
- R-23 **Onde estão hoje:** tabelas `TabelaINSS` e `EscalaoIRPS` por tenant, com `vigenciaInicio/Fim`, semeadas por `seed/payroll.ts` e `seed/data/irps-2026.ts`. No código não há taxas de IRPS nem de INSS no motor; há 208 h, 50%, 30 dias e o limite de 8 h.
- R-24 Escolha: referência = dia 1 do mês da folha (UTC); INSS = início mais recente com `início ≤ ref ≤ fim`; IRPS = todas as colunas da vigência mais recente aplicável (`S:251-300`). Vigência a meio do mês só vale no mês seguinte. **P** (dia civil, como o `vigente_desde` do IVA).
- R-25 Nova vigência: começa no mês corrente ou futuro, depois da actual, sem folhas PROCESSADO/PAGO nesse mês ou depois; fecha a anterior (`S:786-812, 1461-1548`). Consequência: uma tabela errada do mês corrente não se corrige. **N**: no desktop chegam por pacote assinado; o administrador só consulta.
- R-26 INSS semeado: 3% + 4%, sem teto, desde 2018-01-01 (Lei 4/2007, Decreto 51/2017; cita inss.gov.mz).
- R-27 IRPS semeado: (a) 2024-01-01 a 2025-12-31, art. 54 CIRPS mensalizado: ≤3 500 10%/0; ≤14 000 15%/175; ≤42 000 20%/875; ≤126 000 25%/2 975; acima 32%/11 795; (b) desde 2026-01-01, Lei 11/2025, art. 65-A (BR n.º 248, I Série, Supl., 29-12-2025), transcrito em `docs/tabela_irps_mocambique_2026.csv`. TI26:27-45. Fonte primária **citada**; não vi o Boletim.

Tabela 2026, `imposto = fixa(coluna) + coef × (bruto − limite inferior)`; o seed grava `parcelaAbater = coef × inferior − fixa`:

| Bruto mensal | 0 dep. | 1 | 2 | 3 | 4+ | coef. |
|---|---|---|---|---|---|---|
| até 20 249,99 | – | – | – | – | – | – |
| 20 250 – 20 749,99 | 0 | – | – | – | – | 0,10 |
| 20 750 – 20 999,99 | 50 | 0 | – | – | – | 0,10 |
| 21 000 – 21 249,99 | 75 | 25 | 0 | – | – | 0,10 |
| 21 250 – 21 749,99 | 100 | 50 | 25 | 0 | – | 0,10 |
| 21 750 – 22 249,99 | 150 | 100 | 75 | 50 | 0 | 0,10 |
| 22 250 – 32 749,99 | 200 | 150 | 125 | 100 | 50 | 0,15 |
| 32 750 – 60 749,99 | 1 775 | 1 725 | 1 700 | 1 675 | 1 625 | 0,20 |
| 60 750 – 144 749,99 | 7 375 | 7 325 | 7 300 | 7 275 | 7 225 | 0,25 |
| desde 144 750 | 28 375 | 28 325 | 28 300 | 28 275 | 28 225 | 0,32 |

- R-28 **Java:** `V16__taxas.sql` só cria `taxa_iva.categoria` e `pacote_taxas` (guarda o JWS). `taxas-v1.md`: `irps` e `inss` «guardam-se sem se interpretar. Vazias nesta versão». **Não há formato nem tabelas**; faltam (dúvida 1).

### 1.5 Folha, pagamento, leitura
- R-29 Uma folha por (ano, mês); mês futuro (Maputo) recusado (`S:824-839`). Processa só `status = ACTIVO` não arquivados (`S:884`); recalcula PENDENTE e CANCELADO, salta PROCESSADO/PAGO (`S:919-941`); transacção única, prazo 60 s. T613:128-149, TS:345,396. **P**
- R-30 Linhas manuais (BONUS, ADIANTAMENTO, PENHORA, OUTRO; valor > 0) só em PENDENTE, sobrevivem ao recálculo (`S:1247-1280, 581`). TA:184-307. **P**, com remover (D-5).
- R-31 Trancas: folha `FOR UPDATE` antes de ler o estado (`S:688-695, 996, 1087, 1171`); ordem folha → comissão → diário → caixa. O cálculo do mês lê o estado **sem** tranca e depois escreve PENDENTE (`S:839-856`): ver D-14. T555:132-173, T590:127-148. **P**
- R-32 Recibo: PDF A4 gerado a pedido, também em PENDENTE, sem número, hash nem cópia guardada; lê nome, NIB e cargo actuais (`S:1364-1407`, `api/rh/payroll/[id]/recibo`). TD:295. **D**: PDF guardado ao processar, com SHA-256.
- R-33 Mapas INSS e IRPS: CSV `;` das folhas PROCESSADO/PAGO, com protecção de fórmulas (`S:1410-1458`). INSS: código, nome, NUIT, NISS, bruto, 3 valores. IRPS: código, nome, NUIT, bruto, IRPS (sem dependentes nem base). Não é formato oficial (suposição). Faltam: guias de pagamento, declaração anual, ficheiro de transferências bancárias. **P** os dois CSV.

## 2. Estados

| Folha / recibo | Para | Quem escreve |
|---|---|---|
| (nova) | PENDENTE | processar o mês (`S:860`) |
| PENDENTE | PROCESSADO | `marcarProcessada` |
| PROCESSADO | PAGO (terminal) | `marcarPaga` |
| PENDENTE, PROCESSADO | CANCELADO | `cancelar`, com motivo |
| CANCELADO | PENDENTE | processar de novo o mesmo mês (`S:850-856`), **fora do mapa de transições** |

O mapa diz que CANCELADO é terminal (`payroll.interface.ts`, `TRANSICOES_PAYROLL`). Recalcular não muda estado. Não há «folha fechada» além de PAGO.

Colaborador: PERIODO_EXPERIMENTAL → ACTIVO|INACTIVO; ACTIVO → INACTIVO|FERIAS|AFASTADO; FERIAS → ACTIVO; AFASTADO → ACTIVO|INACTIVO; INACTIVO terminal (`rh.interface.ts:33-39`). Aprovar férias **não** muda o estado do colaborador (`H:446-479`).
Ausência: PENDENTE → APROVADA|REJEITADA. Férias: PENDENTE → APROVADA|REJEITADA|CANCELADA (só o próprio).

## 3. Lançamentos

| Acto | Diário, origem | Débito | Crédito | Data |
|---|---|---|---|---|
| Processar (`S:127-196`) | salários, MANUAL, doc. `FolhaPagamento` | 622 bruto; 623 INSS entidade | 449 INSS total; 442 IRPS; 451 outros descontos; 4622 líquido | último dia do mês, 12:00 Maputo (`S:244`) |
| Pagar (`S:202-232`) | salários, PAGAMENTO | 4622 | 111 (numerário) ou conta PGC da conta bancária | data escolhida |
| Cancelar PROCESSADO (`S:1183-1200`) | estorno | inverso | inverso | a do lançamento original |

- Partidas a zero omitem-se, excepto 622 e 4622. T569:96-144, TP:505-536, TS:180-280.
- Pagamento: data ≥ dia do processamento e ≤ hoje (`S:1096-1106`); permissão do meio (`caixa:operar` ou `financas:banca:escrita`, `S:96`); numerário exige sessão aberta do utilizador e gera movimento PAGAMENTO (`S:1135-1145`). Um só movimento pelo total da folha. TP:404-549.
- PAGO não se anula. Ninguém lança o pagamento de 449 e 442 (fica para lançamento manual). Nenhum lançamento **debita** 451 quando o adiantamento se entrega (D-4).

## 4. Numeração

Nenhuma série própria; o recibo não tem número. O lançamento numera por diário e mês (Núcleo). Em Java o diário é `SL` (V6).

## 5. Permissões e ecrãs

`seed/rbac.ts:212-259, 438-547`; as mesmas já semeadas em Java (V4).

| Permissão | ADMIN | GESTOR | FINANCEIRO | OPERADOR | LEITURA |
|---|---|---|---|---|---|
| rh:ver (abre `/rh`) | ✓ | ✓ | ✓ | ✓ | ✓ |
| rh:colaboradores:read | ✓ | ✓ | ✓ | ✓ | ✓ |
| rh:colaboradores:create/update | ✓ | ✓ | – | – | – |
| rh:colaboradores:delete | ✓ | – | – | – | – |
| **rh:payroll:read** (folhas, recibos, mapas) | ✓ | ✓ | ✓ | **✓** | **✓** |
| rh:payroll:processar/pagar/cancelar/tabelas | ✓ | ✓ | ✓ | – | – |
| rh:assiduidade:create, ausencias:create | ✓ | ✓ | – | ✓ | – |
| rh:ausencias:aprovar, ferias:aprovar | ✓ | ✓ | – | – | – |

- **OPERADOR e LEITURA vêem todos os salários** porque `:read` conta como leitura (`rbac.ts:413-414`). `rh:ver_salarios` existe e **nada a usa**; `rh:processar_salarios` também não.
- As páginas de folha e de colaborador chamam o serviço sem pedir permissão própria: basta `rh:ver` (`rh/layout.tsx`); a ficha mostra o salário base.
- Trilho: salário, BI, NUIT, NISS, NIB e, em `Colaborador`, nome e contactos saem redigidos (ADR-0056 §1). Anonimização de ex-colaboradores espera parecer jurídico (**não construir**).

| Ecrã essencial | Mostra |
|---|---|
| Colaboradores (lista, novo, editar, ficha, documentos) | dados pessoais, contrato, salário, dependentes, NIB |
| Assiduidade, Ausências (lista, novo, rejeitar) | horas, extra, dias, estado |
| Salários | folhas com totais, recibos do mês, cancelar, mapas |
| Recibo e ajuste | linhas, INSS entidade, recalcular |
| Pagar folha | meio, conta, data |
| Tabelas | no desktop só consulta |

## 6. Dependências

- Núcleo (obrigatório): `Lancamentos` (registar, estornar), `ContasBancarias.exigir`, permissões, auditoria, pacote de taxas.
- Caixa (opcional): `Gaveta.exigirAbertaComSaldo` + `registar(PAGAMENTO)`; já existe. Sem Caixa, paga-se só por banco ou carteira.
- Vendas e POS (opcional): comissões. O RH define a interface, Vendas implementa, na mesma transacção: `previstas(periodo, utilizadores)`, `incluir(recibos)`, `pagar(recibos, data)`, `libertar(recibos)`. Pede ligação explícita colaborador↔utilizador. Java ainda não tem comissões.
- Quem consome RH: Tesouraria (folhas PROCESSADO como saída futura; `projecao.service.ts:760`), Analytics.
- Taxas: o RH precisa de `TaxasDeSalarios.vigentes(dia)` publicada por quem guarda o pacote (Núcleo, como `TaxasDeIva`).

## 7. Defeitos do gespro

| # | Defeito (prova) | Consequência | Recomendação |
|---|---|---|---|
| D-1 | Só `ACTIVO` é processado (`S:884`); admitidos pelo recrutamento ficam PERIODO_EXPERIMENTAL; FERIAS e AFASTADO idem | Quem está em experiência ou de férias **não recebe**, sem aviso | Processar quem tem vínculo no mês; FERIAS e experiência contam |
| D-2 | Horas extra ignoram o almoço (`H:647-649`) | Paga-se 1 h extra por cada dia normal (exemplo abaixo) | Descontar a pausa (já na análise e no CLAUDE.md) |
| D-3 | Admissão e demissão ignoradas; INACTIVO sai da folha (R-3) | Salário inteiro a quem entrou a meio ou a meses anteriores; **nada** no mês da saída | Proporcional /30 (convenção a confirmar) |
| D-4 | Faltas e adiantamentos vão a crédito de 451 e a falta não reduz INSS/IRPS (`C:264-281`, `S:173`) | Gasto 622 e impostos calculados sobre dinheiro não pago; 451 nunca é saldada | Falta reduz bruto e bases (confirmar com contabilista); adiantamento com registo próprio que debita 451 |
| D-5 | Linha manual não se remove; cancelar e reprocessar mantém-na (`S:581`, único `deleteMany`) | Um erro de digitação fica naquele mês para sempre | Remover em PENDENTE |
| D-6 | Recibo PENDENTE de quem ficou inactivo continua na folha e é processado (`S:884-941, 1008-1060`); TK:413 confirma | Paga-se a quem saiu | Retirar ao recalcular o mês |
| D-7 | `tipoContrato` ignorado: `PRESTACAO_SERVICOS` leva INSS e IRPS de trabalhador | Retenções erradas | Excluir da folha |
| D-8 | Linha calculada omitida se a manual tiver o mesmo tipo e descrição (`S:623-632`) | Recibo não soma (ex.: descrição «Salário base») | Marcar a origem, não comparar texto |
| D-9 | Ausência/assiduidade registada depois de processar o mês perde-se; mês corrente processa-se antes de acabar | Desconto ou hora extra nunca aplicados | Avisar; levar ao mês seguinte |
| D-10 | Ausência conta toda no mês de início (R-8) | Desconto no mês errado | Repartir |
| D-11 | Pagamento não pode ser anterior ao dia do processamento (`S:1097-1102`) | Salário pago antes de processado não se regista | Aceitar dentro do mês |
| D-12 | OPERADOR/LEITURA vêem salários (§5) | Dados pessoais expostos | D: permissão própria só ADMIN/GESTOR/FINANCEIRO |
| D-13 | Recibo não guarda dependentes, vigência nem parâmetros usados (`S:546-576`) | Não se explica um recibo antigo | Guardar |
| D-14 | Calcular o mês confere o estado sem `FOR UPDATE` e grava PENDENTE (`S:839-856`); não há teste desta corrida | (por leitura) um «Processar» que confirme entre as duas deixa a folha PENDENTE com recibos PROCESSADO e lançamento feito; depois dá `FOLHA_VAZIA` | Trancar a folha antes de ler |

### Horas extra: prova e efeito
Base 41 600 → hora 200,00. Dia 08:00–17:00 com almoço 12:00–13:00: 8 h de trabalho, o sistema grava 9 h e **1 h extra** (`H:648-649`). 22 dias: 22 h × 200 × 1,5 = **6 600,00**. Segue por `S:361` → `S:447` → bruto.
Com 3 000 alimentação, 2 000 transporte, 2 dependentes:

| | correcto | gespro | diferença |
|---|---|---|---|
| Bruto | 46 600,00 | 53 200,00 | +6 600,00 |
| INSS 3% / 4% | 1 398,00 / 1 864,00 | 1 596,00 / 2 128,00 | +198 / +264 |
| IRPS | 1700+0,2×13850 = 4 470,00 | 1700+0,2×20450 = 5 790,00 | +1 320,00 |
| Líquido | 40 732,00 | 45 814,00 | +5 082,00 |
| Custo | 48 464,00 | 55 328,00 | +6 864,00 |

## 8. O que há no Java e o que falta
- Há: pacote `rh` só com `package-info`; contas 622, 623, 442, 449, 451, 4622, 111, 121; diário SL; permissões `rh:*` (V4); `Lancamentos`, `Gaveta` com PAGAMENTO, `ContasBancarias`, `Maputo`, PDF guardados (Faturação), leitores CSV/XLSX, envelope assinado das taxas.
- Falta ao Núcleo: linhas `irps`/`inss` no pacote (contrato, tabelas, importação, semente de 2026) e a consulta publicada; mover ou publicar a infra de PDF se estiver presa à Faturação (suposição); lançamento manual para pagar INSS/IRPS (já pedido pela Tesouraria).
- Falta: retirar `rh:payroll:read` a OPERADOR e LEITURA (migração), se a dúvida 3 for aceite.

## 9. Proposta
**Tabelas:** `colaborador`, `documento_colaborador`, `assiduidade`, `ausencia`, `folha`, `recibo`, `recibo_linha`, `recibo_pdf`, `adiantamento` (novo); no Núcleo `escalao_irps`, `taxa_inss`. ~11. Dinheiro `numeric(18,2)`, taxas `numeric(9,6)`, único `(colaborador, ano, mes)` e `(ano, mes)` na folha.

**Operações** (C/E/M): `/rh/colaboradores` GET C, POST/PUT E, estado E, documentos GET C, POST/DELETE E (~9); `/rh/assiduidade` GET C, POST E; `/rh/ausencias` GET C, POST, aprovar, rejeitar E (~6); `/rh/folhas` GET C, `/{mes}` calcular E, `/processar` **M** (numera o lançamento), `/pagar` M, `/cancelar` M; `/rh/recibos` GET C, recalcular E, linhas POST/DELETE E, PDF C; mapas C (2); adiantamentos C/E; tabelas C. ~30. Em Leitura: consultas, PDF e mapas; nada mais (confirmar se «pagar folha já processada» deve passar, como fechar sessão de caixa: suposição que não).

**Trancas:** folha (`FOR NO KEY UPDATE`; a linha cria-se primeiro, para o lote também a trancar) → recibos → comissões → sessão de caixa → diário. Não toca em séries nem produtos.

**Cenário de paridade** (junho de 2026, INSS 3/4, sem teto):
- A: base 41 600; alimentação 3 000; transporte 2 000; 2 dependentes; 10 h extra reais = 3 000,00; comissões 2 500; benefício tributável 1 000 (parte do colaborador 400); 2 dias de falta = 41 600/30×2 = 2 773,33; adiantamento 5 000.
  Bruto 53 100,00; INSS 1 593,00 / 2 124,00; IRPS 1700+0,2×20350 = 5 770,00; outros 8 173,33; **líquido 37 563,67**; custo 55 224,00. (Com D-4 corrigido os valores mudam: a fixar depois da dúvida 4.)
- B: base 21 000, 0 dep.: INSS 630,00 / 840,00; IRPS 75,00; líquido 20 295,00.
- C: base 18 000: INSS 540,00 / 720,00; IRPS 0; líquido 17 460,00.
- Folha: bruto 92 100,00; INSS 2 763,00 / 3 684,00; IRPS 5 845,00; outros 8 173,33; líquido 75 318,67. Lançamento: D 622 92 100 + 623 3 684 = C 449 6 447 + 442 5 845 + 451 8 173,33 + 4622 75 318,67 = **95 784,00**. Pagamento D 4622 / C 121 75 318,67. Cancelar antes de pagar: estorno a 30-06.
- Extras: exemplo D-2 como diferença; bruto 32 749,99 vs 32 750; 5 dependentes usa a coluna 4; reprocessar; duas processagens concorrentes; mês sem tabela.

## 10. Dúvidas

| # | Dúvida | Recomendação | Muda | Desfazer |
|---|---|---|---|---|
| 1 | Formato de `irps`/`inss` no pacote | Linhas `{dependentes, ordem, inferior, superior, coef, fixa, desde, ate}` e `{trabalhador, entidade, teto, desde, ate}`, guardando fixa+coeficiente como a lei; decidir se é v1 estendida (antigos guardam sem ler) ou v2 (antigos recusam) | taxas-v1, Licenciador, vectores | **Alto** depois de haver pacotes emitidos |
| 2 | 13.º, subsídio de férias, rescisão, proporcional: não existem no gespro e não afirmo o que a lei exige | Pedir parecer; 1.ª entrega com linhas manuais e proporcional simples | regras novas | Médio |
| 3 | Quem vê salários | Permissão de salários só ADMIN, GESTOR, FINANCEIRO | V-nova, UI | Baixo |
| 4 | Falta reduz bruto e bases? | Sim; confirmar com contabilista | cálculo, paridade | Alto em folhas processadas |
| 5 | Os subsídios são todos tributáveis e base de INSS? | Perguntar; se não, marcar por componente | cálculo, tabelas | Alto |
| 6 | Mapas oficiais do INSS e da AT | Pedir modelos ao piloto | exportação | Baixo |
| 7 | Divisores 208 e 30 e majoração 50% (há 100% em descanso?) | Parâmetros com vigência no pacote; confirmar | R-7, R-9 | Médio |
| 8 | Paridade quando o gespro erra (D-1 a D-6) | Paridade com dados que não os activam, mais um teste por diferença | paridade | Baixo |

**Difícil de desfazer:** formato do pacote; base de cálculo (faltas, subsídios); recibos e lançamentos já emitidos; o que o recibo guarda.
**Riscos:** módulo «paritário» que não serve para pagar salários reais (D-1, D-3, 13.º, rescisão); tabelas legais não conferidas no Boletim; dados pessoais num computador do cliente, com o administrador a ler a base (inerente ao desktop).

## 11. Estimativa relativa a Compras (1,0)

| Medida | Compras | RH essencial |
|---|---|---|
| Linhas de serviço | 2280 | ~2600 |
| Tabelas | ~17 | ~11 |
| Operações | ~30 | ~30 |
| Grupos de ecrãs | 7 | 6 |
| Lançamentos | 2 | 2 + estorno |
| Peças novas no Núcleo | contas a pagar | IRPS/INSS no pacote (e no Licenciador), PDF de recibo |

Juízo, não fórmula:

| Parte | Factor |
|---|---|
| Colaborador, documentos, assiduidade, ausências | 0,25 |
| Pacote IRPS/INSS (servidor + Licenciador + vectores) | 0,15 |
| Motor, folha, lançamentos, pagamento, recibo PDF, mapas, paridade | 0,45 |
| Correcções D-1, D-3 a D-6 (proporcional, adiantamentos) | 0,15 |
| **Essencial** | **1,0** (0,85–1,2) |
| Benefícios | 0,2 |
| Saldo de férias | 0,08 |
| Comissões na folha (com Vendas) | 0,07 |
| Recrutamento | 0,3 |
| Avaliações e formação | 0,2 |
| **Tudo** | **~1,85** |

13.º, rescisão e declarações anuais não estão incluídos (não há referência).

## 12. Lido e suposto
- Inteiros: C, S, payroll.interface, K, validações e acções de payroll, as 3 rotas de API, `seed/payroll.ts`, `irps-2026.ts`, o CSV, ADR-0025, ADR-0056, `taxas-v1.md`, `V16`.
- Parcial: H (linhas 1-900 e o fim das consultas), B (CRUD do catálogo e contrato; atribuições só por pesquisa), `rbac.ts` (205-617), validações de rh, modelos Prisma de RH, Java (`Lancamentos`, `Gaveta`, `ContasBancarias`, `Maputo`, excertos de V4/V5/V6, `PacoteDeTaxas`).
- Não abri: `rh.interface` (só transições), corpo de recrutamento.service (só a admissão), `caixa.service` (se o pagamento confere saldo), `meio-pagamento.service` (só o numerário), TSX excepto folhas e acções do recibo, `api-v1.yaml`.
- Testes: não abri os ficheiros; as ligações regra→teste vêm dos títulos.
- Nenhum diploma legal lido; tudo o que é lei vem do que o gespro cita.

## 13. Conferido pelo orquestrador
Lido no código: R-6, R-7, R-9, R-11 a R-18, R-24, R-27 (linhas do seed), R-29, R-31, §3 (processar e pagar), D-1, D-2, D-3, D-14, e as permissões na V4 do Java. Refeitos à mão e certos: o exemplo das horas extra, os recibos A e B e o lançamento da folha.
Nota a D-1: quem está de férias só fica sem receber se alguém puser o colaborador em FERIAS à mão, porque aprovar férias não muda o estado (§2). Para quem entra pelo recrutamento (PERIODO_EXPERIMENTAL) acontece sempre, até alguém o passar a ACTIVO.
