# Regras: Caixa e POS (fase 2, primeira versão)

Fonte: gespro, commit `4362766`. As referências de código são relativas a `apps/erp/src/server/services/`, salvo as que começam por `lib/`, `app/`, `server/` (relativas a `apps/erp/src/`), `test/` ou `prisma/` (relativas a `apps/erp/`). «ADR-00NN» sem mais é sempre do gespro. Os testes foram lidos, não corridos.

Abreviaturas: `venda.service` = `comercial/venda.service.ts`; `caixa.service` = `financas/caixa.service.ts`; `faturacao.service` = `financas/faturacao.service.ts`.

Fora do âmbito: integração diferida (ADR-0057; aqui o lançamento é sempre imediato), comissões, confirmação de e-mail, `tenantId`. **Fronteiras com os outros relatórios:** saldos e movimentos de stock são de E1; nota de crédito, liquidação, compensação e recebimentos são de E3. Aqui só está o que o POS lhes pede.

---

## 1. Entidades e colunas

Schema: `prisma/schema/financas.prisma` (TerminalPOS 284, SessaoCaixa 299, MovimentoCaixa 328, ContaMeioPagamentoPOS 1141) e `prisma/schema/comercial.prisma` (SessaoPOS 322, Venda 348, ItemVenda 399, PagamentoVenda 424, HistoricoEstadoVenda 441, Devolucao 611, Troca 668).

### Necessárias

| Entidade | Colunas a portar | Notas |
| --- | --- | --- |
| TerminalPOS | codigo (único), nome, ativo | No gespro **nenhum serviço cria ou altera** um terminal (D-1). |
| SessaoCaixa | numero (único), terminal, responsavel, status, dataAbertura, dataFechamento, fundoInicial, fundoFinal, totalEntradas, totalSaidas, diferenca, observacoes | Dinheiro `numeric(18,2)`. Totais e diferença são nulos até ao fecho e ficam como fotografia. |
| MovimentoCaixa | sessao, tipo, valor `(18,2)`, descricao, documentoOrigem (id e tipo), responsavel, data | Só se acrescenta. O valor é sempre positivo; o sinal vem do tipo. |
| SessaoPOS | sessaoCaixa, vendedor, status, abertoEm, fechadoEm | O terminal obtém-se da sessão de caixa. |
| Venda | numero (único), cliente (nulo = Consumidor Final), vendedor, sessaoPOS, sessaoCaixa, dataVenda, status, subtotal, ivaTotal, total, fatura, chaveIdempotencia | |
| ItemVenda | produto, nome, quantidade, precoUnitario, desconto (**percentagem**), taxaIva, subtotal, iva, total, ordem | Quantidade a **4 casas**, não a 2 (D-9). |
| PagamentoVenda | tipo, valor (líquido de troco), troco, referencia (≤100) | Tipos: DINHEIRO, CARTAO, TRANSFERENCIA, MPESA, EMOLA, CREDITO. |

### Ficam de fora

| O quê | Porquê |
| --- | --- |
| `SessaoPOS.totalVendas`, `numeroPedidos` | Gravadas a 0 (`venda.service:1212-1213`) e nunca actualizadas. Derivam-se. |
| `Venda.descontoTotal` | Sempre 0 (`venda.service:578`). Deriva-se das linhas. |
| Estado SUSPENSA da SessaoPOS | Nenhum ecrã a usa e abre um defeito (D-6). |
| Tipo de movimento AJUSTE | Ninguém o escreve e os totais ignoram-no (D-8). |
| ContaMeioPagamentoPOS | Aponta para contas bancárias da Tesouraria, que não está nesta versão. Vale a conta por omissão, 121. |
| Variantes, vendedor escolhido pelo cliente, comissões, estado de integração | O terminal do gespro não usa variantes; o vendedor é quem tem a sessão. |
| Vendas suspensas («em espera») | **Não existem no gespro.** Só existe suspensão da *sessão*. |
| Estados de Venda além de CONCLUIDA, FATURADA e CANCELADA | Uma venda POS nunca chega aos outros. |

### Quem escreve cada coluna de decisão

| Coluna | Escritores |
| --- | --- |
| `SessaoCaixa.status` | `abrirSessao` (ABERTA), `fecharSessao` (FECHADA), `cancelarSessao` (CANCELADA): `caixa.service:97`, `:185`, `:259` |
| `SessaoPOS.status` | `abrir`, incluindo o fecho de órfãs (`venda.service:1157-1219`), `fechar` (1221), `suspender`/`retomar` (1257-1283) e o gancho do caixa (`comercial/sessao-pos-caixa.ts:17-55`) |
| `Venda.status` | `_criarEmTx` (CONCLUIDA ou FATURADA) e `anular` (CANCELADA). `transitar` recusa vendas com documento |
| `TerminalPOS.ativo` | **Nenhum serviço**: só testes e os dados de demonstração (`prisma/seed/demo-comercial-extra.ts:190`). É lido em `caixa.service:115` |
| `Cliente.status` (lido nas vendas a crédito) | Núcleo |

---

## 2. Regras

### Caixa

**C-1. Um caixa aberto por terminal**, seja de quem for. A linha do terminal é trancada (`FOR UPDATE`) antes de verificar. Terminal inexistente: não encontrado; inactivo: `TERMINAL_INATIVO`; ocupado: `TERMINAL_COM_SESSAO_ABERTA`. `caixa.service:110-126`.

**C-2.** O mesmo utilizador **pode** ter caixas abertos em terminais diferentes. Sem terminal, só um por utilizador (`SESSAO_JA_ABERTA`). `caixa.service:128-137`; teste `test/integration/pos-terminais-267.test.ts:184`, `:298`.

**C-3.** Fundo inicial ≥ 0, no máximo 2 casas. Abrir com 0 é válido. `lib/validations/caixa.ts:30-38`.

**C-4.** Abrir numera na série SESSAO_CAIXA (prefixo `CXS`), cria a sessão ABERTA e um movimento ABERTURA igual ao fundo, na mesma transacção. `caixa.service:141-165`; prefixo em `server/provisioning/tenant-bootstrap.ts:161`.

**C-5. ABERTURA e FECHAMENTO não contam para os totais.** Entradas = VENDA + RECEBIMENTO + REFORCO; saídas = SANGRIA + DEVOLUCAO + PAGAMENTO; saldo esperado = fundo inicial + entradas − saídas. Contar também a ABERTURA duplica o fundo; foi um defeito real (#91). `lib/caixa-movimentos.ts:10-41`.

**C-6.** Diferença = contado − esperado. Negativa quer dizer que falta dinheiro. Não há tolerância nem justificação obrigatória. `caixa.service:215`.

**C-7. Só quem abriu fecha ou cancela** (`SESSAO_CAIXA_DE_OUTRO_UTILIZADOR`). O fecho forçado por supervisor não existe; o comentário diz que «fica fora». `caixa.service:81-89`.

**C-8. Fechar**, por esta ordem: dono e transição; gancho do POS; `FOR UPDATE` na sessão; reler o estado; somar os movimentos; gravar FECHADA com a fotografia; movimento FECHAMENTO igual ao contado; auditoria. `caixa.service:185-253`. O estado relê-se **depois** da tranca.

**C-9. Cancelar** segue a mesma ordem, mas recusa se houver algum movimento além da ABERTURA (`CAIXA_COM_PENDENCIAS`). Motivo obrigatório, 1 a 500 caracteres, que substitui as observações. `caixa.service:259-310`; `lib/validations/caixa.ts:111`.

**C-10.** ABERTA → FECHADA ou CANCELADA, ambas terminais. Não se reabre um caixa. `financas/caixa.interface.ts:86`.

**C-11. Sangria e reforço:** valor > 0 com 2 casas, motivo de 1 a 255 caracteres, sessão ABERTA relida sob `FOR SHARE` (`SESSAO_CAIXA_FECHADA`). Não verificam o dono nem o saldo (D-5, D-7). `caixa.service:449-511`; `lib/validations/caixa.ts:88-106`.

**C-12.** Um movimento de caixa grava-se sempre na transacção de quem o origina, com o documento de origem. Movimentos não se alteram nem apagam. `caixa.service:568-607`.

**C-13.** Uma sessão aberta mostra totais derivados dos movimentos; uma fechada mostra a fotografia. `caixa.service:386`; teste `test/integration/caixa-totais-91-92.test.ts:194`, `:214`.

**C-14.** O operador conta por denominações: notas de 1000, 500, 200, 100, 50 e 20; moedas de 10, 5, 2 e 1. O servidor só recebe o total. O saldo esperado está visível durante a contagem. `app/(dashboard)/caixa/fechamento/_components/fechamento-wizard.tsx:44-55`.

### Gancho do fecho

**C-15.** O gancho é declarado do lado do Caixa e implementado do lado comercial; se não estiver registado, o fecho falha (`GANCHOS_FINANCAS_NAO_REGISTADOS`). `financas/ganchos.interface.ts:24-31`, `:70-83`.

**C-16.** O gancho corre na transacção do fecho: tranca por id todas as SessaoPOS não fechadas do caixa, recusa se houver venda PENDENTE (`SESSAO_COM_VENDAS_PENDENTES`) e fecha-as. Também no cancelamento. `comercial/sessao-pos-caixa.ts:17-55`. Na nossa versão não há vendas PENDENTES, por isso o gancho só tranca e fecha.

### Sessão POS

**P-1.** Abrir exige um caixa ABERTO e do próprio, e o período de hoje aberto (`PERIODO_FECHADO`; ainda não há fecho de períodos no Java). `venda.service:1157-1219`.

**P-2.** Uma sessão POS ABERTA por vendedor e terminal, com tranca consultiva por vendedor (`SESSAO_JA_ABERTA`). Sessões órfãs, cujo caixa já não está aberto, fecham-se ao abrir uma nova. `venda.service:1175-1199`.

**P-3.** O ecrã abre a sessão POS sozinho quando há caixa próprio aberto; sem ele, encaminha para a abertura do caixa. `app/(dashboard)/pos/page.tsx`.

**P-4. Toda a venda verifica as duas sessões, mesmo sem dinheiro**, sob `FOR SHARE`, SessaoPOS primeiro e SessaoCaixa depois. Recusas: `SESSAO_POS_FECHADA`, `SESSAO_POS_DE_OUTRO_UTILIZADOR`, `SESSAO_CAIXA_NAO_CORRESPONDE`, `SESSAO_CAIXA_FECHADA`, `SESSAO_CAIXA_DE_OUTRO_UTILIZADOR`. `comercial/sessao-pos-caixa.ts:67-109`.

### Contas da venda

**P-5. Por linha, meio para cima a 2 casas:** subtotal = r2(máx(q × preço × (1 − desc%/100), 0)); IVA = r2(subtotal já arredondado × taxa); total = soma dos dois. O documento **soma as linhas arredondadas**. `lib/vendas-totais.ts:45-51`.

**P-6.** O desconto do POS é uma **percentagem** por linha, de 0 a 100; na factura passa a **valor**: r2(q × preço − subtotal) se positivo, senão 0. `lib/vendas-totais.ts:62-65`; `venda.service:250-279`.

**P-7.** Não há desconto de documento, preços por cliente, promoções nem tabelas de preços no POS. O campo de desconto existe no serviço, mas **não no ecrã**.

**P-8. Uma linha a 0% recebe o motivo de isenção sozinha**, a partir do regime de IVA da empresa. O operador não o escreve. `faturacao.service:1028`; `lib/documents/fatura-model.ts:240` (#329). O motivo entra no hash, logo o texto tem de ser igual.

### Pagamentos

**P-9. Σ pagamentos = total, ao cêntimo** (`PAGAMENTOS_NAO_BATEM_TOTAL`). O valor de cada pagamento é **líquido de troco**; o troco é só informativo. `venda.service:364-372`.

**P-10.** Só o dinheiro dá troco. O excesso retira-se das linhas de dinheiro, da última para a primeira; as que ficam a zero desaparecem; o troco fica na última linha de dinheiro que sobra. Excesso sem dinheiro que chegue: recusa. **Isto corre só no cliente.** `lib/pos-pagamentos.ts:65-110`.

**P-11.** Não há arredondamento de numerário: paga-se ao cêntimo.

**P-12. Só a soma em DINHEIRO entra na gaveta**, num único movimento VENDA e só se for maior que zero. Uma venda só a cartão não cria movimento. `venda.service:686`; passo 11 da secção 3.

**P-13. Qualquer parte a CREDITO muda o documento inteiro:**

| Pagamentos | Documento | Série | Estado do documento | Venda |
| --- | --- | --- | --- | --- |
| Sem CREDITO | Factura-Recibo | FR | PAGA; vence no próprio dia | CONCLUIDA |
| Só CREDITO | Factura | FAT | EMITIDA | FATURADA |
| Misto com CREDITO | Factura | FAT | PARCIALMENTE_PAGA | FATURADA |

O vencimento da Factura é a emissão + diasPagamento × 24 h. `venda.service:385-393`, `:701-746`; `faturacao.service:1133`; ADR-0041.

**P-14.** Crédito exige cliente identificado (`CLIENTE_OBRIGATORIO_CREDITO`) e activo (`CLIENTE_NAO_ATIVO`). Exceder o limite de crédito só **avisa**, nunca bloqueia; limite 0 significa «sem limite». `venda.service:294-308`; `faturacao.service:986`.

**P-15. Sem cliente, factura-se ao Consumidor Final**, cliente técnico `CF-000000`, NUIT `999999999`, que não se edita nem desactiva (`CLIENTE_TECNICO_PROTEGIDO`). `Venda.cliente` fica nulo. `lib/consumidor-final.ts`; ADR-0041 §2. Se a Factura-Recibo a consumidor final é aceite pelo regime moçambicano está **por confirmar** no próprio ADR-0041 (linha 28).

### Venda

**P-16.** Data da venda e do documento = relógio do servidor; a do cliente é ignorada. `venda.service:359` (#731).

**P-17. Idempotência:** a mesma chave com o mesmo conteúdo devolve a venda existente; com outro conteúdo recusa (`CHAVE_IDEMPOTENCIA_REUTILIZADA`). Comparam-se cliente, origem, linhas e pagamentos, **não o troco**. Se a segunda chamada falhar por stock ou por chave repetida, volta a procurar a venda vencedora antes de recusar. `venda.service:378-381`, `:421-435`, `:445-484`.

**P-18.** O stock sai da localização indicada ou, por omissão, do primeiro armazém activo por data de criação (`LOCALIZACAO_NAO_ENCONTRADA`). Falta de stock recusa a venda inteira (`STOCK_INSUFICIENTE`, com o produto e o disponível). `venda.service:228-241`; `inventario/stock.service.ts:528-601`.

**P-19.** O número da venda (série VENDA, `VND`) pede-se só depois do stock e das validações, imediatamente antes do número do documento. `venda.service:701-746` (#754).

**P-20.** Uma venda com documento não muda de estado à mão (`VENDA_COM_DOCUMENTO`). `venda.service:748-852`.

### Anulação

**P-21. Anular emite uma nota de crédito total**; nunca altera a factura. Motivo obrigatório. Sem limite de tempo. `venda.service:865-1050`; ADR-0041.

**P-22.** Recusas, por ordem: `VENDA_JA_ANULADA`, `VENDA_DE_TROCA`, `VENDA_SEM_DOCUMENTO`, `VENDA_NAO_ANULAVEL`, `VENDA_COM_NOTA_CREDITO` (já há uma nota de crédito não cancelada), `SESSAO_CAIXA_NECESSARIA`.

**P-23. Devolve-se pelos meios originais.** A parte a crédito compensa-se na factura, sem lançamento de liquidação; a parte paga gera **um só** lançamento.

**P-24. O dinheiro sai do caixa aberto de quem anula**, não do da venda (#327). Sem dinheiro na venda, não é preciso caixa. `venda.service:926-934`, `:996`.

**P-25.** O stock reentra na localização de onde saiu, lida do movimento de saída da venda.

### Devolução e troca

**P-26. Devolução parcial:** PENDENTE → APROVADA ou REJEITADA; APROVADA → PROCESSADA. Processar emite a nota de crédito com o preço e a taxa da factura e repõe o stock. Com reembolso e sessão de caixa, sai dinheiro da gaveta; senão, a nota de crédito fica por liquidar. `comercial/devolucao.service.ts:429-521`, `:664-754`; `lib/state-machines.ts:143`.

**P-27.** Não se devolve mais do que o facturado menos o já creditado, por par (produto, preço líquido). `comercial/devolucao.service.ts:183-250`.

**P-28. Troca:** parte de uma devolução aprovada; um só artigo de substituição; nota de crédito + venda nova + Factura-Recibo; cobra-se ou devolve-se a diferença. Sem crédito (`TROCA_SEM_CREDITO`). `comercial/troca.service.ts:118-398`.

### Talão

**P-29. O talão não é documento fiscal**: diz «Talão de venda — não serve de factura.» e cita o número da factura. As linhas mostram o total da linha; o recebido mostrado é valor + troco. `lib/documents/talao-model.ts:54-79`. Não há registo de impressões nem «2.ª via»; é regra nova nossa.

---

## 3. Transacções e ordem das trancas

### Venda no gespro (uma transacção; `venda.service:486-692`)

Antes dela: totais, data, Σ pagamentos e idempotência. Depois:

1. SessaoPOS `FOR SHARE`, SessaoCaixa `FOR SHARE`, relidas.
2. Cliente a crédito.
3. Localização; saldos de stock trancados todos de uma vez, ordenados; saída por linha.
4. Insere Venda, linhas e pagamentos com número provisório; histórico.
5. Validações do documento, período `FOR SHARE` e contas do lançamento.
6. Número da VENDA.
7. Número da FATURA_RECIBO ou FATURA; hash; insere a factura.
8. Lançamento no diário de Vendas.
9. Actualiza a Venda com o número e a factura.
10. Aviso de limite de crédito.
11. Movimento de caixa VENDA.

### Anulação no gespro

Venda → Fatura → saldos → série NOTA_CREDITO → diário VENDAS → diário CAIXA ou BANCO → SessaoCaixa `FOR SHARE` (**em último**) → entrada de stock → estado da venda.

### Ordem proposta para o Java

`docs/contratos/servidor.md:80` fixa: tranca consultiva da fatura → série → diário. Estende-se assim:

1. Tranca consultiva `venda:<id>` (o Posto escolhe o id, como na fatura; substitui a `chaveIdempotencia`).
2. Devolução → Venda (`FOR UPDATE`, só para anular ou devolver) → tranca consultiva `fatura:<id>`.
3. SessaoPOS `FOR SHARE` → SessaoCaixa `FOR SHARE`.
4. Saldos de stock, todos juntos, por (produto, localização).
5. Séries: VENDA → NOTA_CREDITO → FATURA ou FATURA_RECIBO → TROCA.
6. Diários: VD → CX → BN.

**Diferença deliberada:** na anulação e na devolução, a SessaoCaixa tranca-se no passo 3 e não no fim. No gespro o fim é seguro porque quem fecha o caixa não espera por mais nada. Se um dia o fecho lançar a diferença (SessaoCaixa → diário), a ordem do gespro dava impasse.

**Fecho:** SessaoPOS `FOR UPDATE` (gancho) → SessaoCaixa `FOR UPDATE` → reler. O caixa não pode trancar a sua linha antes de chamar o gancho: as vendas trancam SessaoPOS primeiro.

**Abertura do caixa:** terminal `FOR UPDATE` → série SESSAO_CAIXA → inserir.

Consequências para o contrato:

- `Faturas.emitir` numera logo que valida. O POS precisa de pedir o número da venda entre as validações e o número da factura. Proposta: Faturação publica `preparar(...)` (valida tudo, não tranca séries) e `emitir(preparado, ...)`.
- A `fatura` não sofre `UPDATE`. A venda insere-se por isso **depois** da factura, já com o número final. Os movimentos de stock podem apontar para o id da venda, que é conhecido desde o início.
- Pago, parcialmente pago e em dívida têm de ser derivados.

---

## 4. Lançamentos contabilísticos

Só há lançamentos da venda e da nota de crédito. **Abertura, sangria, reforço, fecho e diferença não lançam nada; o custo das vendas também não** (ADR-0041, ADR-0042).

### Venda (`faturacao.service:349-396`)

Diário VENDAS (no Java, `VD`), origem VENDA, documento `Fatura`, histórico `Venda POS <número da venda>`.

| Lado | Conta | Valor | Histórico da partida |
| --- | --- | --- | --- |
| D, **uma por linha de pagamento** | DINHEIRO 111; CARTAO, TRANSFERENCIA, MPESA, EMOLA 121; CREDITO 411 | valor do pagamento | `<n> — recebimento (<TIPO>)` |
| C, por conta de vendas | 711 por omissão | Σ subtotal | `<n> — receita de vendas` |
| C, se > 0 | 44331 | Σ IVA | `<n> — IVA liquidado` |

Uma Factura emitida pelo POS a crédito usa **este** lançamento, com o histórico da venda, e não o da factura a crédito da fase 1 (`Fatura <n>`).

### Nota de crédito (`faturacao.service:290-328`)

Diário VENDAS, histórico `Nota de crédito <n>`: D 711 subtotal; C 411 total; D 44331 IVA, se > 0; por esta ordem.

### Liquidação da nota de crédito (`faturacao.service:1899-2194`)

D 411 pela parte paga; C nas contas originais, agrupadas por conta. Origem PAGAMENTO, documento NotaCredito. Diário CAIXA se houver 111 nos créditos, senão BANCO. A parte a crédito não lança.

### Efeitos

| Operação | 111 | 121 | 411 | 711 | 44331 |
| --- | --- | --- | --- | --- | --- |
| Venda 1160 a dinheiro | D 1160 | | | C 1000 | C 160 |
| Venda 1160: 160 dinheiro + 1000 crédito | D 160 | | D 1000 | C 1000 | C 160 |
| Anulação da anterior: nota de crédito | | | C 1160 | D 1000 | D 160 |
| Anulação da anterior: liquidação | C 160 | | D 160 | | |

---

## 5. Permissões e códigos de erro

As permissões já estão na migração V4 do Java, com os papéis do gespro.

| Operação | Permissão | Classe proposta | ADMIN, GESTOR | FINANCEIRO | OPERADOR |
| --- | --- | --- | --- | --- | --- |
| Ver caixa | `caixa:leitura` | CONSULTA | sim | sim | sim (LEITURA também) |
| Abrir caixa | `caixa:abertura` | ESCRITA | sim | sim | sim |
| Fechar caixa | `caixa:fecho` | ENCERRAMENTO | sim | sim | sim |
| Cancelar caixa | `caixa:cancelar` | ENCERRAMENTO | sim | sim | não |
| Sangria, reforço | `caixa:sangria`, `caixa:reforco` | ESCRITA | sim | sim | sim |
| Vender, abrir sessão POS | `pos:operar` | EMISSAO, ESCRITA | sim | **não** | sim |
| Anular venda | `vendas:cancelar` | EMISSAO | sim | não | **não** |
| Criar, aprovar, processar devolução | `vendas:devolucoes:*` | ESCRITA; processar é EMISSAO | sim | só ver | só ver |
| Trocar | `vendas:trocas:criar` | EMISSAO | sim | só ver | só ver |

- Anular exige ainda `caixa:operar` se a venda teve dinheiro e `financas:banca:escrita` se teve cartão, transferência ou carteira móvel; senão `MEIO_PAGAMENTO_SEM_PERMISSAO`. `server/actions/vendas.actions.ts:103-128`. O PIN do supervisor tem de satisfazer **as mesmas** permissões.
- Não há uso encontrado para `caixa:abrir`, `caixa:fechar` e `caixa:anular_transacao` em `server/actions`, `app` e `lib`: não criar regras sobre elas. `caixa:ver` só abre as páginas de `/caixa` (`lib/permissoes-rotas.ts:36`).
- **Leitura:** no gespro, a Leitura de toda a conta impede o fecho do caixa (`server/safe-action.ts:184-206`). No Java, ENCERRAMENTO passa. É uma diferença deliberada. Uma sangria é recusada em Leitura; o dinheiro retira-se depois do fecho. O gancho tem de correr mesmo com VENDAS_POS desligado ou sem direito.

Códigos novos para `CodigoErro`: 

- **Caixa:** `TERMINAL_INATIVO`, `TERMINAL_COM_SESSAO_ABERTA`, `SESSAO_JA_ABERTA`, `SESSAO_CAIXA_DE_OUTRO_UTILIZADOR`, `SESSAO_CAIXA_FECHADA`, `CAIXA_COM_PENDENCIAS`, `SESSAO_CAIXA_NECESSARIA`.
- **Sessão POS:** `SESSAO_POS_FECHADA`, `SESSAO_POS_DE_OUTRO_UTILIZADOR`, `SESSAO_CAIXA_NAO_CORRESPONDE`.
- **Venda:** `PAGAMENTOS_NAO_BATEM_TOTAL`, `CLIENTE_OBRIGATORIO_CREDITO`, `STOCK_INSUFICIENTE` (E1), `LOCALIZACAO_NAO_ENCONTRADA` (E1), `VENDA_JA_REGISTADA` (o equivalente de `CHAVE_IDEMPOTENCIA_REUTILIZADA`, no estilo de `FATURA_JA_EMITIDA`), `CLIENTE_TECNICO_PROTEGIDO`.
- **Anulação:** `MOTIVO_OBRIGATORIO`, `VENDA_JA_ANULADA`, `VENDA_COM_NOTA_CREDITO`, `MEIO_PAGAMENTO_SEM_PERMISSAO`. `VENDA_DE_TROCA` só com trocas.

Não são precisos: `VENDA_SEM_DOCUMENTO` (no Java toda a venda tem documento, por `NOT NULL`), `SESSAO_COM_VENDAS_PENDENTES`, `GANCHOS_FINANCAS_NAO_REGISTADOS`, `EMAIL_POR_CONFIRMAR_EMISSAO`.

---

## 6. Casos-limite e testes existentes

Testes em `test/integration/`, salvo indicação.

| Caso | Teste |
| --- | --- |
| Duas aberturas em simultâneo no mesmo terminal: passa uma | `pos-terminais-267.test.ts:247` |
| Fecho e cancelamento por outra pessoa recusados | `pos-terminais-267.test.ts:408`, `:438` |
| Fundo conta uma vez; diferença 0 com 1000 + 300 | `caixa-totais-91-92.test.ts:131`; `src/lib/__tests__/caixa-movimentos.test.ts:36-114` |
| Todos os tipos de movimento: diferença −15 | `caixa-totais-91-92.test.ts:147` |
| Dois fechos concorrentes; movimento por confirmar durante o fecho; sangria durante o fecho | `caixa-fecho-tranca-558.test.ts:130`, `:141`, `:197` |
| O fecho fecha todas as sessões POS e só as desse caixa | `caixa-sessoes-pos-orfas-270.test.ts:181-333` |
| Sessão POS fechada, alheia, órfã ou de outro caixa | `venda-pos-sessao-730.test.ts:207-245` |
| Fecho contra venda a cartão, pelas duas ordens | `venda-pos-sessao-730.test.ts:264`, `:292` |
| Duplo clique a abrir a sessão POS | `sessao-pos-abertura-tranca-788.test.ts:128` |
| **1,5 × 10,01 = 15,015 → 15,02**, IVA 2,40, total 17,42 | `venda-pos-documento.test.ts:379` |
| **3 × 33,33 − 10%** = 89,99; IVA 14,40; total 104,39 | `src/lib/__tests__/vendas-totais.test.ts:40` |
| O IVA é a soma das linhas arredondadas | `src/lib/__tests__/vendas-totais.test.ts:51` |
| Desconto de 100% e IVA a 0% dão zero | `src/lib/__tests__/vendas-totais.test.ts:68` |
| Troco só em dinheiro; excesso recusado | `src/lib/__tests__/pos-pagamentos-128.test.ts:95-225` |
| Cartão 100 + dinheiro 100 recebido: a gaveta recebe 85,60 | `pos-multi-pagamento-128.test.ts:157` |
| O servidor recusa pagamentos em bruto | `pos-multi-pagamento-128.test.ts:221` |
| Só crédito e misto com crédito | `venda-pos-credito.test.ts:323`, `:349` |
| Falha no lançamento desfaz tudo, incluindo números | `venda-pos-documento.test.ts:413` |
| Quatro chamadas iguais em simultâneo: uma venda | `venda-pos-idempotencia-conteudo.test.ts:287` |
| Só o troco muda: devolve a existente | `venda-pos-idempotencia-conteudo.test.ts:262` |
| Última unidade: mesma chave contra chave diferente | `venda-numero-tarde-754.test.ts:243-257` |
| Uma venda parada no stock não tranca séries | `venda-numero-tarde-754.test.ts:74` |
| Anulação a dinheiro, a cartão, mista e a crédito | `venda-pos-anulacao.test.ts:386-402`; `venda-pos-anulacao-credito-322.test.ts:453-475` |
| Anular no dia seguinte e por outra pessoa | `venda-pos-anular-dia-seguinte-327.test.ts:223-331` |
| A dívida já foi paga em parte: `NC_COMPENSACAO_EXCEDE_SALDO` | `venda-pos-anulacao-credito-322.test.ts:503` |
| Devolver acima do facturado; dois preços do mesmo produto | `devolucao-factura-562.test.ts:242-308` |
| Troca mais cara, igual e mais barata | `devolucao-troca-documento.test.ts:473`, `:500`; `devolucao-troca-documento-2.test.ts:264` |

Lançamento, em unidade: `financas/__tests__/lancamento-venda-pos.test.ts:59-216`.

**Armadilha no Java actual:** `LinhaDeFatura.calcular` recusa quando q × preço − desconto é negativo. 1,5 × 10,01 com 100% de desconto dá bruto 15,015 e desconto em valor 15,02, logo base −0,005. O gespro limita a zero; o Java recusaria com `DESCONTO_EXCEDE_A_LINHA`. O POS tem de entregar a linha com o subtotal já calculado, ou a regra de limitar a zero passa para `LinhaDeFatura`.

Sem teste encontrado nas listas que li: caixa sem terminal aberto duas vezes em simultâneo, sangria acima do saldo, reembolso em dinheiro de factura a crédito por pagar, pagamento com mais de 2 casas.

---

## 7. Defeitos e regras duvidosas no TypeScript

Nenhum foi reproduzido: são conclusões da leitura do código. Os que mudam o resultado têm de entrar em `docs/contratos/paridade.md`.

| # | Defeito | Prova | Proposta no Java |
| --- | --- | --- | --- |
| D-1 | Terminais sem escritor em produção, e o ecrã de abertura nunca envia o terminal | `caixa.service:111`; `prisma/seed/demo-comercial-extra.ts:190`; `app/(dashboard)/caixa/abertura/_components/abertura-wizard.tsx` | Criar a gestão de terminais; terminal obrigatório |
| D-2 | Abrir sem terminal tem uma corrida: verifica sem tranca exclusiva | `caixa.service:128-137` | Desaparece com terminal obrigatório; índice único parcial |
| D-3 | Com vários caixas abertos, a anulação escolhe um qualquer (`findFirst` sem ordem) | `financas/meio-pagamento.service.ts:71-74`; `caixa.service:321` | O pedido indica o caixa |
| D-4 | Fechar, suspender e retomar a sessão POS sem verificar o dono | `venda.service:1221-1283` | Verificar |
| D-5 | Sangria, reforço, devolução e troca aceitam o caixa de outra pessoa; devolução e troca não exigem `caixa:operar` | `caixa.service:449-607`; `comercial/devolucao.service.ts:718-740` | Verificar dono e permissão |
| D-6 | Abrir ignora sessões SUSPENSAS; retomar depois dá duas ABERTAS | `venda.service:1175-1199` | Não portar a suspensão |
| D-7 | Sangria acima do que há: o saldo esperado fica negativo | `caixa.service:449-479` | Recusar; ver Q-4 |
| D-8 | AJUSTE é descrito como a forma de corrigir erros, mas os totais ignoram-no | `financas/caixa.interface.ts:164`; `lib/caixa-movimentos.ts` | Não portar |
| D-9 | Quantidade a 2 casas na venda e no stock, a 4 na linha da factura. Vender 1,255 a 10,00: factura 14,56; a nota de crédito da anulação leva 1,26 na quantidade. O saldo e o movimento de stock arredondam em separado e podem divergir 0,01 | `comercial.prisma:399`; `inventario.prisma:250`, `:317`; `venda.service`, linhas da nota de crédito | 4 casas em todo o lado (com E1) |
| D-10 | O servidor aceita do cliente o preço, a taxa, o nome e o desconto, sem comparar com o produto nem exigir permissão | `lib/validations/vendas.ts:55-138` | Ler do produto; ver Q-3 |
| D-11 | Pagamentos sem limite de 2 casas: 0,005 + 0,995 = 1 passa a soma e desequilibra o lançamento | `lib/validations/vendas.ts`; `venda.service:364-372` | Validar 2 casas |
| D-12 | O troco não é validado: qualquer valor, em qualquer meio, e sai no talão | `venda.service:364-372` | Aceitar só em DINHEIRO; o servidor calcula-o do recebido |
| D-13 | Venda de total zero é impossível: exige um pagamento > 0 | `lib/validations/vendas.ts` | Manter |
| D-14 | Devolução com reembolso em dinheiro de uma factura a crédito por pagar entrega dinheiro nunca recebido, e a dívida mantém-se | `comercial/devolucao.service.ts:718-740` | Limitar ao que foi pago; o resto compensa a dívida (E3) |
| D-15 | A contagem do fecho não tem centavos, mas as vendas sim: diferenças sistemáticas | `fechamento-wizard.tsx:44-55` | Incluir a moeda de 50 centavos e permitir escrever o total |
| D-16 | A conta 111 afasta-se da gaveta: sangria, reforço e diferença não lançam | ADR-0041 §8-9 | Manter a paridade; ver Q-2 |
| D-17 | Vender a dinheiro a um cliente identificado é possível no serviço, mas não no ecrã, que só envia o cliente com crédito | `pos-terminal.tsx:335` | Permitir no ecrã: há quem peça factura com NUIT |
| D-18 | Cancelar o caixa apaga as observações da abertura | `caixa.service:259-310` | Coluna própria para o motivo |

---

## 8. Cenário de paridade proposto

Relógio fixo dos dois lados: o POS usa a hora do servidor e a data entra no hash. O Java tem um `Clock` que se substitui; no gespro é preciso fixar `Date`, ou ler as datas que gravou e repeti-las no Java.

Um operador, um terminal, regime de IVA normal. Produtos com stock 100: P1 a 10,01; P2 a 33,33; P3 a 500; P4 a 1000; P5 a 0,03, todos a 16%; P6 a 250, a 0%. Cliente K, activo, a 30 dias.

| # | Operação | Resultado esperado |
| --- | --- | --- |
| 1 | Abrir caixa, fundo 1000,00 | `CXS/…/000001` |
| 2 | 1,5 × P1; dinheiro, recebido 20,00 | 15,02 + 2,40 = **17,42**; troco 2,58; FR 1 |
| 3 | 3 × P2 com 10% + 1 × P6; cartão 200,00 e dinheiro recebido 160,00 | 339,99 + 14,40 = **354,39**; dinheiro 154,39; troco 5,61; FR 2; motivo de isenção automático |
| 4 | 2 × P3 ao cliente K; dinheiro 160,00 + crédito 1000,00 | **1160,00**; FAT 1, parcialmente paga; gaveta só 160,00 |
| 5 | 1 × P4; dinheiro 300,00 + M-Pesa 860,00 | **1160,00**; FR 3 |
| 6 | 3 × P1 + 3 × P5 + 1 × P5 em linhas separadas; dinheiro | 30,15 + 4,81 = **34,96** (IVA 4,80 + 0,01 + 0,00); FR 4 |
| 7 | Repetir o pedido da 6; repetir com outro conteúdo | A mesma venda; depois recusa |
| 8 | Recusas: Σ errada, stock insuficiente, crédito sem cliente | Nada gravado, nenhum número gasto |
| 9 | Sangria 500,00 e reforço 50,00 | Sem lançamento |
| 10 | Anular a venda 5 | NC 1; D 411 1160 / C 111 300, C 121 860; gaveta −300,00; stock reposto |
| 11 | Fechar com 916,70 contados | Entradas 716,77; saídas 800,00; esperado **916,77**; diferença **−0,07**; sessão POS fechada |
| 12 | Abrir de novo, fundo 200,00 | `CXS/…/000002` |
| 13 | Anular a venda 4 | NC 2; compensa 1000,00; D 411 160 / C 111 160; sai do caixa novo; a sessão 1 não muda |
| 14 | Fechar com 40,00 | Diferença 0,00 |

Saldos finais: 111 = 206,77 D; 121 = 200,00 D; 411 = 0,00; 711 = 385,16 C; 44331 = 21,61 C (406,77 de cada lado). Vendas `VND` 1 a 5. Calculados à mão a partir das regras; o gespro é que os confirma.

Comparar lançamentos partida a partida, saldos, números, hashes de FR e FAT, movimentos de caixa e de stock. Se houver devoluções, acrescentar uma devolução de 1 de 3 P2 da venda 3 (desconto repartido) e uma troca mais barata.

Fora do cenário, com teste próprio: 1,255 × 10,00 (D-9), IVA a 5% e fecho em Leitura.

---

## 9. Proposta de tabelas e endpoints

Estilo das migrações existentes: `uuid`, português singular, `text` com `CHECK`, `timestamptz`, `numeric(18,2)`.

### CAIXA

```sql
CREATE TABLE terminal_pos (
    id     uuid PRIMARY KEY,
    codigo text NOT NULL UNIQUE,
    nome   text NOT NULL,
    ativo  boolean NOT NULL DEFAULT true
);

CREATE TABLE sessao_caixa (
    id              uuid PRIMARY KEY,
    numero          text NOT NULL UNIQUE,
    terminal        uuid NOT NULL REFERENCES terminal_pos,
    responsavel     uuid NOT NULL REFERENCES utilizador,
    estado          text NOT NULL CHECK (estado IN ('ABERTA', 'FECHADA', 'CANCELADA')),
    aberta_em       timestamptz NOT NULL,
    terminada_em    timestamptz,
    terminada_por   uuid REFERENCES utilizador,
    fundo_inicial   numeric(18,2) NOT NULL CHECK (fundo_inicial >= 0),
    contado         numeric(18,2) CHECK (contado >= 0),
    total_entradas  numeric(18,2),
    total_saidas    numeric(18,2),
    diferenca       numeric(18,2),
    observacoes     text,
    motivo_cancelamento text,
    CHECK ((estado = 'ABERTA') = (terminada_em IS NULL)),
    CHECK ((estado = 'FECHADA') = (contado IS NOT NULL)),
    CHECK (diferenca = contado - (fundo_inicial + total_entradas - total_saidas))
);
CREATE UNIQUE INDEX sessao_caixa_aberta ON sessao_caixa (terminal) WHERE estado = 'ABERTA';

CREATE TABLE movimento_caixa (   -- só INSERT: gatilho recusar_alteracao()
    id             uuid PRIMARY KEY,
    sessao         uuid NOT NULL REFERENCES sessao_caixa,
    tipo           text NOT NULL CHECK (tipo IN ('ABERTURA', 'VENDA', 'RECEBIMENTO', 'REFORCO', 'SANGRIA', 'DEVOLUCAO', 'PAGAMENTO', 'FECHAMENTO')),
    valor          numeric(18,2) NOT NULL CHECK (valor > 0 OR (valor = 0 AND tipo IN ('ABERTURA', 'FECHAMENTO'))),
    descricao      text NOT NULL,
    documento_tipo text,
    documento_id   uuid,
    autor          uuid NOT NULL REFERENCES utilizador,
    registado_em   timestamptz NOT NULL
);
```

`RECEBIMENTO` e `PAGAMENTO` só entram se E3 os usar. As colunas nulas das restrições têm de se ler com cuidado: um `CHECK` com nulo passa, e por isso a ligação entre estado e contado está à parte.

### VENDAS_POS

```sql
CREATE TABLE sessao_pos (
    id           uuid PRIMARY KEY,
    sessao_caixa uuid NOT NULL REFERENCES sessao_caixa,
    operador     uuid NOT NULL REFERENCES utilizador,
    aberta_em    timestamptz NOT NULL,
    fechada_em   timestamptz           -- nula = aberta; não há terceiro estado
);
CREATE UNIQUE INDEX sessao_pos_aberta ON sessao_pos (sessao_caixa, operador) WHERE fechada_em IS NULL;

CREATE TABLE venda (                   -- imutável
    id            uuid PRIMARY KEY,    -- escolhido pelo Posto
    numero        text NOT NULL UNIQUE,
    sessao_pos    uuid NOT NULL REFERENCES sessao_pos,
    cliente       uuid REFERENCES cliente,   -- nulo: Consumidor Final
    fatura        uuid NOT NULL UNIQUE REFERENCES fatura,
    vendida_em    timestamptz NOT NULL,
    subtotal      numeric(18,2) NOT NULL,
    iva_total     numeric(18,2) NOT NULL,
    total         numeric(18,2) NOT NULL
);

CREATE TABLE venda_linha (             -- imutável
    venda uuid NOT NULL REFERENCES venda, ordem int NOT NULL,
    produto uuid NOT NULL REFERENCES produto, descricao text NOT NULL,
    quantidade numeric(18,4) NOT NULL CHECK (quantidade > 0),
    preco_unitario numeric(18,2) NOT NULL CHECK (preco_unitario >= 0),
    desconto_percentagem numeric(5,2) NOT NULL DEFAULT 0 CHECK (desconto_percentagem BETWEEN 0 AND 100),
    taxa_iva numeric(9,6) NOT NULL,
    subtotal numeric(18,2) NOT NULL, iva numeric(18,2) NOT NULL, total numeric(18,2) NOT NULL,
    PRIMARY KEY (venda, ordem)
);

CREATE TABLE venda_pagamento (         -- imutável
    venda uuid NOT NULL REFERENCES venda, ordem int NOT NULL,
    meio text NOT NULL CHECK (meio IN ('DINHEIRO', 'CARTAO', 'TRANSFERENCIA', 'MPESA', 'EMOLA', 'CREDITO')),
    valor numeric(18,2) NOT NULL CHECK (valor > 0),          -- líquido de troco
    troco numeric(18,2) NOT NULL DEFAULT 0 CHECK (troco >= 0 AND (troco = 0 OR meio = 'DINHEIRO')),
    referencia text,
    PRIMARY KEY (venda, ordem)
);

CREATE TABLE venda_anulacao (          -- imutável; a chave impede a segunda anulação
    venda uuid PRIMARY KEY REFERENCES venda,
    nota_credito uuid NOT NULL UNIQUE,  -- tabela de E3
    sessao_caixa uuid REFERENCES sessao_caixa,
    motivo text NOT NULL, autor uuid NOT NULL REFERENCES utilizador,
    aprovada_por uuid REFERENCES utilizador, anulada_em timestamptz NOT NULL
);
```

O estado da venda deriva-se: anulada se há `venda_anulacao`; FATURADA se tem pagamento CREDITO; senão CONCLUIDA. Assim não há coluna de estado sem escritor. O registo de impressões fica com a pista dos periféricos.

### Noutros módulos

- **Núcleo:** tipos de série `VENDA` (VND), `SESSAO_CAIXA` (CXS), `FATURA_RECIBO` (FR), `NOTA_CREDITO` (NC), que o `CHECK` da V5 hoje recusa; Consumidor Final protegido; PIN.
- **Faturação:** distinguir Factura de Factura-Recibo e guardar o recebido na emissão. Sem isso teria de ler a tabela de pagamentos do POS para saber a dívida. O vencimento da FR é o próprio dia.
- **Interfaces:** Caixa publica `registarMovimento`, `exigirAberta` (com tranca) e o gancho `AoTerminarCaixa`, que o POS implementa. Um teste confirma que há implementação registada, porque uma lista vazia passaria em silêncio. `UsoDoModulo` para CAIXA e VENDAS_POS.

### Endpoints

| Método e caminho | Operação |
| --- | --- |
| `GET, POST /api/v1/terminais-pos`, `PUT /{id}` | Gerir terminais (permissão nova, por exemplo `caixa:configurar`) |
| `GET /api/v1/caixa/sessoes`, `GET /{id}` | Listar e resumo com movimentos |
| `POST /api/v1/caixa/sessoes` | Abrir |
| `POST /api/v1/caixa/sessoes/{id}/sangrias`, `/reforcos` | Movimentos manuais, com id escolhido pelo Posto |
| `POST /api/v1/caixa/sessoes/{id}/fecho`, `/cancelamento` | Terminar |
| `POST /api/v1/pos/sessoes`, `POST /{id}/fecho` | Sessão POS |
| `GET /api/v1/pos/produtos?pesquisa=` | Nome, SKU ou código de barras, com disponível |
| `POST /api/v1/pos/vendas` | Vender |
| `GET /api/v1/pos/vendas`, `GET /{id}`, `GET /{id}/talao` | Consultar e dados do talão |
| `POST /api/v1/pos/vendas/{id}/anulacao` | Anular; com aprovação por PIN do supervisor |

---

## 10. Dúvidas

**Q-1. Vários operadores no mesmo caixa?** O CLAUDE.md quer troca de operador por PIN, mas o gespro só deixa vender quem abriu o caixa, e só há um caixa aberto por terminal. As duas regras juntas tornam a troca por PIN inútil.
*Recomendo:* caixa do terminal com um responsável, que o abre e fecha; cada operador vende nele com a sua sessão POS. Desaparece só a recusa `SESSAO_CAIXA_DE_OUTRO_UTILIZADOR` na venda. Contra: uma diferença deixa de ter um único culpado. Quem quiser gavetas pessoais usa um terminal por pessoa. **É decisão do dono do produto.**

**Q-2. Lançar sangria e diferença de caixa?** *Recomendo* não, na primeira versão: mantém a paridade. O relatório do fecho mostra-as e o contabilista lança-as à mão. Perguntar ao contabilista as contas a usar.

**Q-3. Preço e desconto no POS?** *Recomendo* que o servidor use sempre o preço e a taxa do produto, e que a primeira versão não tenha desconto no ecrã, como o gespro. Se for preciso, só com permissão própria ou PIN de supervisor. A coluna fica já na tabela.

**Q-4. Sangria acima do saldo esperado?** *Recomendo* recusar: não se tira dinheiro que não está lá. É diferença face ao gespro.

**Q-5. Fecho por supervisor?** Se o responsável faltar, o terminal fica preso. *Recomendo* permitir com uma permissão própria, gravando quem fechou (`terminada_por`).

**Q-6. Contagem cega?** *Recomendo* esconder o esperado até a contagem ser enviada. É só de ecrã e não muda contas.

**Q-7. Devoluções e trocas?** *Recomendo* anulação total e devolução parcial pela nota de crédito de E3; troca = devolução + venda nova, sem entidade própria. A devolução em dinheiro limita-se ao que foi pago (D-14).

**Q-8. Contas de cartão e carteiras?** Tudo na 121, como no gespro sem configuração. *Recomendo* manter; a separação chega com a Tesouraria.

**Q-9. Arredondar numerário?** *Recomendo* não: não existe no gespro. Se o piloto o pedir, exige uma conta para a diferença.

**Q-10. Vendas em espera?** Não existem no gespro. *Recomendo* deixar de fora; se fizerem falta, guardam-se só no Posto, sem número nem reserva de stock.

**Q-11. Factura-Recibo a consumidor final** com NUIT 999999999: por confirmar no gespro (ADR-0041, linha 28). *Recomendo* construir assim e juntar a pergunta às que vão à AT antes do piloto.
