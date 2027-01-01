# Regras: Faturação e Núcleo (fase 2, primeira versão)

Fonte: gespro no commit `4362766`, só leitura. Nada foi compilado nem testado: as regras foram lidas no código, e os testes citados foram lidos, não corridos.

**Caminhos.** Relativos a `gespro/apps/erp/src/`, salvo indicação.

| Abreviatura | Ficheiro |
| --- | --- |
| `FS` | `server/services/financas/faturacao.service.ts` |
| `CS` | `server/services/financas/contabilidade.service.ts` |
| `MP` | `server/services/financas/meio-pagamento.service.ts` |
| `IF` | `server/services/financas/integridade-fiscal.service.ts` |
| `FM` | `lib/documents/fatura-model.ts` |
| `VF` | `lib/validations/faturacao.ts` |
| `FOR` | `server/services/compras/fornecedor.service.ts` |
| `CP` | `server/services/compras/conta-pagar.service.ts` |
| `CLI` | `server/services/comercial/cliente.service.ts` |
| `t.u/` | `server/services/financas/__tests__/` |
| `t.i/` | `apps/erp/test/integration/` |

**Destino de cada regra:** *portar*, *diferença esperada* (entra em `docs/contratos/paridade.md`, com teste próprio) ou *fora* do âmbito. NC é nota de crédito, ND é nota de débito, FR é Factura-Recibo. «Por confirmar» quer dizer que não o consegui provar no código.

**Fronteiras.** Venda, anulação, devolução e caixa estão em `caixa-e-pos.md`; saldos e contagem em `inventario.md`. Aqui só aparece o que tocam nas notas e nos pagamentos.

---

## 1. Entidades e colunas

### Necessárias

O gespro altera a factura e as notas depois de emitidas (`status`, `totalPago`, `lancamentoId`). Aqui um documento emitido nunca sofre `UPDATE`, por isso essas colunas passam a tabelas só de acréscimos e o estado calcula-se.

| Entidade | Colunas (tipo) | Restrições | Origem |
| --- | --- | --- | --- |
| Factura (já existe) | falta distinguir FATURA de FATURA_RECIBO | o tipo vem da série | `prisma/schema/financas.prisma:903` |
| Nota de crédito | série, sequência, número; factura original; motivo; subtotal, IVA e total `numeric(18,2)`; data de emissão `timestamptz(3)`; observações; emitente e cliente congelados; hash; lançamento | factura obrigatória; motivo 1–500; total = subtotal + IVA | `financas.prisma:973` |
| Linha de nota de crédito | como `fatura_linha`, com `conta_vendas` | quantidade `numeric(18,4)`, taxa `numeric(9,6)`; isenta ⇔ tem motivo | `financas.prisma:1013` (não tem a conta) |
| Nota de débito | como a NC, com cliente, factura de referência opcional, natureza e conta creditada | natureza de 5 valores | `financas.prisma:1037` |
| Linha de nota de débito | como `fatura_linha`, sem conta de vendas (a conta é do documento) | idem | `financas.prisma:1083` |
| Recebimento | documento, valor `numeric(18,2)`, data, forma, conta bancária ou sessão de caixa, observações, lançamento, autor | valor > 0; NUMERARIO ⇔ sessão de caixa | **não existe no gespro** |
| Liquidação da NC | nota, forma (COMPENSACAO ou DEVOLUCAO), valor, data, meio, lançamento | compensação não tem lançamento | colunas da `NotaCredito` |
| Cancelamento da nota | nota, motivo 3–500, data, lançamento de estorno, autor | no máximo um por nota | colunas da nota |
| Conta bancária | nome, tipo (CORRENTE, POUPANCA, DEPOSITO_PRAZO, CARTEIRA_MOVEL), conta PGC, activa | conta que aceita lançamentos | `financas.prisma:823-867` |
| Cliente | acrescentar `limite_credito numeric(18,2)`, por omissão 0 | ≥ 0; 0 = sem limite | `prisma/schema/comercial.prisma:204` |
| Fornecedor | código, nome, tipo, NUIT, email, telefone, morada, dias de pagamento, activo | código e NUIT únicos | `FOR:147`; `lib/validations/fornecedores.ts:90` |
| Lançamento | acrescentar a ligação ao lançamento que estorna | no máximo um estorno por lançamento | `CS:1135-1283` |
| Auditoria | entidade, id, acção, operação, antes, depois, autor, momento | só acréscimos | `prisma/schema/auth.prisma:87-107` |
| Histórico do cliente | cliente, tipo, referência, descrição, valor, data, estado, autor | só acréscimos | `comercial.prisma:300` |

### Quem escreve cada coluna de estado, no gespro

| Coluna | Escritores |
| --- | --- |
| `Fatura.status` | emissão (`FS:1133`), pagamento (`FS:1471`), botão de vencidas (`FS:1530`), compensação (`FS:1834`). **`CANCELADA` e `RASCUNHO` não têm escritor.** |
| `Fatura.totalPago`, `dataPagamento` | emissão da FR, pagamento, compensação |
| `NotaCredito.status` | emissão (EMITIDA), liquidação (`FS:1899-1995`), cancelamento (`FS:2200-2281`). RASCUNHO, o valor por omissão, não se usa. |
| `NotaCredito.formaLiquidacao`, `dataLiquidacao`, `lancamentoLiquidacaoId` | só a liquidação |
| `NotaDebito.status` | emissão, liquidação (`FS:2496-2579`), cancelamento (`FS:2586-2652`) |
| `SerieDocumento.ativo` | gestão de séries (`FS:592-796`) |
| `PeriodoContabil.estado` | fecho (`CS:2328-2513`), reabertura (`CS:2521-2620`) |
| `Lancamento.estado` | criação e estorno (`CS:1272`) |
| `Cliente.status`, `deletedAt` | criação, edição, desactivação (`CLI:386-430`) |
| `Fornecedor.status`, `deletedAt` | criação, arquivo (`FOR:189`), reactivação (`FOR:195`) |
| `Fornecedor.saldoDevedor`, `totalCompras` | **só a criação, a zero** (`FOR:158-159`). Nenhum outro serviço os altera, mas são lidos em `FOR:101-102` e somados em `FOR:231`. |
| `AuditLog.ip` | **ninguém** no caminho transaccional (`server/db/auditoria-em-tx.ts:20-123`) |

### O que fica de fora, e porquê

| O quê | Porquê |
| --- | --- |
| `status`, `totalPago`, `dataPagamento`, `lancamentoId` mutáveis | Calculam-se; o documento é imutável |
| `moeda` | Só há MZN; no hash continua a entrar «MZN» |
| `descontoTotal` das notas | É sempre 0 (`FS:1663`, `:2370`) |
| `creditoUtilizadoMT` do cliente | Calcula-se (F-10) |
| `saldoDevedor`, `totalCompras`, avaliação, classificação, etiquetas e documentos do fornecedor | Sem escritor, ou só servem Compras |
| Conta a pagar e pagamento a fornecedores | Precisa do módulo Compras, que não se vende na primeira versão |
| Exercícios, períodos, fotografia do fecho, apuramento do IVA | Ver (d) |
| BI, segundo telefone, representante, etiquetas e várias moradas do cliente | Não entram em nenhum documento; o cliente já tem uma morada |
| Proforma, cotação, encomenda | Fora da primeira versão |

---

## 2. Regras

### (a) Recebimentos, crédito e vencimento

**F-1. Quem pode receber depende do meio.** NUMERARIO exige `caixa:operar`; os outros exigem `financas:banca:escrita`. Verifica-se antes de tudo: `MEIO_PAGAMENTO_SEM_PERMISSAO`. Soma-se à permissão da operação, `faturacao:fatura:pagar`. `FS:1370-1384`, `:1395`; ADR-0041. *Portar.*

**F-2. Um recebimento abate uma só factura.** Não há distribuição por várias, adiantamento nem pagamento sem factura. `FS:1391-1507`. *Portar.*

**F-3. Verificações, por esta ordem, com a factura já trancada:** existe; está EMITIDA, PARCIALMENTE_PAGA ou VENCIDA (`FATURA_NAO_PAGAVEL`); valor ≤ total − pago, com igualdade permitida (`PAGAMENTO_EXCEDE_SALDO`); dia do pagamento ≥ dia da emissão, em dias de Maputo (`PAGAMENTO_DATA_ANTERIOR_EMISSAO`). `FS:1399-1425`. Testes: `t.i/fatura-pagamento-lancamento.test.ts:406-533`; `t.i/fatura-pagamento-tranca-722.test.ts:115`, `:133`. *Portar.*

**F-4. Receber no próprio dia, a uma hora anterior à da emissão, é válido.** Comparam-se dias, não instantes. `FS:1419`. *Portar.*

**F-5. O valor tem de ser > 0 e com 2 casas.** As observações, até 500 caracteres, são aceites e deitadas fora. `VF:225-237`. *Portar o valor; diferença esperada nas observações: guardam-se.*

**F-6. O meio determina a conta e o diário.** `MP:57-131`; `lib/meios-pagamento.ts:17-35`. *Portar.*

| Forma | Conta debitada | Diário | Exige |
| --- | --- | --- | --- |
| NUMERARIO | 111 | CAIXA | sessão de caixa aberta do próprio (`SESSAO_CAIXA_NECESSARIA`) |
| TRANSFERENCIA_BANCARIA, CHEQUE | a conta PGC da conta bancária | BANCO | conta CORRENTE, POUPANCA ou DEPOSITO_PRAZO |
| M-PESA, E-MOLA | idem | BANCO | conta CARTEIRA_MOVEL |

Recusas: `CONTA_BANCARIA_OBRIGATORIA`, `CONTA_BANCARIA_INATIVA`, `CONTA_BANCARIA_INCOMPATIVEL`, `CONTA_CONTABIL_BANCARIA_EM_FALTA`, `FORMA_PAGAMENTO_INVALIDA`. Com vários caixas abertos, o gespro escolhe um qualquer (D-3 de `caixa-e-pos.md`): aqui o pedido indica a sessão.

**F-7. Tudo na mesma transacção:** lançamento, movimento de caixa RECEBIMENTO (só em numerário), abate, auditoria PAGAR e uma linha nova no histórico do cliente. `FS:1439-1500`. *Portar.*

**F-8. Um recebimento não tem número nem documento.** A série RECIBO (prefixo REC) cria-se no arranque (`server/provisioning/tenant-bootstrap.ts:159`), mas nada numera com ela. *Ver dúvida Q-3.*

**F-9. Não há anulação de um recebimento.** Só o estorno genérico de lançamentos, que não toca na factura (defeito D-9). *Diferença esperada: criar a anulação (Q-2).*

**F-10. Crédito utilizado** = Σ (total − pago) das facturas em aberto − Σ das NC ainda EMITIDAS sobre essas facturas. Se der ≤ 0, é zero. As ND não contam. `FS:944-980`. Testes: `t.i/credito-utilizado-318.test.ts:301-532`. *Portar; ver Q-6 para as ND.*

**F-11. O limite de crédito só avisa.** Avisa depois de emitir, se utilizado **>** limite; igual não avisa; limite 0 é sem limite. Texto: «O cliente {nome} passa a ter {x} MT de crédito utilizado, acima do limite de crédito de {y} MT.» `FS:986-1003`. *Portar.*

**F-12. Vencida** é a factura com saldo cujo dia de vencimento já passou em Maputo. No próprio dia do vencimento ainda não está vencida. `lib/periodo-fiscal.ts:85-97`; `FS:1512-1540`. Testes: `t.i/fatura-marcar-vencida.test.ts:197`, `:215`. *Diferença esperada já decidida: calcula-se ao ler.*

**F-13. Uma factura vencida com pagamento parcial** passa no gespro a PARCIALMENTE_PAGA e deixa de contar como vencida. `FS:1427`. *Diferença esperada:* aqui são dois factos independentes, «quanto falta» e «passou o prazo».

**F-14. Factura-Recibo:** a soma dos pagamentos tem de ser igual ao total (`PAGAMENTOS_NAO_BATEM_TOTAL`), sai PAGA, com série própria FR, e não exige cliente activo. `FS:1096-1284`; ADR-0041. *Portar.*

**F-15. Desactivar um cliente com dívida é recusado** (`CLIENTE_COM_DEBITOS_PENDENTES`); o motivo fica no histórico. O cliente técnico Consumidor Final não se altera (`CLIENTE_TECNICO_PROTEGIDO`). `CLI:205-212`, `:386-430`. Testes: `t.i/cliente-motivo-desactivacao-136.test.ts:135-266`; `t.i/consumidor-final-protegido.test.ts:74-85`. *Portar.*

### (b) Notas de crédito e de débito

**F-16. A NC refere sempre uma factura e tranca-a primeiro.** O cliente, o NUIT e a moeda são os da factura, nunca os do pedido. `FS:1620`, `:1660`, `:1753`. *Portar.*

**F-17. Limite da NC:** Σ das NC não canceladas (EMITIDAS **e** LIQUIDADAS) + esta ≤ **total** da factura, não o saldo. Igualdade permitida. `NC_EXCEDE_FATURA`. `FS:1551-1553`, `:1629-1647`; ADR-0041 §8. Testes: `t.i/nc-accoes.test.ts:150-264`. *Portar.*

**F-18. Uma factura PAGA também aceita NC.** Só CANCELADA recusa, e esse estado não tem escritor. `FS:1625`; `t.i/procurar-faturas-creditaveis.test.ts:182-372`. *Portar.*

**F-19. Emitir a NC não altera a factura.** O saldo só muda na compensação. `FS:1612-1764`. *Portar; ver Q-5.*

**F-20. As linhas da NC são livres.** Não se comparam produto, quantidade, preço nem taxa com a factura; só o total conta. A devolução é que valida cada artigo. `FS:1612-1764`; `comercial/devolucao.service.ts:337-389`. *Diferença proposta (Q-4).*

**F-21. A receita estorna-se na conta que a factura creditou**, gravada na linha da factura, e não na que a família do produto tem hoje. Linha sem produto ou com produto alheio: regra em vigor, 711 por omissão. `FS:1694-1708`; `server/services/financas/conta-vendas.service.ts:141-199`. Teste: `t.i/nota-credito-conta-receita-917.test.ts:155-194`. *Portar.*

**F-22. Uma linha a 0% exige motivo de isenção**, também nas notas. `FS:1617`, `:2346`; ADR-0039 §4. *Portar.*

**F-23. Compensação:** o valor total da NC abate o saldo da factura original. Exige factura em aberto (`FATURA_NAO_COMPENSAVEL`) e saldo ≥ NC (`NC_COMPENSACAO_EXCEDE_SALDO`). **Não gera lançamento:** a conta 411 já foi creditada na emissão. `FS:1804-1861`. Testes: `t.u/nc-accoes.test.ts:465-902`. *Portar.*

**F-24. Devolução do dinheiro:** D 411 / C meio, pelo total; em numerário há movimento de caixa DEVOLUCAO. Data ≥ emissão da NC (`NC_DATA_ANTERIOR_EMISSAO`). O estado da factura não muda. `FS:1899-1995`, `:2031-2069`. *Portar.*

**F-25. A liquidação manual é tudo ou nada**, numa só forma. `FS:2031-2069`. A anulação da venda no POS pode misturar as duas (`FS:2094-2194`). Testes: `t.i/liquidacao-nc-nucleo-325.test.ts:324-438`. *Ver Q-5.*

**F-26. Só se cancela uma NC EMITIDA;** liquidada ou já cancelada dá `TRANSICAO_INVALIDA` (`FS:136-148`). Gera um lançamento espelho com a data de hoje e volta a libertar o valor creditável. Recusa se o IVA do mês da emissão já foi apurado (`NC_PERIODO_IVA_APURADO`). Motivo de 3 a 500 caracteres. `FS:2200-2281`; `VF:388-391`; ADR-0039 §3. *Portar; a verificação do IVA só com apuramento.*

**F-27. A ND exige um cliente que exista, activo ou não.** Pode referir uma factura do mesmo cliente (`FATURA_DE_OUTRO_CLIENTE`, `FATURA_NAO_REFERENCIAVEL`). Não tem valor máximo e nunca altera a factura. `FS:2308-2329`, `:2340-2464`. *Portar.*

**F-28. A natureza da ND escolhe a conta creditada.** `lib/nota-debito.ts:33-46`; `server/services/financas/natureza-nota-debito.service.ts:53-126`. A conta por omissão é configurável por natureza; na primeira versão bastam estas, fixas. Testes: `t.i/nd-natureza-lancamento.test.ts:211-379`. *Portar.*

| Natureza | Conta por omissão | Classe aceite |
| --- | --- | --- |
| ACERTO_PRECO | 711 | 7 |
| JUROS_MORA | 781 | 7 |
| PENALIZACAO | 769 | 7 |
| DESPESAS_REPERCUTIDAS | nenhuma: `CONTA_CREDITO_OBRIGATORIA` | 6 |
| OUTRO | nenhuma: `CONTA_CREDITO_OBRIGATORIA` | 7 |

Uma conta inactiva, que não aceite lançamentos ou de outra classe dá `CONTA_NATUREZA_INVALIDA`.

**F-29. A ND recebe-se de uma vez, pelo total.** Data ≥ emissão. `FS:2496-2579`; `t.i/nota-debito-liquidacao-886.test.ts:159-233`. *Portar.* Cancelar segue F-26, com `ND_PERIODO_IVA_APURADO` (`FS:2586-2652`; `t.i/nota-debito-cancelar-liquidar-565.test.ts:144-224`).

**F-30. Cada tipo tem a sua série:** NC, ND, FR. Numeração sem falhas e datas que não recuam dentro de cada série. `FS:518-590`; `t.i/ordem-cronologica-serie-731.test.ts:134-167`. *Portar.*

**F-31. Hash das notas:** mesma serialização da factura, com o tipo da série na segunda posição e dois campos **acrescentados depois da lista de linhas**. Encadeia só com o documento anterior da mesma série; o primeiro usa a cadeia vazia. `FM:252-289`; `IF:41-110`; ADR-0054. Testes: `t.i/integridade-fiscal-571.test.ts:157-252`. *Portar.*

| | NUIT do adquirente | Campos acrescentados |
| --- | --- | --- |
| NC | o congelado na factura | número da factura, motivo |
| ND | o do cliente na emissão | número da factura ou cadeia vazia, motivo |

**F-32. Ordem das linhas no hash:** por `ordemLinha`; se houver empates, renumeram-se pela posição. `IF:65-72`. *Portar: aqui a ordem é a do pedido.*

**F-33. A nota não mexe no stock.** Quem o faz é a devolução ou a anulação da venda. `comercial/devolucao.service.ts:637-753`. *Portar.*

**F-34. NC e ND não têm PDF** no gespro: só a factura tem rota (`app/api/faturacao/[id]/pdf/route.ts:36`). *Diferença esperada:* o PDF daqui é novo, sem referência para comparar. Proposta: a disposição da factura, com o nome do documento, a factura referida e o motivo, sem vencimento.

### (c) Fornecedores e contas a pagar

**F-35. NUIT único e código único, escrito à mão.** `NUIT_DUPLICADO`, `CODIGO_DUPLICADO`. `FOR:147-170`; `compras/codigo-unico.ts:12-22`. *Portar.*

**F-36. NUIT:** 9 algarismos, não todos iguais, sem dígito de controlo. 999999999 fica reservado ao Consumidor Final. `lib/validacao-nuit.ts:6-19`; `lib/consumidor-final.ts:8-16`. *Portar.*

**F-37. Campos:** nome 2–200, email obrigatório, dias de pagamento > 0 (por omissão 30). `lib/validations/fornecedores.ts:90-114`. *Diferença proposta:* email opcional e zero dias permitido, como no cliente.

**F-38. Arquivar não verifica dívida; reactivar volta sempre a ATIVO** (`FORNECEDOR_NAO_ARQUIVADO`). `FOR:189-203`; `t.i/rotas-fornecedor-114-115.test.ts:164-292`. *Portar; sem contas a pagar não há dívida a verificar.*

**F-39. Contas a pagar:** D gasto e IVA dedutível / C 421; pagar é D 421 / C meio. `CP:252-344`, `:447-582`. As permissões são `compras:*`. *Fora:* na primeira versão basta a ficha do fornecedor.

### (d) Períodos e encerramento

**F-40. Não se lança num mês fechado.** Lê o período com `FOR SHARE` antes de trancar o diário. `CS:586-610`, `:2717-2751`; `t.i/periodo-trancamento.test.ts:192-948`. *Portar só se houver fecho (Q-8).*

**F-41. O fecho mostra todos os impedimentos de uma vez:** rascunhos, caixa aberto, reconciliação em curso, documento sem lançamento, balancete desequilibrado, mês anterior aberto, IVA por apurar e inventário por regularizar. `CS:2328-2513`; ADR-0033 (estado «Proposto»). *Fora.*

**F-42. O encerramento do ano** usa o período 13, até três lançamentos no diário EN e a abertura no ano seguinte. `server/services/financas/encerramento-exercicio.service.ts:42-110`; ADR-0035 (estado «Proposto»). *Fora.*

**F-43. O custo das vendas só se apura no fecho mensal** (inventário periódico). ADR-0042, estado «Proposto». *Fora.* Entretanto o balancete mostra as vendas sem o custo, e o resultado aparece inflacionado: o ecrã e a exportação têm de o dizer.

**F-44. Estornar** cria um lançamento com os lados trocados, no mesmo diário, com o histórico «ESTORNO: {histórico}»; um lançamento só se estorna uma vez. `CS:1135-1283`; `t.i/lancamento-estorno-concorrente.test.ts:149`, `:188`. *Portar só como peça interna*, usada pelo cancelamento de notas e pela anulação de recebimentos.

**F-45. Séries do ano seguinte:** aqui criam-se sozinhas na primeira emissão (diferença já registada). Cada tipo novo tem de entrar nessa criação.

### (e) Auditoria e histórico do cliente

**F-46. A auditoria grava-se na mesma transacção,** com antes, depois, operação e autor, e sem segredos. `server/db/auditoria-em-tx.ts:20-123`; ADR-0015, adenda #749. Testes: `t.i/trilho-auditoria-708.test.ts:225-441`. *Portar.*

**F-47. É só de acréscimos:** triggers recusam alterar, apagar e esvaziar. `t.i/auditlog-append-only-749.test.ts:83-160`. *Portar.*

**F-48. Cliente, fornecedor e produto não são auditados** no gespro. `server/db/audit-extension.ts:9-84`. *Diferença proposta: auditar,* porque mudar o limite de crédito, o preço ou o NUIT tem consequências.

**F-49. Conservação:** 10 anos para o que é fiscal, 2 para acessos e stock. ADR-0015 (estado «Proposto»). *Na primeira versão não se apaga nada.*

**F-50. O histórico do cliente nunca se altera:** cada facto é uma linha nova. `comercial/historico-transacao.ts:10-38`. Testes: `t.i/clientes-historico-134.test.ts:204-323`; `t.i/nc-historico-cliente-947.test.ts:125-201`. *Portar o que o cliente vê.* Aqui pode ser uma consulta sobre os documentos, sem tabela, salvo a desactivação (Q-10).

| Facto | Tipo | Estado | Valor |
| --- | --- | --- | --- |
| Factura / FR | VENDA | PENDENTE / CONCLUIDO | total |
| Recebimento de factura ou ND | PAGAMENTO | CONCLUIDO | recebido |
| NC emitida / cancelada | NOTA_CREDITO | PENDENTE / CANCELADO | total |
| NC compensada ou devolvida | NOTA_CREDITO | CONCLUIDO | valor |
| ND emitida / cancelada | AJUSTE | PENDENTE / CANCELADO | total |
| Cliente desactivado | AJUSTE | — | 0, com o motivo |

### (f) Importação por CSV e Excel

**F-51. O gespro não importa produtos, clientes, fornecedores nem stock.** Só extractos bancários. *Tudo aqui é novo*, mas esse leitor dá um padrão já provado (`server/services/reconciliacao/extracto.parser.ts`):

- UTF-8 estrito, senão Windows-1252, sem BOM (`:47-56`); separador `;`, tabulação ou vírgula, escolhido pelo cabeçalho (`:83`); aspas (`:59-75`).
- De um `.xlsx` lê a primeira folha (`:104-118`); aceita só `.csv`, `.txt` e `.xlsx` (`:120-125`).
- Cabeçalhos sem acentos, maiúsculas nem pontuação (`:142-143`); colunas em falta são um erro único (`:199-202`).
- Montantes: o último de `.` e `,` é o decimal; `1.234` sozinho recusa-se por ser ambíguo (`:157-176`).
- **Todos os erros de todas as linhas de uma vez,** com o número da linha do ficheiro (`:185-190`, `:254-257`); valores repetidos no ficheiro são erro (`:226-234`).
- No máximo 50 000 linhas (`:140`, `:270`) e 5 MB (`reconciliacao/importacao.service.ts:50-52`).

**F-52. Tudo ou nada, e repetir não duplica:** SHA-256 do ficheiro mais uma chave única por linha. `reconciliacao/importacao.service.ts:39-155`. *Portar o princípio.* Chave por linha: SKU, NUIT ou, no fornecedor, código e NUIT.

**F-53. As linhas cumprem as regras da criação manual:** cliente em `lib/validations/clientes.ts:98-124`, fornecedor em `lib/validations/fornecedores.ts:90-114`, com as diferenças já aceites. *Portar.*

**F-54. Stock inicial não existe como operação** (ver I-70 em `inventario.md`). A contrapartida contabilística está em aberto na ADR-0042, questão 3. *Importar quantidades por SKU e armazém, sem lançamento.*

### (g) Ficheiro mensal de facturas para a AT

**F-55. O gespro não o tem.** *Bloqueado pelo formato.* O que os documentos dizem:

| Fonte | O que diz |
| --- | --- |
| `gespro/docs/compliance/pedido-parecer-fiscal.md:45-66` | Perguntas por responder: C5, formato, versão, periodicidade e meio; C6, comunicação em tempo real ou periódica; B4, se as séries se comunicam |
| ADR-0054 §4 e §5 | Não decide o formato; CSV, XLSX e PDF servem a inspecção; formato normalizado e assinatura só com o parecer |
| `gespro/docs/research/mocambique-quadro-legal.md` | Conservar 10 anos; a AT pode aceder ao sistema e testá-lo. Não verificado; o texto da Lei 10/2025 não foi lido |
| `gestpro-desktop/docs/analise/analise-e-arquitectura.md:370-385` | Obrigatório desde Maio de 2025 para quem factura por computador, segundo a OCAM; SAF-T moçambicano por aprovar em Junho de 2025; isolar num serializador com versão |

**Não se sabe:** campos, nomes e ordem; codificação; prazo e meio de entrega; como entram NC, ND, FR, consumidor final, documentos cancelados e facturas de contingência; se um mês sem facturas também se entrega; como se corrige um ficheiro já entregue.

**F-56. O que se pode fazer já:** uma consulta que devolve, por mês civil de Maputo, todos os documentos com cabeçalho, linhas, NUIT, base por taxa, IVA, total, referência, hash e estado. O serializador fica à parte. A operação é de CONSULTA, para sair mesmo em Leitura.

### (h) Contingência

**F-57. O gespro não tem código nem ADR** sobre isto. A C7 (`pedido-parecer-fiscal.md:45-66`) pergunta pelas regras dos documentos emitidos antes da certificação e durante falhas (emissão manual). O documento só acrescenta que os anteriores ao hash não são selados retroactivamente. Sem resposta.

**F-58. Decidido no CLAUDE.md, provisório:** série separada, com o número e a data originais do papel. Logo, não passa pela regra das datas crescentes nem pelo número seguinte; exige número único; não pode ter data futura. *Isolar numa só classe.*

**F-59. Falta decidir** se a factura de papel entra no hash, se tem PDF nosso, e em que mês se lança. *Por confirmar com a C7 (Q-7).*

### (i) O que o hash não cobre

**F-60.** A cobertura vem da serialização de `FM:252-289`. O trigger de imutabilidade do gespro também deixa colunas de fora (`prisma/migrations/20261218120000_integridade_documentos_fiscais/migration.sql`).

| Documento | Fora do hash |
| --- | --- |
| Factura | vencimento, observações; id, nome e morada do cliente; nome, morada, contacto e regime do emitente; quem emitiu e quando; ligação ao lançamento |
| Linha da factura | produto, conta de vendas |
| NC, além do anterior | id da factura (só entra o número); liquidação e cancelamento |
| ND, além do anterior | natureza, conta creditada, id da factura; liquidação e cancelamento |
| Linhas das notas | produto; conta de vendas, que o gespro nem grava |
| À parte | conteúdo do lançamento, recebimentos, PDF e o seu SHA-256 |

**F-61. O segundo hash** (decidido) deve cobrir tudo o que a tabela lista no documento e nas linhas, mais o primeiro hash e o segundo do documento anterior da série, com um número de versão. Os recebimentos, liquidações e cancelamentos vêm depois do documento: precisam de hash próprio. Isto detecta alterações; não impede que alguém com acesso à base refaça a cadeia toda.

---

## 3. Transacções e ordem das trancas

No gespro (`gespro/CLAUDE.md:543-571`, #835): documento de origem → venda, factura e notas → saldos de stock → séries → diários, VENDAS antes de CAIXA ou BANCO.

| Operação | Trancas no gespro |
| --- | --- |
| Emitir NC | Fatura → série NC → diário |
| Liquidar NC | **NotaCredito → Fatura** → diário → SessaoCaixa `FOR SHARE` |
| Receber factura | Fatura → diário → SessaoCaixa `FOR SHARE` |
| Emitir ND | série ND → diário |
| Cancelar nota | nota → diário |

**Proposta para o Java**, igual à de `caixa-e-pos.md`, secção 3:

1. Tranca consultiva do id do pedido.
2. Documento de origem, depois a tranca consultiva `fatura:<id>` (a factura não sofre `UPDATE`, mas dois pedidos sobre ela têm de se esperar), depois a da nota. **A factura sempre antes da nota,** também ao liquidar: a nota diz qual é a factura sem ser preciso trancá-la.
3. Sessão de caixa, `FOR SHARE`.
4. Saldos de stock.
5. Séries: NOTA_CREDITO → NOTA_DEBITO → FATURA ou FATURA_RECIBO.
6. Diários: VD → CX → BN.

- Tudo o que pode recusar vem antes de pedir o número. No gespro, as notas verificam a conta e o período do lançamento já com a série trancada (`FS:1650-1730`).
- O crédito utilizado lê-se depois de emitir e só avisa: não precisa de tranca.
- Repetir o pedido com o mesmo id e os mesmos dados devolve o original; com outros dados, recusa. Vale para notas, recebimentos, liquidações e anulações.

---

## 4. Lançamentos contabilísticos

Partidas pela ordem do gespro. Uma partida de IVA a zero não se cria.

| Operação | Diário | Origem | Partidas | Histórico |
| --- | --- | --- | --- | --- |
| NC emitida (`FS:290-328`) | VD | VENDA | D receita por conta (711); C 411 total; D 44331 IVA | «Nota de crédito {n}» |
| ND emitida (`FS:398-443`) | VD | VENDA | D 411 total; C conta da natureza; C 44331 IVA | «Nota de débito {n}» |
| Factura recebida (`FS:1439-1454`) | CX ou BN | PAGAMENTO | D meio; C 411 | «Recebimento da factura {n}» |
| ND recebida (`FS:2496-2579`) | CX ou BN | PAGAMENTO | D meio; C 411 | «Recebimento da nota de débito {n}» |
| NC devolvida (`FS:1899-1995`) | CX ou BN | PAGAMENTO | D 411; C meio | «Devolução da nota de crédito {n}» |
| NC compensada | — | — | nenhuma | — |
| Nota cancelada (`FS:2229`) | o da emissão | estorno | espelho da emissão, com a data do cancelamento | «ESTORNO: {original}» |
| Factura-Recibo (`FS:349-396`) | VD | VENDA | ver `caixa-e-pos.md`, secção 4 | «Venda POS {n}» |

Textos das partidas da NC: «NC {n} — estorno receita», «redução clientes», «estorno IVA». Da ND: «débito clientes», «débito adicional», «IVA adicional».

**Armadilha.** O gespro grava o recebimento com o documento `Fatura` e o id da factura (o da ND usa `NotaDebito`). Em Java, `Integridade.verificar` lê todos os lançamentos de `Fatura` e dá `LANCAMENTO_NAO_BATE` aos que não sejam o da emissão. Proposta: o recebimento usa um `documento_tipo` próprio, `Recebimento`, e regista-se a diferença.

---

## 5. Permissões e códigos de erro

Todas as permissões já estão na V4, salvo as de importação e do ficheiro da AT.

| Operação | Permissão | Classe |
| --- | --- | --- |
| Receber factura | `faturacao:fatura:pagar`, mais a do meio (F-1) | ESCRITA |
| Anular recebimento | proposta: `faturacao:fatura:gerir` | ESCRITA |
| Emitir, liquidar, cancelar NC | `faturacao:nc:emitir`, `:liquidar`, `:cancelar` | EMISSAO; ESCRITA nas outras |
| Emitir, liquidar, cancelar ND | `faturacao:nd:emitir`, `:liquidar`, `:cancelar` | idem |
| Ver documentos e PDF | `faturacao:leitura` | CONSULTA |
| Fornecedores | `fornecedores:ver`, `:criar`, `:editar`, `:arquivar` | CONSULTA ou ESCRITA |
| Contas bancárias | `financas:banca:contas:leitura`, `:escrita` | idem |
| Auditoria | `admin:ver_auditoria` | CONSULTA |
| Ficheiro da AT | `faturacao:exportar` | CONSULTA |
| Importar | **não existe**; proposta: a permissão de criar de cada entidade | ESCRITA |

No gespro o acesso está em `server/actions/faturacao.actions.ts:34-239`.

**Códigos novos para `CodigoErro`:** `FATURA_NAO_PAGAVEL`, `PAGAMENTO_EXCEDE_SALDO`, `PAGAMENTO_DATA_ANTERIOR_EMISSAO`, `MEIO_PAGAMENTO_SEM_PERMISSAO`, `SESSAO_CAIXA_NECESSARIA`, `SESSAO_CAIXA_FECHADA`, `CONTA_BANCARIA_OBRIGATORIA`, `CONTA_BANCARIA_INATIVA`, `CONTA_BANCARIA_INCOMPATIVEL`, `NC_EXCEDE_FATURA`, `NC_DATA_ANTERIOR_EMISSAO`, `FATURA_NAO_COMPENSAVEL`, `NC_COMPENSACAO_EXCEDE_SALDO`, `CONTA_CREDITO_OBRIGATORIA`, `CONTA_NATUREZA_INVALIDA`, `FATURA_DE_OUTRO_CLIENTE`, `CLIENTE_COM_DEBITOS_PENDENTES`, `CLIENTE_TECNICO_PROTEGIDO`, `CODIGO_DUPLICADO`, `FORNECEDOR_NAO_ARQUIVADO`.

O gespro usa `TRANSICAO_INVALIDA` para uma nota já liquidada ou cancelada. Faltam-lhe, e são precisos: recebimento já anulado, ficheiro de importação inválido (com a lista de erros por linha) e formato da AT por definir.

---

## 6. Casos-limite e testes existentes

| Caso | Teste |
| --- | --- |
| Pagamento parcial, total, acima do saldo e com data anterior | `t.i/fatura-pagamento-lancamento.test.ts:80-595` |
| Dois pagamentos ao mesmo tempo | `t.i/fatura-pagamento-tranca-722.test.ts:115`, `:133` |
| Vence hoje: não está vencida | `t.i/fatura-marcar-vencida.test.ts:197`, `:215` |
| Crédito com NC emitida, liquidada e cancelada | `t.i/credito-utilizado-318.test.ts:343`, `:448`, `:464`, `:476`, `:489` |
| Acções da NC e estados proibidos | `t.u/nc-accoes.test.ts:465-902`; `t.i/nc-accoes.test.ts:150-264` |
| Conta de receita da factura, não a actual | `t.i/nota-credito-conta-receita-917.test.ts:155-194` |
| Naturezas da ND | `t.i/nd-natureza-lancamento.test.ts:211-379`; `t.u/natureza-nota-debito.service.test.ts:64-123` |
| Cadeia de hashes das três séries | `t.i/integridade-fiscal-571.test.ts:157-252`; `t.i/integridade-fiscal-lotes-941.test.ts:98-174` |
| NUIT do emitente congelado | `t.i/nuit-emitente-congelado-937.test.ts:135-174` |
| Devolver acima do facturado | `t.i/devolucao-factura-562.test.ts:157-351` |
| Estorno em simultâneo | `t.i/lancamento-estorno-concorrente.test.ts:149`, `:188` |
| Contas a pagar: parcial mantém vencida | `server/services/compras/__tests__/conta-pagar.service.test.ts:392` |
| Leitura de ficheiros: `;` e `,`, erros por linha, tecto de linhas | `server/services/reconciliacao/__tests__/extracto.parser.test.ts:91-211` |

**Sem teste que eu tenha encontrado:** NC com taxa diferente da factura; NC anterior à factura; ND a cliente inactivo; motivo só com espaços; estorno manual do lançamento de um recebimento.

**Valores que obrigam a arredondar** (HALF_UP por linha; calculados à parte):

| Linha a 16% | Subtotal | IVA | Total | Porque interessa |
| --- | --- | --- | --- | --- |
| 3 × 0,35 | 1,05 | 0,17 | 1,22 | três NC de 1 unidade somam 1,23 |
| 1 × 0,35 | 0,35 | 0,06 | 0,41 | a terceira NC é recusada |
| 0,3 × 0,35 | 0,11 | 0,02 | 0,13 | quantidade fraccionada |
| 0,5 × 22,59 | 11,30 | 1,81 | 13,11 | meio cêntimo |
| 1,5 × 10,01 | 15,02 | 2,40 | 17,42 | meio cêntimo |
| 1 × 125,55 | 125,55 | 20,09 | 145,64 | IVA 20,088 |
| 1 × 33,33 | 33,33 | 5,33 | 38,66 | IVA 5,3328 |
| 1 × 116,67 | 116,67 | 18,67 | 135,34 | IVA 18,6672 |

---

## 7. Defeitos ou regras duvidosas

Nada disto foi corrigido em silêncio. A última coluna é só proposta.

| # | Defeito | Prova | Proposta |
| --- | --- | --- | --- |
| D-1 | A NC só valida o total: pode creditar IVA de uma factura isenta ou um produto que ela não tem | `FS:1629-1647` | Validar por linha (Q-4) |
| D-2 | A NC pode ter data anterior à da factura | `FS:1612-1650` | Recusar |
| D-3 | Uma factura toda creditada, com a NC por liquidar, ainda aceita o pagamento total e fica vencida | `FS:1404-1417` | Q-5 |
| D-4 | Uma NC maior do que o saldo não se compensa em parte: só dá para devolver tudo | `FS:1823-1828` | Q-5 |
| D-5 | Devolve dinheiro de uma factura que nunca foi paga | `FS:2031-2067` | Limitar ao recebido |
| D-6 | O crédito utilizado e a desactivação ignoram as ND por receber | `FS:944-970`; `CLI:398` | Contá-las (Q-6) |
| D-7 | ND a cliente inactivo ou arquivado | `FS:2348-2352` | Manter: pode ser preciso cobrar |
| D-8 | Vencida com pagamento parcial deixa de aparecer como vencida; os indicadores só contam as marcadas à mão | `FS:1427`, `:1328-1345` | Resolvido por F-12 e F-13 |
| D-9 | Estornar à mão o lançamento de um recebimento ou de uma nota desfaz as contas, mas a factura continua PAGA e a nota EMITIDA | `CS:1135-1187` | Não expor o estorno genérico |
| D-10 | Observações do pagamento deitadas fora | `VF:235` | Guardar |
| D-11 | Três NC parciais de 0,41 excedem por 0,01 uma factura de 1,22 | aritmética de `lib/vendas-totais.ts:45-51` | Q-4 |
| D-12 | Um produto repetido na factura com contas diferentes: só fica a última | `server/services/financas/conta-vendas.service.ts:198` | Referir a linha da factura |
| D-13 | Motivo da NC e da ND não é aparado: três espaços passam | `VF:259-266` | Aparar e recusar vazio |
| D-14 | Menção legal compara com `ISENCAO`, mas o regime é `ISENTO`: nunca sai | `FM:221-233`; `lib/validations/plataforma.ts:32` | Corrigir no PDF, com diferença registada |
| D-15 | `CANCELADA` e `RASCUNHO` da factura sem escritor | secção 1 | Não portar |
| D-16 | `Fornecedor.saldoDevedor` e `totalCompras` sempre a zero e mostrados como verdadeiros | `FOR:158-159`, `:231` | Não portar |
| D-17 | O esquema aceita `enderecoPrincipal` e o serviço passa-o tal e qual à base, onde não existe. O efeito (erro ou perda) está por confirmar | `lib/validations/fornecedores.ts:110`; `FOR:153-161` | Não portar |
| D-18 | O código do cliente tem corrida e ordena como texto depois de CLI-9999 | `CLI:186-198` | Já resolvido pela sequência |
| D-19 | A ADR-0039 fala de contas 78x para juros e penalização; o código usa 781 e 769 | `lib/nota-debito.ts:33-46` | Seguir o código; confirmar com o contabilista |
| D-20 | Clientes, fornecedores e produtos sem auditoria; `ip` nunca escrito | secção 1; `audit-extension.ts:9-84` | Auditar; sem `ip` |
| D-21 | Entre verificar a dívida e desactivar o cliente pode entrar uma factura | `CLI:386-430` | Trancar o cliente nas duas operações |

---

## 8. Cenário de paridade proposto

Num ficheiro à parte do da factura: no actual, a série de 2026 já avançou até Julho. Cliente A com limite 3000,00; conta bancária «BCI» ligada à conta 121; sessão de caixa aberta. Todas as datas em Maio de 2026, por esta ordem.

| # | Operação | Resultado esperado no gespro |
| --- | --- | --- |
| 1 | Factura F1: 10 × 485,50 a 16% e 3 × 250,00 isenta | 5605,00 + 776,80 = 6381,80; avisa do limite |
| 2 | Receber 2000,00 por transferência, no mesmo dia, a uma hora anterior | D 121 / C 411; saldo 4381,80 |
| 3 | Receber 4381,81 | `PAGAMENTO_EXCEDE_SALDO` |
| 4 | Receber 1,00 na véspera da emissão | `PAGAMENTO_DATA_ANTERIOR_EMISSAO` |
| 5 | NC 1 sobre F1: 2 × 485,50 | 971,00 + 155,36 = 1126,36; saldo de F1 na mesma; crédito 3255,44 |
| 6 | Compensar NC 1 | sem lançamento; saldo 3255,44 |
| 7 | Receber 3255,44 em numerário | D 111; F1 paga; movimento de caixa |
| 8 | NC 2 sobre F1: 1 × 250,00 isenta | duas partidas, sem 44331 |
| 9 | Devolver NC 2 por transferência | D 411 / C 121; F1 continua paga |
| 10 | Cancelar NC 2 | `TRANSICAO_INVALIDA`: já liquidada |
| 11 | NC sobre F1 de 5005,45 isenta | `NC_EXCEDE_FATURA`: já há 1376,36 creditados; não gasta número |
| 12 | Factura F2: 3 × 0,35 | 1,22 |
| 13 | NC 3 e NC 4 sobre F2: 1 × 0,35 cada | 0,41 cada |
| 14 | Terceira NC igual | `NC_EXCEDE_FATURA` por 0,01; não gasta número |
| 15 | Cancelar NC 4 e emitir outra igual | espelho; a nova é a NC **5** |
| 16 | ND 1 sobre F1, JUROS_MORA: 1 × 125,55 | 145,64; C 781 |
| 17 | Receber a ND 1 por transferência | D 121 / C 411 |
| 18 | ND 2 sem factura, ACERTO_PRECO: 1 × 33,33; cancelar | 38,66 e o seu espelho |
| 19 | ND, DESPESAS_REPERCUTIDAS, sem conta | `CONTA_CREDITO_OBRIGATORIA` |

O passo 11 precisa de um valor acima de 5005,44 (6381,80 − 1376,36). Se a validação por linha da Q-4 for aceite, os passos 11 e 14 mudam aqui de código e passam a diferenças registadas. O número «NC 5» do passo 15 confirma que as recusas não gastam números.

**Saldos finais esperados** (calculados à mão, por confirmar no gespro):

| Conta | Saldo |
| --- | --- |
| 111 | D 3255,44 |
| 121 | D 1895,64 |
| 411 | D 0,40 |
| 711 | C 4384,35 |
| 781 | C 125,55 |
| 44331 | C 641,58 |

Débitos e créditos somam 5151,48. O crédito utilizado final é 0,40: F2 a 1,22 menos duas NC de 0,41.

Comparar: números, totais, partidas, saldos, serialização e hash das séries FAT, NC e ND, histórico do cliente e crédito utilizado. À parte, só em Java: IVA a 5% (1 × 300 = 315,00), anulação de recebimento, ficheiros de importação e contingência.

---

## 9. Proposta para Java

Ids `uuid` escolhidos pelo Posto, códigos em `text` com `CHECK`, um dono por tabela, triggers `recusar_alteracao()`. Tabelas só de acréscimos salvo indicação.

### NUCLEO

```sql
ALTER TABLE cliente ADD limite_credito numeric(18,2) NOT NULL DEFAULT 0 CHECK (limite_credito >= 0);

CREATE TABLE fornecedor (              -- alterável; a auditoria regista
    id uuid PRIMARY KEY,
    codigo text NOT NULL UNIQUE,
    nome text NOT NULL,
    tipo text NOT NULL CHECK (tipo IN ('FISICA', 'JURIDICA')),  -- PESSOA_FISICA e PESSOA_JURIDICA no gespro
    nuit text NOT NULL UNIQUE CHECK (nuit ~ '^[0-9]{9}$'),
    email text, telefone text, endereco text, cidade text,
    dias_pagamento integer NOT NULL DEFAULT 30 CHECK (dias_pagamento BETWEEN 0 AND 365),
    activo boolean NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL
);

CREATE TABLE conta_bancaria (          -- alterável; sem saldo: calcula-se do razão
    id uuid PRIMARY KEY,
    nome text NOT NULL UNIQUE,
    tipo text NOT NULL CHECK (tipo IN ('CORRENTE', 'POUPANCA', 'DEPOSITO_PRAZO', 'CARTEIRA_MOVEL')),
    conta text NOT NULL REFERENCES conta_pgc,
    activa boolean NOT NULL DEFAULT true
);

ALTER TABLE lancamento ADD estorna uuid UNIQUE REFERENCES lancamento;

CREATE TABLE registo_auditoria (
    id uuid PRIMARY KEY,
    entidade text NOT NULL, entidade_id text NOT NULL,
    operacao text NOT NULL,
    antes jsonb, depois jsonb,
    autor uuid,                        -- nulo: o próprio sistema
    registado_em timestamptz NOT NULL
);

CREATE TABLE importacao (
    id uuid PRIMARY KEY,
    tipo text NOT NULL CHECK (tipo IN ('PRODUTOS', 'CLIENTES', 'FORNECEDORES', 'STOCK_INICIAL')),
    sha256 bytea NOT NULL CHECK (octet_length(sha256) = 32),
    nome_ficheiro text NOT NULL, linhas integer NOT NULL, criadas integer NOT NULL,
    autor uuid NOT NULL, importada_em timestamptz NOT NULL,
    UNIQUE (tipo, sha256)
);
```

**Séries.** A V5 só aceita `FATURA`, com `UNIQUE (tipo, ano)` e `UNIQUE (prefixo, ano)`. É preciso:

- acrescentar FATURA_RECIBO (FR), NOTA_CREDITO (NC) e NOTA_DEBITO (ND);
- trocar `UNIQUE (tipo, ano)` por um índice único parcial sobre a série aberta. Sem isso não se abre uma série nova depois de um restauro, nem cabe a de contingência ao lado da normal. Fechar uma série precisa de quem o escreva: o restauro;
- guardar a contingência à parte, porque o trigger `so_avancar_serie()` supõe números e datas crescentes.

### FATURACAO

```sql
CREATE TABLE nota_credito (
    id uuid PRIMARY KEY,
    serie uuid NOT NULL REFERENCES serie_documento,
    sequencia integer NOT NULL CHECK (sequencia >= 1),
    numero text NOT NULL UNIQUE,
    fatura uuid NOT NULL REFERENCES fatura,
    motivo text NOT NULL CHECK (char_length(btrim(motivo)) BETWEEN 1 AND 500),
    data_emissao timestamptz(3) NOT NULL,
    subtotal numeric(18,2) NOT NULL, iva_total numeric(18,2) NOT NULL, total numeric(18,2) NOT NULL,
    numero_de_linhas integer NOT NULL CHECK (numero_de_linhas >= 1),
    observacoes text,
    -- emitente_* e cliente_* congelados, como na fatura; o NUIT do cliente é o da fatura
    hash text NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    lancamento uuid NOT NULL UNIQUE REFERENCES lancamento,
    emitida_por uuid NOT NULL, emitida_em timestamptz NOT NULL,
    UNIQUE (serie, sequencia),
    CHECK (total = subtotal + iva_total)
);
-- nota_credito_linha: como fatura_linha, mais fatura_linha_ordem (nula se não vier de uma linha da fatura).
-- nota_debito: igual, com cliente NOT NULL, fatura opcional, natureza e conta_credito.
-- nota_debito_linha: como fatura_linha, sem conta_vendas.

CREATE TABLE recebimento (
    id uuid PRIMARY KEY,
    fatura uuid REFERENCES fatura,
    nota_debito uuid REFERENCES nota_debito,
    valor numeric(18,2) NOT NULL CHECK (valor > 0),
    recebido_em timestamptz(3) NOT NULL,
    forma text NOT NULL CHECK (forma IN ('NUMERARIO', 'TRANSFERENCIA_BANCARIA', 'CHEQUE', 'M-PESA', 'E-MOLA')),
    conta_bancaria uuid REFERENCES conta_bancaria,
    sessao_caixa uuid,                 -- da Caixa, sem chave estrangeira: outro módulo
    observacoes text,
    lancamento uuid NOT NULL UNIQUE REFERENCES lancamento,
    autor uuid NOT NULL, registado_em timestamptz NOT NULL,
    CHECK (num_nonnulls(fatura, nota_debito) = 1),
    CHECK (num_nonnulls(conta_bancaria, sessao_caixa) = 1),
    CHECK ((forma = 'NUMERARIO') = (sessao_caixa IS NOT NULL))
);

CREATE TABLE recebimento_anulacao (
    recebimento uuid PRIMARY KEY REFERENCES recebimento,   -- no máximo uma
    motivo text NOT NULL, lancamento uuid NOT NULL UNIQUE REFERENCES lancamento,
    autor uuid NOT NULL, anulado_em timestamptz NOT NULL
);

CREATE TABLE nota_credito_liquidacao (
    id uuid PRIMARY KEY,
    nota_credito uuid NOT NULL REFERENCES nota_credito,
    forma text NOT NULL CHECK (forma IN ('COMPENSACAO', 'DEVOLUCAO')),
    valor numeric(18,2) NOT NULL CHECK (valor > 0),
    liquidada_em timestamptz(3) NOT NULL,
    conta_bancaria uuid REFERENCES conta_bancaria, sessao_caixa uuid,
    lancamento uuid UNIQUE REFERENCES lancamento,
    autor uuid NOT NULL,
    CHECK ((forma = 'COMPENSACAO') = (lancamento IS NULL)),
    CHECK (num_nonnulls(conta_bancaria, sessao_caixa) = CASE forma WHEN 'DEVOLUCAO' THEN 1 ELSE 0 END)
);
-- nota_credito_cancelamento e nota_debito_cancelamento: a nota como chave primária, motivo, lançamento, autor, momento.
-- nota_credito_pdf e nota_debito_pdf: como fatura_pdf.
```

`M-PESA` e `E-MOLA` são os códigos do gespro neste ecrã; no POS são `MPESA` e `EMOLA`. Convém escolher uma só grafia na API e traduzir no teste de paridade.

**Valores calculados, nunca gravados:**

- em aberto = total − recebimentos não anulados − compensações. Na FR, menos também o recebido na emissão (Q-11);
- PAGA, PARCIALMENTE_PAGA ou EMITIDA, conforme o que está em aberto; vencida conforme F-12;
- nota: cancelada se tem cancelamento; liquidada se as liquidações somam o total.

A regra «cancelada ou liquidada, nunca as duas» garante-se no serviço, com a nota trancada: não cabe num `CHECK`.

### Endpoints (`/api/v1`)

| Método e caminho | Operação |
| --- | --- |
| `POST /faturas/{id}/recebimentos`, `GET` | Receber e listar |
| `POST /recebimentos/{id}/anulacao` | Anular |
| `GET, POST /notas-credito`, `GET /{id}`, `GET /{id}/pdf` | Listar, emitir, ver |
| `POST /notas-credito/{id}/liquidacoes`, `/cancelamento` | Liquidar, cancelar |
| `GET, POST /notas-debito`, `GET /{id}`, `GET /{id}/pdf` | Idem |
| `POST /notas-debito/{id}/recebimentos`, `/cancelamento` | Receber, cancelar |
| `GET /clientes/{id}/conta-corrente`, `/historico` | Dívida, vencido, crédito utilizado; factos |
| `GET, POST /fornecedores`, `GET, PUT /{id}`, `POST /{id}/arquivo`, `/reactivacao` | Fornecedores |
| `GET, POST /contas-bancarias`, `PUT /{id}` | Contas bancárias |
| `POST /importacoes/{tipo}/validacao`, `POST /importacoes/{tipo}` | Ver erros por linha; gravar |
| `GET /auditoria` | Consultar |
| `GET /ficheiros-at/{periodo}` | Ficheiro mensal |

- `LimiteDoCorpo` só deixa passar 64 KB, salvo em `/api/v1/faturas`. As notas precisam do mesmo limite da factura e a importação de um próprio, por exemplo 5 MB.
- Ler `.xlsx` exige uma dependência nova ou um leitor próprio de zip e XML, com limite ao tamanho descomprimido.
- A gravação da importação valida tudo de novo: entre as duas chamadas os dados podem ter mudado.
- `HashDaFatura.serializar` tem «FATURA» fixo: passa a receber o tipo da série e os campos acrescentados. Os hashes já gravados não podem mudar.

---

## 10. Dúvidas

**Q-1. Formato do ficheiro mensal da AT?** Não há fonte. *Recomendo* pedi-lo à Direcção de Área Fiscal ou ao contabilista, construir já a consulta (F-56) e marcar o critério 9 como bloqueado.

**Q-2. Anular um recebimento?** O gespro não permite. *Recomendo* que sim, com motivo e lançamento espelho; em numerário, exige sessão de caixa aberta. Sem isto, um engano num valor não se corrige.

**Q-3. O recebimento dá um documento numerado ao cliente?** *Recomendo* um comprovativo sem valor fiscal, sem série, até haver parecer. Numerar depois é fácil; retirar uma série usada não.

**Q-4. Validar a NC linha a linha contra a factura?** *Recomendo* que sim: cada linha refere uma linha da factura, com a mesma taxa e o mesmo preço líquido e sem exceder a quantidade por creditar. A NC que esgota uma linha leva o que sobra dela, o que resolve o cêntimo de D-11. Para corrigir só o preço é preciso uma forma própria; pergunto se o cliente a usa.

**Q-5. NC sobre factura por pagar?** *Recomendo* que se possa liquidar em partes: primeiro abate-se o que está em aberto e só se devolve dinheiro até ao que foi recebido. E que o valor de uma NC por liquidar não possa ser cobrado. São diferenças face ao gespro.

**Q-6. As ND contam para o crédito utilizado e para a dívida que impede desactivar o cliente?** *Recomendo* que sim: é dinheiro devido.

**Q-7. Contingência, enquanto a C7 não tem resposta?** *Recomendo* registar a factura de papel com número e data originais, lançada com a data original, assinalada como contingência, fora da cadeia de hashes das outras séries, com cadeia própria, e sem PDF nosso.

**Q-8. O fecho de períodos entra na primeira versão?** *Recomendo* que não, nem o custo das vendas: as ADR-0033, 0035 e 0042 estão só propostas. O balancete avisa que não inclui custo das vendas. Se quiser já uma protecção, basta uma tabela de meses fechados que impeça lançar neles.

**Q-9. Contas a pagar?** *Recomendo* deixar para Compras. Na primeira versão entra só a ficha do fornecedor, que a importação pede.

**Q-10. Histórico do cliente em tabela ou consulta?** *Recomendo* uma consulta sobre os documentos: não pode divergir deles. A desactivação sai da auditoria.

**Q-11. Onde se guarda o que a FR e a factura do POS receberam na emissão?** *Recomendo* uma coluna `recebido_na_emissao` na factura, imutável. A Faturação não pode ler a tabela de pagamentos do POS.
