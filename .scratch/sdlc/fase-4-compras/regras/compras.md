# Fase 4 — COMPRAS: regras do gespro (commit 4362766)

> As regras descrevem o **gespro**. Onde `contratos/compras.md` diz outra coisa, vale o contrato. Em especial C-48, N-6 e o caso 9 do cenário: aqui o IVA de uma conta à mão vai a 44311 e não a 4432x, e `PERIODO_IVA_APURADO` não sai de Compras.

Referências: `cs` = services/compras/compras.service.ts · `cp` = conta-pagar.service.ts · `fs` = fornecedor.service.ts · `int` = *.service.interface.ts · `val` = lib/validations/compras.ts · `rbac` = prisma/seed/rbac.ts.
Testes: `TU` compras.service.test · `TIVA` compras-iva-zero · `TCP` conta-pagar.service.test · `TW3` wave3-integration · `Inn` = test/integration/…-nn (I108 requisição, I109 cotação, I110 pedido, I111 recepção, I445 circuito, I116 valores ignorados, I567 recepção parcial, I566 cancelar/estorno, I554 pagamento concorrente, I26 caixa:operar).
Destino: **P** portar · **D** diferença esperada (vai para paridade.md com teste) · **N** não portar.
Java em c103b99 (V1 a V23). Escrito por leitura; depois revisto por outra pessoa contra o código (2027-01-01) e, no que o cenário de paridade cobre, **confirmado a correr o gespro**: `paridade/cenario_compras.py`, ramo `pista/fase4/paridade-compras`. As regras que a revisão acrescentou são N-1 a N-12 (secção 1.11). As nove recomendações da secção 7 estão **aceites pelo utilizador** (2027-01-01); a 9 falta confirmar com o contabilista. Contratos em `../contratos/`.

## 0. Âmbito e tamanho

- TypeScript: `cs` 1620 linhas (é o módulo COMPRAS), `cp` 660 + `int` 223 (contas a pagar: **Núcleo**, `Modulo.java` prefixos `compras:conta-pagar`, `compras:pagamento`; gespro `lib/modulos.ts:54-66`), `fs` 404 (fornecedores, Núcleo), `regularizacao-recepcao.service.ts` 251 (N), `servico.service.ts` fora (SERVICOS).
- **O Java não tem contas a pagar nem pagamentos** (não há tabela nas migrações V1–V23, nem em `DonosDasTabelasTest`). Fornecedor existe (V12, `FornecedoresNaBase`) mas sem interface pública.
- Fica de fora, recomendado: script de regularização #618 (não há dados antigos no desktop); regularização de inventário/CMV (precisa de fecho de períodos; Compras só publica a consulta); contactos, documentos, endereços, avaliações e classificação de fornecedor (Núcleo, sem efeito em regras de compras); KPIs do Analytics e projecção de tesouraria.

## 1. Regras

### 1.1 Estados

| Entidade | Transições (`int` compras) |
|---|---|
| Requisição | RASCUNHO→PENDENTE\|CANCELADA; PENDENTE→EM_APROVACAO\|CANCELADA; EM_APROVACAO→APROVADA\|REJEITADA; APROVADA→CONVERTIDA\|CANCELADA |
| Cotação | RASCUNHO→ENVIADA\|CANCELADA; ENVIADA→RESPONDIDA\|VENCIDA\|CANCELADA; RESPONDIDA→ADJUDICADA\|VENCIDA\|CANCELADA |
| Pedido | RASCUNHO→ENVIADO\|CANCELADO; ENVIADO→CONFIRMADO\|CANCELADO; CONFIRMADO→EM_TRANSITO\|CANCELADO; EM_TRANSITO→RECEBIDO_PARCIAL\|RECEBIDO_TOTAL; RECEBIDO_PARCIAL→RECEBIDO_TOTAL\|FECHADO_EM_FALTA |
| Conta a pagar (`int` cp) | ABERTA→PARCIALMENTE_PAGA\|PAGA\|VENCIDA\|CANCELADA; PARCIALMENTE_PAGA→PAGA\|VENCIDA; VENCIDA→PAGA\|CANCELADA |

C-1 Transição fora do mapa: `TRANSICAO_INVALIDA` (`cs:~285`, `transitar`). TU:72-97, I110:501. **P**

### 1.2 Circuitos de aprovação

- C-2 Tipos `REQUISICAO_COMPRA` e `PEDIDO_COMPRA`; nome único (`WORKFLOW_DUPLICADO`); no máximo um activo por tipo (`WORKFLOW_ACTIVO_DUPLICADO`, advisory lock) `cs:505-553`. I108:405, I445:283-312,426,451. **P** (em Java: índice único parcial).
- C-3 ≥1 nível, números únicos, cada nível com `valorMaximo > valorMinimo`, ≥1 aprovador; quórum `QUALQUER_UM` (omissão), `TODOS`, `MAIORIA`; aprovador repetido no nível: `APROVADOR_DUPLICADO` (`val` CreateConfiguracaoWorkflowSchema; `cs:551`). **P**; o `email` obrigatório do aprovador é **D** (no desktop pode não haver: grava-se o nome).
- C-4 Editar substitui todos os níveis; desactivar não apaga. I445:241,345. **P**
- C-5 Escolha de níveis (`cs:445-475`): só os cujas bandas incluem o valor (limites inclusivos); se nenhuma incluir, o nível mais alto (nunca auto-aprova); sem circuito activo ou sem níveis → aprovação automática. TU:193. **P** (ver G-7).
- C-6 Quórum (`cs:297`): QUALQUER_UM ≥1; TODOS = total; MAIORIA ≥ ceil(n/2). TU:111-146. **P**

### 1.3 Requisição

- C-7 Campos: departamento, justificativa ≥10 caracteres, prioridade (omissão MEDIA), ≥1 item (quantidade >0, preço estimado ≥0, produto opcional) (`val`). Solicitante = utilizador da sessão, com nome real (`cs:664…`). I116:286. **P**
- C-8 `subtotal = quantidade × precoEstimado`; `valorTotal = Σ`, em vírgula flutuante, sem IVA (`cs:665-666`). sem teste. **D** (decimal, 2 casas meio-para-cima por linha, total = Σ das linhas).
- C-9 Só RASCUNHO se altera (`ESTADO_INVALIDO`); os itens não se alteram (`cs:697-706`). sem teste. **P**
- C-10 Submeter (`cs:709-750`): valida RASCUNHO→PENDENTE, mas grava directamente APROVADA (sem circuito) ou EM_APROVACAO com os PENDENTE do 1.º nível. `PENDENTE` nunca é gravado. TU:193. **P** (sem o estado PENDENTE, **D**).
- C-11 Cancelar: de RASCUNHO, PENDENTE, APROVADA; motivo obrigatório (`cs:752-757`). TU:229-267. **P** (o motivo substitui as observações: ver G-11, **D** campo próprio: `motivo_fim`, e as observações não mudam).

### 1.4 Decisão

- C-12 Só decide quem tem um registo PENDENTE nesse documento e nível, **mesmo que não seja o corrente** (N-1) (`NAO_ENCONTRADO`); rejeitar exige motivo (`MOTIVO_OBRIGATORIO`, `cs:814`). I108:212,253,278. **P**
- C-13 Relê o documento com `FOR UPDATE`: requisição tem de estar EM_APROVACAO, pedido ENVIADO, senão `APROVACAO_ENCERRADA` (`cs:825-865`). I108:286, I445:538-586. **P**
- C-14 Qualquer rejeição encerra: requisição REJEITADA, pedido CANCELADO. Quórum atingido: cria o nível `nivel+1` ou, se não houver, APROVADA / pedido CONFIRMADO (`cs:880-950`). I108:212, I445:531. **P** (ver G-7).
- C-15 O circuito é relido no momento da decisão (não há fotografia na submissão). sem teste. **D**: recomendo gravar níveis, quórum e aprovadores ao submeter. É pior do que parece: se o circuito for desactivado a meio, o quórum cai em QUALQUER_UM e não há nível seguinte, e **uma só aprovação aprova tudo** (`cs:903-934`).

### 1.5 Cotação (RFQ)

- C-16 ≥1 item; validade obrigatória; convidados opcionais na criação; não há operação para convidar depois (`cs:953-985`). **P**
- C-17 Enviar exige ≥1 convidado (`COTACAO_SEM_FORNECEDORES`, `cs:996`); não há e-mail, só muda o estado. I109:348. **P**
- C-18 Resposta só em ENVIADA/RESPONDIDA (`ESTADO_INVALIDO`), fornecedor convidado (`FORNECEDOR_NAO_CONVIDADO`), itens desta cotação sem repetir (`ITEM_FORA_DA_COTACAO`), preço >0, prazo inteiro >0; resposta parcial é aceite; substitui a anterior, menos as observações de cada item (`cs:1045-1048`) e o que vier omitido; `subtotal = round2(qtd × preço)`, `valorTotal = Σ` (`cs:1001-1068`). I109:241,364,397. **P**
- C-19 Adjudicar só de RESPONDIDA e a um convidado com resposta (`VENCEDOR_SEM_RESPOSTA`, `cs:1070-1085`; só aparece se outro convidado já respondeu: sem nenhuma resposta a cotação está ENVIADA e dá `TRANSICAO_INVALIDA`). I109:321,337; TU:282-310. **P**
- C-20 Cancelar junta «Cancelada: motivo» às observações. I109:412,424. **D**: campo próprio, como em C-11.
- C-21 VENCIDA: `dataValidade < agora` em ENVIADA/RESPONDIDA (`cs:1096-1105`). TU:329. **Ninguém a chama** (G-4). **D**: calcular na leitura (dia de Maputo) e recusar resposta/adjudicação de vencida.

### 1.6 Pedido

- C-22 Totais (`cs:311-340`): `subtotal = round2(Σ q×p)`; `desconto = round2(Σ d)` (d é valor absoluto da linha); `iva = round2(Σ (q×p−d)×t)`; `total = round2(Σq×p − Σd + iva por arredondar)`. Arredondamento `Decimal` meio-para-cima. TU:159-183. **P**
- C-23 `precoUnitario > 0`, `desconto ≥ 0`, taxa em {0; 0,16} (`val`, `lib/iva.ts`). TIVA:121. **D**: taxas da tabela vigente na data (5% incluída) via `TaxasDeIva.exigirVigentes`; recusar desconto > q×p e casas a mais (G-9, G-10).
- C-24 `subtotal` da linha inclui IVA: `(q×p−d)×(1+t)` (`cs:1210`, `cs:1304`). sem teste. **P**
- C-25 Criação directa (sem requisição) é permitida; `requisicaoCompraId`/`cotacaoId` não são verificados e não convertem a requisição (`cs:1179-1220`). **P** a criação directa; **D**: não aceitar as ligações (só a conversão as põe).
- C-26 Só RASCUNHO se edita, e só cabeçalho (`ESTADO_INVALIDO`, `cs:~1315`). **P**
- C-27 Converter (`cs:1223-1313`): requisição APROVADA; cotação ADJUDICADA (`ESTADO_INVALIDO`); cotação doutra requisição: `COTACAO_DE_OUTRA_REQUISICAO` (cotação sem requisição é aceite); fornecedor = vencedor; condições = as da resposta ou «30 dias»; prazo = o da resposta ou 30; entrega prevista = hoje+prazo; endereço «A definir»; taxa = a do produto (isento fica 0), 16% sem produto **ou com um produto que não se encontre** (`cs:1277`); `TAXA_IVA_PRODUTO_INVALIDA`; número, pedido e CONVERTIDA numa só transacção. I110:336,409-452; TIVA:142-174. **P**, com **D** nos preços (G-1) e na taxa (a do produto no dia, que pode ser nula e então se recusa; sem produto, a NORMAL vigente, que o `TaxasDeIva` público ainda não dá).
- C-28 Enviar, confirmar, em trânsito são mudanças de estado sem efeitos (`cs:1328-1349`). I110:336. **P**
- C-29 Cancelar de RASCUNHO/ENVIADO/CONFIRMADO, motivo junta-se às observações (`cs:1351-1359`). I110:533,553. **D**: campo próprio, como em C-11.
- C-30 Fechar em falta só de RECEBIDO_PARCIAL, motivo obrigatório, `FOR UPDATE`, não lança nada (`cs:1365-1376`). I567:297,332. **P**

### 1.7 Recepção, stock e dívida (núcleo do módulo; uma só transacção, `cs:1425-1575`)

- C-31 Tranca o pedido antes de ler o recebido; estado EM_TRANSITO ou RECEBIDO_PARCIAL (`ESTADO_INVALIDO`). I111:444, I567:381. **P**
- C-32 Por linha: recebida >0, aceite ≥0, rejeitada ≥0, aceite+rejeitada = recebida (±0,0001) (`val`). **P** (em decimal, igualdade exacta, **D**).
- C-33 `Σ recebida (inclui rejeitada) do pedido de entrada + já aceite ≤ pedida + 0,0001`, somando linhas repetidas do mesmo item: `QUANTIDADE_EXCEDIDA` (`cs:1440-1462`). O rejeitado não fica contado e pode voltar a ser entregue. I111:380,395,403. **P** (sem tolerância, **D**).
- C-34 Localização só se valida em linhas com aceite e produto: inexistente `NAO_ENCONTRADO`, inactiva `LOCALIZACAO_INATIVA` (`cs:1465-1482`). I111:413-435. **P** → armazém (um por recepção, **D**; a UI do gespro já só tem um).
- C-35 Estado do recebimento: `COM_DIVERGENCIA` se houver rejeitada, senão `COMPLETO` (`cs:1486-1488`). `PARCIAL` nunca é escrito. **P** (dois estados).
- C-36 `quantidadeRecebida += aceite`; entrada de stock por cada linha com aceite >0 e produto, referência `RecebimentoCompra` (`cs:1530-1550`). Sem custo no movimento; não há custo médio. TW3:193-270. **P**; **D** recomendada: gravar `custo_unitario` líquido sem IVA no movimento (a coluna existe e «depois não se recupera», V10).
- C-37 Pedido → RECEBIDO_TOTAL se todas as linhas ≥ pedida−0,0001, senão RECEBIDO_PARCIAL se algo foi aceite, senão fica (`cs:1552-1562`). `dataEntregaReal` nunca é escrita. **P**; preencher a data na última recepção é opcional.
- C-38 Valor telescópico (`cs:114-174`): por item `líquido(q) = q × (qtd×preço − desconto) / qtd`; `base(acum) = round2(Σ líquido)`, `iva(acum) = round2(Σ líquido×taxa)` sobre o **pedido** inteiro; valor da recepção = acum. depois − acum. antes; total = base+iva. A recepção que completa fecha em subtotal−desconto e valorIva. I567:224,277; TU:473-540. **P** (MathContext(20, HALF_UP), depois setScale(2)).
- C-39 Valor zero (preço/desconto) ou só rejeitados: stock entra, sem conta a pagar, sem número; o mesmo se a diferença arredondar a 0,00, e a recepção seguinte apanha-a (`cs:194-196`). I567:288,436. **P**
- C-40 Uma conta a pagar por recepção (única), série CONTA_PAGAR na **data da recepção**, descrição «Recepção de mercadoria do pedido N», NUIT do fornecedor copiado, `taxaIva` comum ou nula se mistas (`cs:199`), `numeroDocumento`, `dataDocumento`, `tipoAquisicao` nulos (a guia não é a factura) (`cs:200-230`). I567:359,393,418. **P**
- C-41 **Vencimento = data da recepção + `prazoEntregaDias` do pedido** (`cs:225`). sem teste. **D** (G-2).
- C-42 Lançamento: diário CP (`COMPRAS`), origem `COMPRA`, documento `ContaPagar`, histórico «Reconhecimento N — descrição», data da recepção; partidas por esta ordem: **D 211** base, **D 44311** IVA, **C 421** total; partida a zero omite-se, só na recepção (`cp:199-204`). O gespro não guarda a ordem das partidas: é a de inserção. I567:224,436; TU:500. **P**. Não usa 4432x: o IVA fica em 44311 até haver documento, e **não há caminho para o reclassificar** (lacuna declarada, G-5).
- C-43 Período fechado → `PERIODO_FECHADO` e nada fica (stock, número). I567:465. **D** até a fase 3 trazer o fecho; depois, **P** (`contratos/compras.md`, secção 4).
- C-44 Sem idempotência: repetir uma recepção parcial regista duas (só o resto completo é apanhado por C-33). **D**: `id` escolhido pelo Posto.

### 1.8 Conta a pagar manual (Núcleo)

- C-45 `contaContabilId` obrigatória (`CONTA_CONTABIL_OBRIGATORIA`), valor >0, vencimento ≥ emissão (`val`, `cp:~253`). TCP:484; I111:496,533. **P**
- C-46 Recusa `pedidoCompraId` (`CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO`, `cp:~263`). I567:339. **P** (o pedido nem entra no contrato).
- C-47 `tipoAquisicao` sem `numeroDocumento`: `DOCUMENTO_FORNECEDOR_INCOMPLETO` (`cp:~271`). TCP:492. **P**
- C-48 Partidas, data = `dataDocumento ?? dataEmissao`: com tipoAquisicao+base+iva: D conta(base), D 44321\|44322\|44323 (INVENTARIOS\|ATIVOS\|OUTROS_BENS_SERVICOS), C 421(total); sem: D conta(total), C 421. `cp:~190-225,334`. TCP:502-580, TCP:668. **P**. Com tipo e base+IVA ≠ total já é recusado (`PARTIDAS_DESEQUILIBRADAS`). Com IVA 0 grava-se uma partida 4432x a 0,00. **D**: exigir a soma sempre, e base, IVA > 0 e data do documento com `tipoAquisicao` (G-8, N-7).
- C-49 Série, conta e lançamento numa transacção (`cp:~278-340`). I111:533. **P**

### 1.9 Cancelar, vencidas, pagamentos

- C-50 Cancelar: `FOR UPDATE`; de recepção → `CONTA_PAGAR_DE_RECEPCAO`; com pagamentos → `CONTA_COM_PAGAMENTOS`; estorna o reconhecimento (salvo já estornado), grava motivo (`cp:389-433`). O estorno leva a data de **hoje**, não a do original (`contabilidade.service.ts:1190`), e por isso pode dar `PERIODO_FECHADO` ou, com 4432x, `PERIODO_IVA_APURADO`. Uma conta PAGA dá `CONTA_COM_PAGAMENTOS`. I566:140-233, I567:406. **P** (`Lancamentos.estornar` existe).
- C-51 Vencida = em dívida e vencimento antes do dia civil de hoje em Maputo (`cp` whereContasPagar). I79 (conta-pagar-vencidas). **P**, calculada na leitura; `actualizarVencidas` (`cp:435`) não tem quem a chame: **N**.
- C-52 Numerário exige `caixa:operar` (`MEIO_PAGAMENTO_SEM_PERMISSAO`, `cp:~452`). I26:149-182. **P**
- C-53 Meios: TRANSFERENCIA_BANCARIA, CHEQUE (conta bancária), M-PESA, E-MOLA (carteira móvel), NUMERARIO. Sem conta: o schema responde `VALIDACAO` antes de `CONTA_BANCARIA_OBRIGATORIA`; inactiva `CONTA_BANCARIA_INATIVA`, tipo incompatível `CONTA_BANCARIA_INCOMPATIVEL`, moeda ≠ MZN `MOEDA_NAO_SUPORTADA`. Em Java é tudo `CONTA_BANCARIA_INVALIDA`, e os meios são `MPESA` e `EMOLA`. Numerário: sessão aberta do próprio (`SESSAO_CAIXA_NECESSARIA`), conta 111 (`meio-pagamento.service.ts:~60-130`). TCP:609; TW3:298-367. **P** com `ContasBancarias.exigir` e `Gaveta.exigirAbertaComSaldo` (**D**: recusa `SALDO_DE_CAIXA_INSUFICIENTE`, `TERMINAL_DE_OUTRO_POSTO`, sessão indicada pelo Posto).
- C-54 `FOR UPDATE` na conta primeiro; PAGA/CANCELADA → `ESTADO_INVALIDO`; valor > restante+0,001 → `PAGAMENTO_EXCEDIDO` (`cp:447-495`; em Java `PAGAMENTO_EXCEDE_SALDO`, sem tolerância). O meio resolve-se antes do estado e do excesso. TCP:270-301; I554. **P**
- C-55 Pagamento nasce CONCLUIDO, série PAGAMENTO na data do pagamento; lançamento origem `PAGAMENTO`, diário BN ou CX, **D 421 / C conta do meio**; movimento de caixa `PAGAMENTO` (`cp:497-545`). TW3:298-352; I26:160. **P**. Os estados PENDENTE/PROCESSANDO/CANCELADO não têm escritor: **N**.
- C-56 `restante = original − pago`; ≤0,001 → PAGA; senão VENCIDA mantém-se VENCIDA, o resto PARCIALMENTE_PAGA (`cp:~550-570`). TCP:392,434. **P** (situação calculada).
- C-57 Sem idempotência (duplo clique num parcial paga duas vezes). **D**: `id` do Posto.
- C-58 Sem anulação de pagamento. **P** como está (ver dúvida 4).
- C-59 Antiguidade por fornecedor: corrente, 1-30, 31-60, 61-90, >90; dias = floor(ms/86 400 000) (`cp:70-85,597-635`). TCP:91-131,349. **P** (dias civis de Maputo, **D**). A de `fs:367-404` é outra e errada: **N** (G-6).

### 1.10 Numeração

- C-60 Séries por tipo e ano: REQ, RFQ, PC, CP, PAG, dos tipos REQUISICAO_COMPRA, COTACAO_RFQ, PEDIDO_COMPRA, CONTA_PAGAR, PAGAMENTO (`tenant-bootstrap.ts:162-166`), formato `{prefixo}/{ano}/{numero:06}` (schema `financas.prisma:883`). Recepção não tem número. **P**
- C-61 Ano: requisição e pedido pela data do documento; cotação e pedido convertido por «agora»; CP pela emissão/recepção; PAG pela data do pagamento. **P**
- C-62 A regra «data não anterior à do último» só vale para séries fiscais (`faturacao.service.ts`, `TABELA_DA_SERIE_FISCAL`). **Em Java `SeriesNaBase.numerar` aplica-a a todas**: tem de se isentar estas cinco, senão uma factura de fornecedor com data antiga é recusada. **Isentar só aí não chega:** a seguir grava-se `ultima_data = dia`, e o trigger `so_avancar_serie` (V17) recusa que recue e desfaz a recepção inteira; grava-se a maior das duas. E os cinco tipos entram em `RegistoDeSeries.SEM_CADEIA`. Uma série só nasce no ano corrente ou no seguinte: uma factura de Dezembro registada em Janeiro pode dar `SERIE_NAO_ENCONTRADA`.
- C-63 Em requisição, cotação e pedido directo o número é pedido noutra transacção (`cs:668,956,~1186`): há falhas. **D** (sem falhas, como manda o invariante).

### 1.11 O que a revisão acrescentou

- N-1 **Uma aprovação pendente de um nível já passado continua a valer** (`cs:818-826`, `889-947`). Nível 1 QUALQUER_UM {A, B}, nível 2 TODOS {C}: A aprova e nasce C; B ainda decide o nível 1 e cria outro C, ou rejeita e mata a requisição. Reproduzido a correr. **D**: só o nível corrente decide.
- N-2 **Uma cotação adjudicada sem requisição serve para várias conversões**: nada a marca como usada (`cs:1235-1240`, `1311`). Com G-1 corrigido, a mesma compra entrava duas vezes em stock e dívida. **D**: uma só conversão.
- N-3 Responder lê o estado fora da transacção (`cs:1002-1008`): os preços do vencedor podem mudar depois da adjudicação. **D**: trancar a cotação.
- N-4 Cancelar a requisição não tranca (`cs:753-756`) e pode cruzar-se com a conversão (deduzido). **D**: trancar.
- N-5 **Linhas sem produto também debitam 211 e 44311** (`cs:265-270`): um serviço fica em Mercadorias, sem stock, e acaba no custo das vendas. Dúvida 10.
- N-6 Conta à mão com 4432x num mês com IVA apurado: `PERIODO_IVA_APURADO` (`contabilidade.service.ts:2741`). **P**, com a fase 3.
- N-7 Conta à mão com tipo e sem `dataDocumento` é aceite (`cp:271`): o IVA lança-se pela emissão e a base não entra no apuramento (`apuramento-iva.service.ts:739`). **D**: exigir a data.
- N-8 A conta a debitar só tem de existir e aceitar lançamentos: 421 ou 111 passam. Dúvida 14.
- N-9 O motivo da rejeição na recepção é opcional (`val:371`). **P**.
- N-10 Editar a requisição pode mudar a data já numerada para outro ano (`val:142`, `cs:702`). **D**: só dentro do mesmo ano.
- N-11 Convidar duas vezes o mesmo fornecedor só é travado pela base, sem código próprio. **D**: `PEDIDO_INVALIDO`.
- N-12 KPIs: «em dívida» soma o restante de ABERTA, PARCIALMENTE_PAGA e VENCIDA (`cp:367-387`); «em andamento» = ENVIADO, CONFIRMADO, EM_TRANSITO, RECEBIDO_PARCIAL. **P**.

Códigos de erro: TRANSICAO_INVALIDA, ESTADO_INVALIDO, NAO_ENCONTRADO, SEM_PERMISSAO, MOTIVO_OBRIGATORIO, APROVACAO_ENCERRADA, WORKFLOW_DUPLICADO, WORKFLOW_ACTIVO_DUPLICADO, APROVADOR_DUPLICADO, COTACAO_SEM_FORNECEDORES, FORNECEDOR_NAO_CONVIDADO, ITEM_FORA_DA_COTACAO, VENCEDOR_SEM_RESPOSTA, COTACAO_DE_OUTRA_REQUISICAO, TAXA_IVA_PRODUTO_INVALIDA, QUANTIDADE_EXCEDIDA, LOCALIZACAO_INATIVA (Java: ARMAZEM_INACTIVO), CONTA_CONTABIL_OBRIGATORIA, CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO, DOCUMENTO_FORNECEDOR_INCOMPLETO, CONTA_PAGAR_DE_RECEPCAO, CONTA_COM_PAGAMENTOS, PAGAMENTO_EXCEDIDO, MEIO_PAGAMENTO_SEM_PERMISSAO, SESSAO_CAIXA_NECESSARIA, CONTA_BANCARIA_*, MOEDA_NAO_SUPORTADA, CONTA_CONTABIL_BANCARIA_EM_FALTA, CONTA_NAO_ACEITA_LANCAMENTO, PARTIDAS_DESEQUILIBRADAS, SERIE_NAO_ENCONTRADA, PERIODO_FECHADO, PERIODO_IVA_APURADO. A tradução para os códigos do Java está em `contratos/compras.md`, secção 7.

## 2. Defeitos do gespro

Revistos um a um. Confirmados por leitura: todos, com G-4, G-6, G-8 e G-9 corrigidos abaixo. Reproduzidos a correr: G-1, G-2, G-3, G-4, G-7, G-9, G-10, G-11, G-12, G-13, G-17, G-19 e N-1.

| # | Defeito | Consequência | Recomendação |
|---|---|---|---|
| G-1 | A conversão usa `precoEstimado` da requisição, não o preço da cotação adjudicada (`cs:1274`); os itens também vêm da requisição | A cotação só escolhe o fornecedor: o pedido e a dívida saem com preços errados; preço estimado 0 dá recepção sem dívida | D: linhas da cotação com os preços do vencedor; recusar se faltar preço |
| G-2 | Vencimento = recepção + prazo de **entrega** (`cs:225`) | Antiguidade e tesouraria erradas | D: `fornecedor.dias_pagamento` (existe no Java) |
| G-3 | Circuitos `PEDIDO_COMPRA` configuráveis mas enviar o pedido não cria aprovações (`cs:1328`; `aprovacaoCompra.createMany` só em 734 e 938; o I445 semeia-as à mão) | O controlo que o gestor julga activo não existe | D: enviar cria o nível 1; confirmar/trânsito recusados enquanto pendente |
| G-4 | `expirarCotacoesVencidas` e `actualizarVencidas` sem chamador em produção (o segundo só no seed) | Cotação fora de prazo adjudica-se; ninguém escreve VENCIDA, salvo o seed | Calcular na leitura |
| G-5 | Não há forma de registar a factura do fornecedor numa dívida de recepção; o formulário de CP manual nem tem campos de IVA (`contas-pagar/nova`) | IVA das compras acumula em 44311; pela UI nunca há IVA dedutível | Decisão do dono (dúvida 2) |
| G-6 | `fs:367` põe o que não venceu no balde «até 30 dias»; há duas antiguidades diferentes | Nenhuma: a de `fs` não tem quem a chame, é código morto | Só a de `cp` |
| G-7 | Próximo nível = `nivel+1` dentro dos níveis filtrados pela banda | Com níveis 1 e 3 a cobrir o valor, o 3 é saltado e aprova | D: o seguinte por ordem |
| G-8 | CP manual: tipoAquisicao sem base/IVA lança tudo no gasto sem aviso (com ambos e soma errada já recusa, `PARTIDAS_DESEQUILIBRADAS`); base/IVA sem tipo gravam-se sem lançar; aceita 4432x para 5%; não impede a mesma factura duas vezes | Bloco fiscal incoerente com o razão | Validar; único (fornecedor, número do documento) |
| G-9 | Desconto maior que a linha é aceite | Linha negativa. Sozinha, a recepção é recusada (`PARTIDAS_DESEQUILIBRADAS`); junto com outra positiva, passa e abate-lhe a dívida | Recusar |
| G-10 | Preço/quantidade sem limite de casas: totais calculados com o valor cru, gravados arredondados pela BD | Cabeçalho ≠ soma das linhas ≠ dívida | Recusar casas a mais (2 e 4) |
| G-11 | Cancelar requisição substitui as observações (`cs:756`) | Perde informação | Não substituir: o motivo vai para `motivo_fim` |
| G-12 | Cancelar pedido vindo de requisição deixa-a CONVERTIDA para sempre | Requisição perdida | P (documentar) |
| G-13 | Requisição EM_APROVACAO não se cancela; aprovador desactivado ou sem `compras:aprovacao:decidir` (o OPERADOR pode ser escolhido, `procurarAprovadores`) | Requisição presa | D: só aceitar aprovadores com a permissão; permitir cancelar EM_APROVACAO |
| G-14 | Submeter, cancelar, editar e as mudanças de estado lêem sem tranca | Duas submissões duplicam aprovações; ver também N-3 e N-4 | Trancar a linha |
| G-15 | `saldoDevedor`, `totalCompras`, `ultimaCompra` do fornecedor nunca são escritos; `limiteCredito` e `status` SUSPENSO/INATIVO não são verificados | Ecrãs mostram sempre 0; pede-se a fornecedor suspenso | Não portar as colunas; D: recusar fornecedor inactivo em novos documentos (não na recepção nem no pagamento) |
| G-16 | Data de recepção e de pagamento sem limite (futura, ou anterior ao pedido/emissão); o stock entra «agora» e o lançamento na data dada | Stock e razão em meses diferentes (ADR-0042, risco) | D: recusar futura e anterior ao documento de origem |
| G-17 | `total` do pedido arredonda base+IVA juntos; a dívida arredonda em separado | Com quantidades fraccionárias, Σ CP pode diferir 0,01 do total | P e documentar |
| G-18 | A nota de crédito de fornecedor que a mensagem manda registar não existe (colunas sem escritor; no ADR-0039 a §2 é sobre notas de débito, e a de crédito é a questão em aberto 4) | Dívida de recepção errada não tem correcção; não há devolução a fornecedor | Ver dúvida 3 |
| G-19 | MAIORIA com 2 aprovadores aprova com 1 | Surpreende | P |

## 3. Fronteiras

**Compras** (pacote `compras`, dono em `DonosDasTabelasTest`): circuitos, níveis, aprovadores, aprovações, requisição, cotação (e convidados, itens, respostas), pedido, recepção.
**Núcleo**: fornecedor (existe), conta a pagar e pagamento (novos), lançamentos, séries, taxas, contas bancárias.
**Inventário**: armazém, saldo, movimento.

Falta ao **Núcleo**:
1. Tabelas `conta_pagar`, `pagamento_fornecedor`; operações e ecrãs próprios (funcionam sem COMPRAS).
2. `ContasAPagar.reconhecer(origemTipo, origemId, fornecedor, data, vencimento, base, iva, taxa, descricao, autor)` — numera, grava, lança; devolve id, número e lançamento. `conta_pagar` guarda `origem_tipo`/`origem_id` (único), sem FK para Compras. A recusa de cancelar decide-se por ter origem.
3. `Fornecedores` público: `obter/exigir(id)` → nome, NUIT, dias de pagamento, activo.
4. `Series.Tipo`: REQUISICAO_COMPRA, COTACAO, PEDIDO_COMPRA, CONTA_PAGAR, PAGAMENTO; alterar o CHECK de `serie_documento`; isentar da regra de datas (C-62). Entram no Registo externo, sem hash.
5. Já há: diários CP/CX/BN; contas 111, 121, 211, 421, 44311-3, 44321-3 (V6); `Lancamentos.registar/estornar/aceita`; `Gaveta.Movimento.PAGAMENTO`; `ContasBancarias`; `TaxasDeIva`; `Produtos.obter(ids, data)`/`trancar`; permissões (V4).

Falta ao **Inventário**: `Stock.entrarDaRecepcao(recepcao, armazem, linhas(produto, qtd, custo), autor)` (ignora produtos sem stock, exige transacção, armazém activo); razão `RecebimentoCompra` e alterar os CHECK de `movimento_stock` (`documento_tipo`, `documento_id`, `custo_unitario`, V10). `Stock.trancar(armazem, produtos)` serve com um armazém por recepção.

Falta à **Identidade** (contratos): nomes de utilizadores e lista de activos com uma dada permissão (solicitante, responsável, aprovadores). Hoje `UtilizadoresActivos` só conta.
**Compras** tem de implementar `contratos.UsoDoModulo` e a secção de diagnóstico (Inventário, Caixa, POS e Faturação têm `UsoDoModulo`; nenhum módulo vendido tem secção de diagnóstico, por isso não é obrigatória).

**Para o fecho de períodos** (futuro): todos os escritos passam por `Lancamentos.registar`, por isso a recusa `PERIODO_FECHADO` fica no Núcleo; Compras não precisa de nada além de datar bem (G-16). Ordem gespro: pedido → série → período → diário.
**Para o custo das vendas** (inventario.md I-57…I-69): o Inventário define uma interface e Compras implementa-a: por produto, `Σ aceite` e `Σ aceite × (q×p − d)/q` das recepções com **data** no período, sem IVA, arredondado a 2 casas por produto depois da soma (I-58). As compras do período são o saldo de 211 (I-65), que inclui CP manuais sem quantidades e difere em cêntimos do valor por produto (arredondamentos diferentes): a diferença vai para o CMV. Guardar já a data da recepção separada do instante de registo (as duas caem em períodos diferentes, ADR-0042).

## 4. Permissões e ecrãs

(`rbac:405-575`; LEITURA = sufixos de leitura)

| Permissão | ADMIN | GESTOR | FINANCEIRO | OPERADOR | LEITURA |
|---|---|---|---|---|---|
| compras:ver, fornecedores:ver | ✓ | ✓ | ✓ | ✓ | ✓ |
| compras:requisicao:criar/editar/submeter | ✓ | ✓ | – | ✓ | – |
| compras:requisicao:cancelar, aprovacao:decidir | ✓ | ✓ | – | – | – |
| compras:cotacao:* , pedido:*, configurar | ✓ | ✓ | – | – | – |
| compras:recebimento:registar | ✓ | ✓ | – | ✓ | – |
| compras:conta-pagar:criar/cancelar, pagamento:registar | ✓ | ✓ | ✓ | – | – |

Confirmar e em trânsito usam `pedido:enviar`; fechar em falta usa `pedido:cancelar`. `compras:criar/editar/aprovar/receber/anular` existem e nada as usa. Contas a pagar lêem-se com `fornecedores:ver` (`fornecedores/layout.tsx:5`, `permissoes-rotas.ts:19`). Nota: o OPERADOR, ao receber, gera dívida sem ter permissão de contas a pagar (é o gespro). Pesquisas funcionam em Leitura. Em Java já estão em V4; confirmar a matriz por teste.

| Ecrã (gespro) | Mostra |
|---|---|
| Painel Compras | KPIs: requisições abertas, pedidos em andamento, fornecedores activos; atalhos |
| Requisições (lista, nova, detalhe, editar, rejeitar, converter) | KPIs total/pendentes/aprovadas/valor; estado, prioridade; dados, itens, aprovações, histórico |
| Cotações (lista, nova, detalhe, resposta, adjudicar) | KPIs total/em aberto/com resposta/adjudicadas; validade, nº respostas, vencedor, fornecedores, itens com preços |
| Pedidos (lista, novo, detalhe, receber, cancelar, fechar) | KPIs total/andamento/recebidos/valor; fornecedor, entrega, condições, requisição, cotação, motivo do fecho, itens; um botão para o passo seguinte |
| Recepção (formulário) | data, guia, um destino, quantidade por item em falta; **não tem rejeitada** (a UI envia aceite = recebida) |
| Circuitos de aprovação (lista, novo, editar) | tipo, activo, níveis, bandas, quórum, aprovadores |
| Contas a pagar (Núcleo: lista, nova, detalhe, pagar, cancelar) | KPIs total/a pagar/vencidas/liquidadas; emissão, vencimento, original/pago/restante, origem, pagamentos |

Interface: acrescentar a recepção com rejeitado e motivo (o contrato já o tem), a data e nº do documento, e a antiguidade.

## 5. Proposta

**Substituída por `../contratos/`** no que toca a tabelas, operações, trancas e erros; fica o raciocínio.

**Tabelas.** Compras: `circuito_aprovacao` (único activo por tipo), `circuito_nivel`, `circuito_aprovador`, `aprovacao_compra` (XOR requisição/pedido), `requisicao_compra`(+`_item`), `cotacao`(+`_item`, `_fornecedor`, `_resposta`), `pedido_compra`(+`_item`), `recepcao_compra`(+`_item`; só acréscimos, por trigger). Núcleo: `conta_pagar` (valor original e bloco fiscal imutáveis; cancelamento com motivo e estorno; `conta_gasto`, `origem_tipo`, `origem_id`), `pagamento_fornecedor` (só acréscimos). Sem coluna de estado PAGA/VENCIDA: calcula-se. Dinheiro numeric(18,2), quantidades (18,4), taxas (9,6).

**Operações HTTP** (C=CONSULTA, E=ESCRITA, M=EMISSAO, porque numera; ids de documentos vêm do Posto):
- `/compras/circuitos` GET C, POST E, PUT E, POST …/desactivar E; `/compras/aprovadores` C
- `/compras/requisicoes` GET C, POST M, GET/PUT, …/submeter E, …/cancelar E, …/decisao E
- `/compras/cotacoes` GET C, POST M, GET, …/enviar E, …/respostas E, …/adjudicar E, …/cancelar E
- `/compras/pedidos` GET C, POST M, GET/PUT, …/enviar, /confirmar, /em-transito, /cancelar, /fechar-em-falta, /decisao E; `/compras/requisicoes/{id}/converter` M
- `/compras/pedidos/{id}/recepcoes` GET C, POST M
- `/contas-a-pagar` GET C, POST M, GET, …/cancelar E, …/pagamentos POST M; `/contas-a-pagar/antiguidade` C
Exportações CSV das listas, para Leitura.

**Ordem das trancas** (encaixa em servidor.md): 1) advisory pelo id do Posto `conversao:`, `recepcao:`, `conta-pagar:`, `pagamento:`; 2) requisição → cotação → pedido → conta a pagar (`FOR NO KEY UPDATE`), e `nucleo:taxas` quando se lê taxa (criar/converter pedido, CP manual); 3) sessão de caixa (`exigirAbertaComSaldo`); 4) produtos `FOR SHARE`, depois saldos todos de uma vez; 5) séries: REQUISICAO, COTACAO, PEDIDO, CONTA_PAGAR, PAGAMENTO (nenhuma operação usa mais de uma); 6) diários: CP, CX, BN (nenhuma usa mais de um).

**Cenário de paridade.** Fornecedores F1, F2; A (16%, stock), B (isento, stock), serviço sem produto; armazém único; saldo inicial 0.
**Feito e corrido** (ramo `pista/fase4/paridade-compras`); os números dos passos 3 a 7 bateram à primeira. O que lá está vale mais do que esta lista.
1. Circuito de requisição: nível 1 0–100000 QUALQUER_UM, nível 2 1000,01–100000 TODOS (com bandas disjuntas nunca há dois níveis seguidos). Requisição abaixo e acima; uma rejeitada.
2. Cotação a F1 e F2, duas respostas, adjudica F1; converte, com preços cotados = estimados (para a comparação não depender de G-1) e um segundo caso com preços diferentes como `diferenca`.
3. Pedido: A 10 × 100,00 desc. 50,00 16%; B 3 × 33,33 0%; serviço 1 × 500,00 16%. Esperado: subtotal 1599,99; desconto 50,00; IVA 232,00; total 1781,99.
4. Recepção 1: A recebida 4, aceite 3, rejeitada 1; B 1 → base 318,33, IVA 45,60, CP 363,93; estado COM_DIVERGENCIA.
5. Recepção 2: A 3 → 285,00 + 45,60 = 330,60.
6. Recepção 3: A 4, B 2, serviço 1 → 946,66 + 140,80 = 1087,46. Σ = 1781,99; A=10, B=3; pedido RECEBIDO_TOTAL.
7. Arredondamento: 3 × 33,33 desc. 1,00 16%, três recepções de 1 → bases 33,00 / 32,99 / 33,00; IVA 5,28 / 5,28 / 5,28.
8. Pedido fechado em falta após uma recepção parcial; recepção só com rejeitados; linha com desconto 100% (stock, sem CP).
9. CP manual de 1160,00 com tipo OUTROS_BENS_SERVICOS e número de documento (D gasto 1000, D 44323 160, C 421) e cancelamento (estorno); CP manual sem IVA.
10. Pagamentos: parcial por transferência, resto por M-Pesa, um em numerário com caixa aberto; excesso recusado.
11. Recusas (só o código): excesso de quantidade, cancelar CP de recepção, CP com pedido, adjudicar sem resposta.
Comparar: estados, números, totais, cada lançamento (diário, conta, lado, valor, ordem), saldo de 421/211/44311/4432x/111/12x, saldos e movimentos de stock, valor/restante/vencimento das CP (vencimento é `diferenca`), movimento de caixa. Não há hashes em compras.

## 6. IVA a 5%

**O que o gespro faz (lido):** não aceita 5% nas linhas do pedido (`lib/iva.ts`, TAXAS_IVA = 0 e 0,16); produto com outra taxa dá `TAXA_IVA_PRODUTO_INVALIDA` na conversão. Nas recepções, **todo** o IVA, a qualquer taxa, vai para 44311 (não dedutível por falta de documento). A CP manual aceita qualquer `taxaIva` e, com `tipoAquisicao`, lança em 4432x. O apuramento só soma base dedutível a 16% (`apuramento-iva.service.ts:~732`) e, desde 2026-01, recusa o período com `PRORATA_NAO_SUPORTADO` se houver vendas com taxa ≠16% ou CP com taxa ∉ {0; 16%} (`~:400-465`).
**Fonte sobre a lei:** só o ADR-0034 do gespro, que cita a Lei n.º 10/2025 através de análises de consultoras e diz expressamente que o Boletim da República não foi lido. Não afirmo nada além disto. Atenção: o ADR diz «as **operações** à taxa reduzida não conferem direito à dedução», o que pode referir as **vendas** a 5% de quem as faz (pro rata sobre o IVA das suas compras) e não o IVA de 5% suportado numa compra. O `CLAUDE.md` do desktop mistura as duas leituras. O próprio ADR aponta para as vendas: o pro rata é problema «para qualquer tenant que preste serviços médicos, de educação…». O contabilista tem de dizer qual. O ADR está «Aceite», com a parte legal por conferir. O apuramento filtra as CP por `dataDocumento`: as de recepção nunca lá entram.
**Recomendo** (corrigido): (a) nas recepções, nada muda: 44311 para tudo; (b) **não** pôr `dedutivel` no pacote de taxas, como aqui se propunha: `taxas-v1.md` diz que todos os campos são obrigatórios, e a mudança obrigava o Licenciador; (c) **substituído pelo contrato** (`contratos/compras.md`, secção 6): numa conta à mão só se separa o IVA à taxa da categoria NORMAL, que fica em 44311 até o contabilista responder; o das outras vai ao gasto, e guardam-se os valores de cada taxa; (d) se a leitura correcta for a das vendas, tira-se a recusa e a regra passa a ser de pro rata, no apuramento. Dúvida 13.

## 7. Dúvidas, recomendações e o que custa desfazer

**1 a 9: aceites pelo utilizador em 2027-01-01.** A 9 espera pelo contabilista. A 6 assentava numa leitura incompleta (N-5: as linhas sem produto debitam Mercadorias): mantém-se, e a conta é a dúvida 10. As 10 a 16, da revisão, estão em `contratos/compras.md`, secção 9, por responder.

1. Portar os defeitos G-1, G-2, G-3 ou corrigir? **Corrigir**, como diferenças declaradas. G-2 e G-3 mudam dados gravados.
2. Registar a factura do fornecedor sobre uma dívida de recepção (reclassificar 44311 → 4432x)? **Não nesta entrega** (não existe no gespro), mas deixar colunas de documento preenchíveis uma única vez e dizê-lo em «o que falta para vender»: sem isso o cliente não deduz IVA das compras no razão.
3. Correcção de recepção errada / nota de crédito ou devolução a fornecedor? Não existe no gespro. **Não inventar agora**; declarar. É o primeiro pedido provável do piloto.
4. Anular pagamento? **Não** (paridade); `pagamento_fornecedor` só acréscimos, com anulação futura em tabela própria.
5. Aprovação da própria requisição: o gespro permite. **Manter** e documentar.
6. Um armazém por recepção; linhas sem produto recebem-se sem stock: **sim**.
7. Fornecedor extra (contactos, documentos, avaliações): **fora**.
8. Numerário: usar a sessão indicada pelo Posto e recusar sem saldo: **sim** (regras do Caixa já portado).
9. Confirmar com o contabilista: 211 cresce sem CMV até haver períodos e regularização (já declarado em paridade.md:59); o ADR-0042 está «Proposto».

**Difícil de desfazer:** tipos e prefixos de série (números emitidos); lançamentos (só por estorno); datas de vencimento e preços gravados; o modelo de uma CP por recepção com `origem_tipo/origem_id`; custo no movimento de stock (se não se gravar agora, perde-se).

**Riscos:** C-62 (regra de datas das séries); Núcleo com mais trabalho do que o quadro da fase 4 indica; alterar CHECKs em tabelas já migradas (teste de actualização); licença: com COMPRAS em Leitura as dívidas pagam-se (são do Núcleo) mas nada se recebe; numeração em `EMISSAO` bloqueia com o relógio atrasado.

**Divisão (2 executores no servidor + 1 interface).**
- Em série primeiro: migrações, OpenAPI, `ContasAPagar`, `Fornecedores`, `Stock.entrarDaRecepcao`, contratos de utilizadores, séries.
- Executor 1 (opus): `compras.pedidos` (pedido, recepção) + `nucleo.dividas` (contas a pagar, pagamentos).
- Executor 2 (sonnet): `compras.requisicoes` (circuitos, requisição, aprovação, cotação).
- Em série depois: conversão e aprovação de pedidos (cruzam os dois), paridade completa.
