# Regras do Inventário, para portar do gespro

Fonte: gespro no commit `4362766`, só leitura. Nada foi executado: tudo o que se diz foi lido no código, e o que não se pôde confirmar está marcado **por confirmar**.

Abreviaturas de ficheiros (raiz `apps/erp/`):

| Sigla | Ficheiro |
| --- | --- |
| `stock` | `src/server/services/inventario/stock.service.ts` |
| `contagem` | `src/server/services/inventario/contagem-stock.service.ts` |
| `contagem.if` | `src/server/services/inventario/contagem-stock.interface.ts` |
| `catálogo` | `src/server/services/inventario/catalogo.service.ts` |
| `venda` | `src/server/services/comercial/venda.service.ts` |
| `conta-vendas` | `src/server/services/financas/conta-vendas.service.ts` |
| `reg` / `reg.nucleo` | `src/server/services/financas/regularizacao-inventario.service.ts` / `…nucleo.ts` |
| `contab` | `src/server/services/financas/contabilidade.service.ts` |
| `v.stock`, `v.contagem`, `v.produtos`, `v.vendas`, `v.reg` | `src/lib/validations/` `stock.ts`, `inventario-contagem.ts`, `produtos.ts`, `vendas.ts`, `regularizacao-inventario.ts` |
| `schema` | `prisma/schema/inventario.prisma` |
| `actions` | `src/server/actions/inventario.actions.ts` |

## 0. O que é preciso saber antes de tudo

1. **Nenhum movimento de stock gera lançamento.** Venda, devolução, transferência, contagem e entrada manual não tocam no razão (ADR-0042 §1 e §6; não há chamadas à contabilidade em `stock` nem em `contagem`). O custo das vendas apura-se uma vez por mês, no sistema periódico.
2. **O movimento não guarda custo** (`schema`, modelo `MovimentoStock`). Não há custo médio corrente em lado nenhum. `Produto.precoCompra` é só sugestão no formulário da regularização (`reg:62`, `reg:293`).
3. **A regularização precisa de duas coisas que a primeira versão não tem:** períodos com fecho e compras lançadas em 211. Ver a dúvida 1 da secção 10.
4. **A factura a crédito não baixa stock.** `faturacao.service.ts` não chama nenhum contrato de stock. Só a venda POS, a encomenda, a troca, a produção, a contagem e os movimentos manuais o fazem.
5. **«Inventário físico» (`inventario-fisico.service.ts`) é de activos fixos**, não de stock: cada linha tem `ativoId`. É do módulo ATIVOS e fica fora. O que conta stock é `ContagemStock`.
6. **Não há lotes nem números de série no stock.** `lote` e `numeroSerie` só existem na produção (`producao.service.ts:590-591`) e nos activos. `Produto.dataValidade` guarda-se, mas nenhuma regra de stock a lê.

## 1. Entidades e colunas

### Necessárias na primeira versão

| Entidade gespro | Colunas a manter | Tipo no gespro | Restrições |
| --- | --- | --- | --- |
| `Localizacao` | `codigo` (1–20, não se altera), `nome` (1–100), `tipo`, `endereco` (≤300), `ativa`, `createdAt` | texto, enum, booleano | único por `codigo` |
| `SaldoStock` | `produtoId`, `localizacaoId`, `saldo` | `Decimal(18,2)` | único por produto, variante e localização; `CHECK saldo >= 0` (migração `20261019100000`) |
| `MovimentoStock` | `produtoId`, `tipo`, `quantidade`, origem, destino, `transferenciaRefId`, `documentoReferenciaId`, `documentoReferenciaTipo`, `motivo` (≤500), `observacoes` (≤2000), `criadoPor`, `createdAt` | `quantidade Decimal(18,2)`, sempre positiva | só acréscimos por convenção; **a base do gespro não o impõe** |
| `ContagemStock` | `numero`, `localizacaoId`, `categoriaId`, `cega`, `status`, `responsavelId`, `aprovadoPorId`, `dataAbertura`, `dataConclusao`, `observacoes` | texto, enum, booleano, data | único por `numero` |
| `ItemContagemStock` | `produtoId`, `localizacaoId`, `saldoSistema`, `quantidadeContada`, `diferenca`, `status`, `justificativa`, `movimentoStockId` | quantidades `Decimal(18,6)` | único por contagem, produto e localização |
| `CategoriaProduto` | `nome` (1–100), `descricao`, `ativo` | texto, booleano | único por `nome`, **arquivadas incluídas** |
| `ContaVendasCategoria` | categoria → conta | referência | no máximo uma por categoria; sem linha = 711 |
| `Produto` (faltam em Java) | `categoriaId`, `codigoBarras` (≤50), `stockMinimo` `Decimal(18,2)` ≥ 0, `descricao` | | `codigoBarras` **não** é único no gespro |

Só com a regularização (secção 10, dúvida 1): `ConfiguracaoFiscal.sistemaInventario`, `RegularizacaoInventario` e `LinhaRegularizacaoInventario` (quantidades `18,4`, custo unitário `18,6`, valores `18,2`; migração `20261206120000`).

### O que pode ficar de fora, e porquê

| De fora | Porquê |
| --- | --- |
| `VarianteProduto` | O produto em Java não tem variantes, o terminal POS do gespro nunca preenche `varianteId` (só o declara, `pos-terminal.tsx:85`) e a contagem trata-as mal (D-2) |
| `ReservaStock` e `saldoReservado` | Só reservam a encomenda (`venda:545-558`, `encomenda.service.ts:509-528`) e a produção. Sem encomendas, a coluna seria lida por uma decisão e ninguém a escreveria |
| Tipo `AJUSTE` | Nenhum serviço o escreve: a contagem grava `ENTRADA` ou `SAIDA` (`contagem:483-510`). Só aparece no seed de volume |
| `Localizacao`: `descricao`, `capacidade`, `latitude`, `longitude`, `localizacaoPaiId`, `responsavelId` | Nenhuma regra de stock os lê |
| `Localizacao.tipo` diferente de `ARMAZEM` | A venda só procura `ARMAZEM` (`venda:230`) e só esses contam para o limite. Ver dúvida 5 |
| `Produto`: `stockMaximo`, `dataValidade`, `margemLucro`, `marca`, `imagens`, `precoCompra` | Sem efeito em regras de stock. `precoCompra` volta com a regularização, como sugestão |
| `CategoriaProduto`: `cor`, `icone` | Apresentação |
| Estado `RASCUNHO` da contagem | Nunca se escreve: a contagem nasce `EM_CONTAGEM` (`contagem:174`) |
| `InventarioFisico`, activos, amortização, manutenção | Módulo ATIVOS |

### Quem escreve cada coluna de estado ou de decisão

| Coluna | Valores | Quem escreve |
| --- | --- | --- |
| `Localizacao.ativa` | true / false | `criarLocalizacao`, `actualizarLocalizacao`, `desactivarLocalizacao` (só para false) |
| `SaldoStock.saldo` | | `_upsertSaldo`, `_baixarSaldoAtomico`, `_confirmarConsumoAtomico`; nasce a 0 em `trancarSaldosStock` |
| `SaldoStock.saldoReservado` | | `_reservarSaldoAtomico`, `_confirmarConsumoAtomico`, `libertarStock` |
| `ReservaStock.status` | ATIVA, CONSUMIDA, LIBERADA | `reservarStock`, `confirmarConsumoStock`, `libertarStock` |
| | **EXPIRADA** | **ninguém**; o «job de expiração» de `stock.interface.ts:107` não existe e nada lê `expiradoEm` |
| `ContagemStock.status` | EM_CONTAGEM | `abrirContagem` |
| | RECONCILIADA, CONCLUIDA, CANCELADA | `reconciliar`, `concluir`, `cancelar` |
| | **RASCUNHO** | **ninguém** |
| `ContagemStock.aprovadoPorId` | | `reconciliar`, só se houver discrepância acima do limiar |
| `ContagemStock.cega` | | `abrirContagem`. **Só o ecrã a lê** (D-6) |
| `ItemContagemStock.status` | PENDENTE, CONTADO, JUSTIFICADO, AJUSTADO | `abrirContagem`, `registarContagemItem`, `justificar`, `reconciliar` |
| `CategoriaProduto.ativo` | | `criarCategoria`, `actualizarCategoria`. Nenhuma regra de stock ou de venda a lê |
| `ContaVendasCategoria.contaId` | | `definirContaVendasCategoria` |
| `ConfiguracaoFiscal.sistemaInventario` | NAO_APLICAVEL, PERIODICO | a migração `20261206120000` e `definirSistemaInventario` |
| | PERMANENTE | ninguém: é recusado (`reg:130`) |
| `RegularizacaoInventario.estado` | REGULARIZADA, ESTORNADA | `regularizarInventario`, `estornarRegularizacaoInventario` |

## 2. Regras

### Armazéns

- **I-1** Só o código, o nome e o tipo são obrigatórios. O código não se altera depois de criado. `v.stock:20-36`.
- **I-2** Criar um `ARMAZEM` activo, reactivá-lo ou passar outro tipo a `ARMAZEM` activo ocupa um lugar do limite do plano. Contam-se os activos depois de uma tranca consultiva, na transacção que grava. No limite: `LIMITE_PLANO_ARMAZENS`. Desactivar nunca é recusado por limite. `stock:115-154`, `src/server/billing/limites-plano.ts:78-143`; ADR-0027 §2–§4.
- **I-3** Reactivar um armazém já activo é idempotente: o estado lê-se com a linha trancada. `stock:129-153`.
- **I-4** Um armazém com saldo pode ser desactivado, sem aviso. `stock:156-159`. Ver D-9.
- **I-5** Armazém por omissão da venda: o `ARMAZEM` activo mais antigo, por `createdAt`. Sem nenhum: `LOCALIZACAO_NAO_ENCONTRADA`, **mesmo quando o pedido indica a localização**, porque se resolve sempre. `venda:228-241`, `venda:528-529`; ADR-0003 A10.

### Saldo e movimentos

- **I-6** Disponível = saldo − reservado. Baixa e reserva só usam o disponível. `stock:592-600`, `stock:618-626`.
- **I-7** O saldo nunca fica negativo. A condição está no próprio `UPDATE … WHERE saldo - reservado >= quantidade`: zero linhas alteradas dá `STOCK_INSUFICIENTE`. A base tem ainda um `CHECK`. Não há opção para vender a descoberto. `stock:579-602`; migração `20261019100000`.
- **I-8** `STOCK_INSUFICIENTE` leva nos detalhes `disponivel` (nunca abaixo de 0), `solicitado`, `produtoId`, `varianteProdutoId`, `produtoNome` e `localizacaoId`. A mensagem tem o nome do produto. `stock:532-571`.
- **I-9** Uma entrada exige que o produto e a localização existam (`NAO_ENCONTRADO`). Não exige que estejam activos. Uma baixa não verifica: sem saldo, dá `STOCK_INSUFICIENTE`. `stock:679-683`, `stock:714-721`.
- **I-10** Cada entrada ou baixa cria um movimento com quantidade positiva. O sentido vem da localização preenchida: destino soma, origem subtrai. `stock:685-701`, `stock:722-738`, `reg:163-173`.
- **I-11** Invariante: Σ(destino) − Σ(origem) dos movimentos = saldo. As transferências anulam-se no total por produto. `reg:156-185`; teste `regularizacao-inventario-764.test.ts:188`. Falha com mais de 2 casas (D-1).
- **I-12** Os movimentos nunca se alteram: corrige-se com outro movimento. É uma convenção escrita no `schema`, sem trigger.
- **I-13** Tipos de documento aceites numa entrada: `RecebimentoCompra`, `AjusteInventario`, `DevolucaoVenda`, `ProducaoOutput`, `Manual`. Numa baixa: `Venda`, `OrdemProducao`, `Perda`, `AjusteInventario`, `Manual`. `v.stock:59-67`, `v.stock:82-84`.
- **I-14** Quantidade manual: maior do que zero, sem limite de casas. `v.stock:57`, `v.stock:80`, `v.stock:114`.
- **I-15** A data do movimento é a hora do registo (`createdAt`), nunca a data do documento. O pedido não a aceita.

### Transferências

- **I-16** Uma transferência é imediata: `TRANSFERENCIA_SAIDA` e `TRANSFERENCIA_ENTRADA` na mesma transacção, com a mesma referência. Não há estado «em trânsito». `stock:449-489`.
- **I-17** Origem diferente do destino (senão `VALIDACAO`) e motivo obrigatório. `v.stock:115-120`.
- **I-18** O filtro `TRANSFERENCIA` devolve as duas pernas. `stock:428-430`; #120.

### Consultas

- **I-19** Um produto sem linha de saldo tem saldo 0, sem erro. `stock:244-250`.
- **I-20** Alerta de reposição: um por produto, com o saldo **total** (não o disponível) **menor** do que `stockMinimo`. Igual não alerta. `stock:297-336`.
- **I-21** O filtro `stockBaixo` da lista de saldos compara **cada linha** com o mínimo, não o total. As duas regras divergem de propósito ou por descuido (D-10). `stock:192-198`.

### Venda e stock

- **I-22** Venda POS: na mesma transacção, tranca todos os saldos e baixa **linha a linha**, pela ordem do pedido, antes de qualquer número. O mesmo produto em duas linhas dá dois movimentos. `venda:525-543`.
- **I-23** O movimento refere a venda (`Venda`, id da venda), não a factura. O id cria-se antes, porque o movimento é gravado antes da venda. `venda:527`, `venda:538-539`.
- **I-24** Se uma linha falhar, a venda inteira é desfeita e nenhum número se gasta: o número só se pede depois do stock e na mesma transacção. `venda:508`, `venda:631-639`; #754.
- **I-25** Todas as linhas de uma venda têm produto e todas baixam stock. Não existe «produto sem stock» nem serviço. `v.vendas:55-62`, `venda:532`.
- **I-26** A venda não verifica se o produto está activo: `venda` nunca lê `Produto.ativo`. Se a acção que a chama o faz, está **por confirmar** (relatório do POS).
- **I-27** Anular uma venda POS: cada item reentra na localização **de onde saiu**, lida do movimento `SAIDA` original. Só se não houver movimento se usa o armazém por omissão. O saldo tranca-se antes de a nota de crédito numerar; as entradas gravam-se depois, já com o número dela no motivo. Tipo `DevolucaoVenda`, id da **venda**. `venda:936-957`, `venda:1010-1025`; ADR-0041.
- **I-28** Devolução: reentra tudo na localização indicada; sem localização, **não há entrada de stock** e a devolução conclui-se na mesma. O id de referência é o da devolução. `devolucao.service.ts:683-717`.
- **I-29** Troca: entrada dos devolvidos e baixa do substituto, na mesma localização e transacção; também só se a localização vier. `troca.service.ts:146-148`, `189-205`, `255-269`.

### Reservas (só se houver encomendas)

- **I-30** Reservar aumenta `saldoReservado` se houver disponível e cria a reserva `ATIVA`. `stock:819-849`.
- **I-31** Consumir passa a `CONSUMIDA`, cria uma `SAIDA` com o documento da reserva e baixa saldo e reservado juntos. Libertar passa a `LIBERADA` e só baixa o reservado. `stock:851-927`.
- **I-32** `ATIVA` é o único estado de onde se sai; o resto dá `TRANSICAO_INVALIDA`. `stock.interface.ts:109-114`.
- **I-33** Há reservas activas ⇒ não se desliga o módulo de Vendas nem o de Produção. `plataforma/modulos.service.ts:80-95`; ADR-0051 §5.

### Contagem de stock

- **I-34** Âmbito: uma localização ou todas; opcionalmente uma categoria. Os itens são **as linhas de saldo que existem**, incluindo as que estão a zero. Um produto que nunca se moveu nessa localização não entra e não se pode acrescentar. `contagem:128-161`.
- **I-35** Não se abre outra contagem `EM_CONTAGEM` na mesma localização: `CONTAGEM_EM_ABERTO`. A verificação só existe quando se indica a localização. `contagem:110-126`.
- **I-36** O número vem da série `CONTAGEM_STOCK`, prefixo `CTG`. `contagem:165`, `tenant-bootstrap.ts:177`.
- **I-37** `saldoSistema` é fixado à abertura e não muda. `diferenca = contada − saldoSistema`. `contagem:189`, `contagem:230-232`.
- **I-38** Só se conta e justifica em `EM_CONTAGEM` (`CONTAGEM_NAO_ABERTA`). Um item `AJUSTADO` não se toca (`ITEM_JA_AJUSTADO`). Recontar substitui o valor e volta a pôr `CONTADO`, mesmo num item já justificado. `contagem:204-279`.
- **I-39** Justificar (5 a 2000 caracteres) dá `JUSTIFICADO`, com ou sem contagem feita. Um item justificado **não gera ajuste**: a diferença fica aceite como está. `contagem:272-278`, `contagem:437-444`; #81.
- **I-40** Reconciliar exige zero itens `PENDENTE`: `ITENS_PENDENTES`, com a quantidade. `contagem:426-435`.
- **I-41** Limiar de 5%, constante do servidor: `|diferenca| / |saldoSistema| × 100 > 5`, estritamente. Exactamente 5% passa. `saldoSistema = 0` com diferença está sempre acima. `contagem:287`, `contagem:448-467`.
- **I-42** Acima do limiar é preciso `inventario:contagens:aprovar-discrepancia`; senão `DISCREPANCIA_SEM_APROVACAO`. O aprovador é quem reconcilia, nunca um campo do pedido. `contagem:457-473`.
- **I-43** O ajuste é a **diferença aplicada ao saldo actual**, não a reposição do valor contado. Uma venda feita depois da contagem não se perde. `contagem:478-513`. Ver D-3.
- **I-44** Antes de escrever, recusam-se de uma vez todos os itens cujo saldo actual + diferença fique abaixo do reservado: `CONTAGEM_ABAIXO_DO_RESERVADO`, com as reservas em causa. `contagem:295-376`; #616.
- **I-45** Ajuste positivo é `ENTRADA`, negativo é `SAIDA`, ambos com `AjusteInventario`, id da contagem e motivo `Ajuste de contagem <número>`. O item fica `AJUSTADO` e ligado ao movimento. `contagem:483-519`.
- **I-46** Transições: `EM_CONTAGEM` → `RECONCILIADA` ou `CANCELADA`; `RECONCILIADA` → `CONCLUIDA` ou `CANCELADA`. Finais: `CONCLUIDA`, `CANCELADA`. `contagem.if:73-79`.
- **I-47** Cancelar exige motivo (5 a 2000), que **substitui** as observações. Cancelar uma contagem reconciliada **não desfaz os ajustes**. `contagem:561-576`.

### Categorias e conta de vendas por família

- **I-48** O nome da categoria é único, contando as arquivadas: `CATEGORIA_DUPLICADA`. A comparação distingue maiúsculas. Mudar só outros campos não é duplicado. `catálogo:76-84`, `126-141`; #119.
- **I-49** Arquivar uma categoria com produtos é permitido. `catálogo:143-146`.
- **I-50** Todo o produto do gespro tem categoria. `v.produtos:44`.
- **I-51** Conta de cada linha, por esta ordem: a já fixada na linha; a da categoria **actual** do produto; `711`. Linha sem produto: `711`. `conta-vendas:141-181`; #333, adenda ao ADR-0041 §9.
- **I-52** Só serve uma conta activa, que aceite lançamentos e cujo código comece por `71`: senão `CONTA_VENDAS_INVALIDA`. Retirar a conta faz a família voltar a 711. `conta-vendas:92-133`.
- **I-53** A receita sai numa partida por conta, pela ordem da primeira linha que a usa, somando os subtotais sem IVA. `conta-vendas:206-216`. Partidas a zero ficam de fora; se **todas** forem zero, sai uma só partida em 711, mesmo que a família tenha outra conta (`faturacao.service.ts:225-239`).
- **I-54** A conta fica gravada na linha da factura. A nota de crédito estorna **nessa** conta, mesmo que a configuração tenha mudado; a regra actual só se usa para produtos que a factura não tem. `conta-vendas:189-199`, `faturacao.service.ts:1697-1708`; #917.

### Regularização de inventário (sistema periódico, ADR-0042 e adenda de 2026-12-06)

O ADR continua **Proposto**: falta confirmar que o sistema periódico é admissível em Moçambique.

- **I-55** `CMV = Ei + Compras − Ef`, um lançamento por mês. `reg.nucleo:132-182`.
- **I-56** Sistema por empresa: `NAO_APLICAVEL` ou `PERIODICO`; `PERMANENTE` dá `SISTEMA_INVENTARIO_INDISPONIVEL`. Não se volta a `NAO_APLICAVEL` com regularizações activas: `SISTEMA_COM_REGULARIZACOES`. `reg:126-154`.
- **I-57** Quantidade no fim do período = movimentos com `createdAt <= dataFim`, em todas as localizações. No início: `createdAt < dataInicio`. Os limites são os do mês em Maputo; o fim é 23:59:59,999. `reg:157-177`, `contab:214-217`.
- **I-58** Valor recebido: `Σ quantidadeAceita × (quantidade × preço − desconto) / quantidade` das recepções com **data de recepção** no período, sem IVA, arredondado a 2 casas **por produto, depois da soma**. `reg:188-214`.
- **I-59** Custo médio do período = `(valor Ei + valor recebido) / (quantidade Ei + quantidade recebida)`, a **6 casas**. O custo declarado só se usa quando essa base é zero: nunca substitui um médio. `reg.nucleo:55-76`.
- **I-60** Valor do Ef = quantidade × custo já arredondado, a **2 casas, por produto**; o total soma valores já arredondados. Quantidade final ≤ 0 vale 0. `reg.nucleo:72-81`.
- **I-61** Arredondamento: `Prisma.Decimal` por omissão, isto é, meio para cima (afastando-se de zero) e 20 algarismos significativos em divisões e multiplicações. Não há `Decimal.set` em `src/`. Em Java: `new MathContext(20, HALF_UP)` e depois `setScale(6, HALF_UP)` e `setScale(2, HALF_UP)`.
- **I-62** Ei: na primeira regularização, stock no início do período × custo declarado, a 2 casas; nas seguintes, quantidade e valor do Ef gravado na anterior. `reg:310-321`.
- **I-63** Produtos com stock e sem custo recusam a operação e vêm **todos** na resposta. Falta no Ei: `INVENTARIO_INICIAL_EM_FALTA`; só no Ef: `PRODUTO_SEM_CUSTO`. Um produto em falta nos dois só aparece no primeiro. `reg:384-388`, `reg:418-432`.
- **I-64** Impedimentos, nesta ordem (o primeiro é o código do erro, todos vão nos detalhes): `PERIODO_FECHADO`, `PERIODO_POR_TERMINAR`, `SISTEMA_INVENTARIO_NAO_PERIODICO`, `PERIODO_JA_REGULARIZADO`, `REGULARIZACAO_POSTERIOR_ACTIVA`, e um de sequência: `REGULARIZACAO_ANTERIOR_EM_FALTA` ou `PRIMEIRA_REGULARIZACAO_FORA_DO_PRIMEIRO_PERIODO_ABERTO`. O período 13 dá `REGULARIZACAO_PERIODO_ENCERRAMENTO`. `reg:240-287`.
- **I-65** Compras do período = saldo devedor de 211 até ao fim do período; na primeira, menos o saldo anterior ao início. É o razão que manda, não as recepções. `reg:217-234`, `reg:390`, `reg.nucleo:138-142`.
- **I-66** Na primeira, `Δ = saldo 211 anterior − Ei`. Se for positivo, vai a débito de 59 até ao saldo que vem de exercícios encerrados, e o resto a 6112. Se for negativo, vai todo a crédito de 59. `reg.nucleo:140-152`.
- **I-67** CMV negativo não é recusado: as partidas invertem-se. Sem partidas, a regularização grava-se **sem lançamento**. `reg.nucleo:117-130`, `reg:435`.
- **I-68** Só se estorna a mais recente, com o período aberto; a nova recebe a versão seguinte. O estorno genérico do lançamento é recusado: `LANCAMENTO_DE_REGULARIZACAO`. `reg:522-564`, `contab:1172-1179`.
- **I-69** Fecho do período: `INVENTARIO_NAO_REGULARIZADO`; `INVENTARIO_REGULARIZACAO_DESACTUALIZADA` se entrou uma partida em 211 depois; `SISTEMA_INVENTARIO_POR_ESCOLHER` se houve movimentos e não há sistema escolhido. `contab:2271-2303`.

### Stock inicial

- **I-70** Não há operação própria. O stock inicial é uma `ENTRADA` manual por produto, sem custo, e o custo só se declara na primeira regularização. O seed regista-a na véspera de 1 de Janeiro porque, a meio de um mês, a regularização vê mercadoria sem compra e o CMV sai negativo (`prisma/seed/demo-vendas.ts:995-1000`). A API não permite escolher essa data (I-15).

## 3. Transacções e ordem das trancas

Ordem global do gespro (`CLAUDE.md:543-564`, #835), que nunca volta atrás:

1. documento de origem (devolução, encomenda, contagem…);
2. venda → comissão → factura;
3. tranca consultiva dos módulos, partilhada, só para reservar;
4. **todos os saldos de uma vez**, por `trancarSaldosStock`;
5. séries (`VENDA → NOTA_CREDITO → FATURA`/`FATURA_RECIBO → TROCA`);
6. diários (`VENDAS` antes de `CAIXA` e `BANCO`).

Casa com a ordem que já temos em `docs/contratos/servidor.md`: id do documento → **saldos** → série → diário.

`trancarSaldosStock` (`stock:757-783`) tem quatro pormenores que se perdem com facilidade:

- cria a zero as linhas que faltam, porque sem linha não há o que trancar;
- `ON CONFLICT DO UPDATE … WHERE false` tranca a linha existente sem a reescrever. **`DO NOTHING` não tranca**;
- a ordem é por produto e localização, por bytes, feita no SQL. Em Java, `UUID.compareTo` compara com sinal e dá outra ordem: ordenar sempre na base;
- produto ou localização inexistentes ficam de fora em silêncio; quem os recusa é o movimento.

Se a transacção for desfeita, as linhas a zero também desaparecem (`trancar-saldos-835.test.ts:90`).

| Operação | Trancas, por ordem |
| --- | --- |
| Entrada ou baixa manual | só a linha do saldo, pelo próprio `UPDATE` |
| Transferência | os dois saldos por `trancarSaldosStock` |
| Venda POS | sessões POS e caixa → saldos → séries → diário |
| Reconciliar | a contagem, por `UPDATE … WHERE status = 'EM_CONTAGEM'` → saldos |
| Regularizar, estornar, mudar de sistema | tranca consultiva `regularizacao-inventario` → período `FOR UPDATE` → diário |
| Criar armazém | consultiva do limite |
| Alterar armazém | linha `FOR NO KEY UPDATE` → consultiva do limite |

Fora de transacção ou sem tranca no gespro: a leitura dos saldos ao abrir a contagem, contar, justificar, concluir e cancelar (D-4, D-5).

## 4. Lançamentos contabilísticos

| Acontecimento | Lançamento |
| --- | --- |
| Entrada, baixa, transferência, ajuste de contagem | nenhum |
| Venda, nota de crédito | só receita, IVA e contrapartida; **nenhum custo**. A receita vai para a conta da família (I-51) |
| Recepção de compra (COMPRAS, fora) | D 211 base sem IVA, D 44311 IVA, C 421, por recepção (adenda ao ADR-0042, #567) |
| Regularização mensal | a tabela seguinte |

Regularização: diário `OPERACOES` (`OP` em Java), origem `AJUSTE`, documento `RegularizacaoInventario` com o **id do período**, data = último instante do período, histórico `Regularização de inventário AAAA-MM`. `reg:434-449`. Partidas por esta ordem, omitindo as que derem zero:

| # | Conta | Lado | Valor | Quando |
| --- | --- | --- | --- | --- |
| 1 | 223 Mercadorias em armazém | D | Ei | só na primeira |
| 2 | 211 Compras, mercadorias | C (D se negativo) | saldo de 211 anterior | só na primeira |
| 3 | 59 Resultados transitados | D (C se negativo) | parte de Δ | só na primeira |
| 4 | 6112 Custo das mercadorias vendidas | D | resto de Δ | só na primeira |
| 5 | 223 / 211 | D / C | compras do período | se negativo, invertem |
| 6 | 6112 / 223 | D / C | CMV | se negativo, invertem |

No fim, 211 fica a zero e 223 fica com o Ef. As contas 211, 223, 59 e 6112 já existem e aceitam lançamentos em `V6__plano_de_contas.sql`.

Quebras e sobras de contagem entram no CMV e **não** vão para 6842 nem 764: isso é do sistema permanente, ainda por construir (ADR-0042 §6 e §7).

## 5. Permissões e códigos de erro

| Operação | Permissão no gespro | Onde |
| --- | --- | --- |
| Ver stock, armazéns, movimentos, contagens | `inventario:ver` | `lib/permissoes-rotas.ts:21-23` |
| Armazéns, entrada, baixa, transferência | `inventario:write` | `actions:118-163` |
| Contagem: abrir, registar, justificar, reconciliar, concluir, cancelar | `inventario:contagens:<acção>` | `actions:386-433` |
| Aprovar discrepância | `inventario:contagens:aprovar-discrepancia` (além de `reconciliar`) | `actions:414` |
| Categorias e produtos | `produtos:write` | `actions:53-93` |
| Conta de vendas da família | `financas:configurar` | `contabilidade.actions.ts:269-271` |
| Prever regularização | `financas:ver`, também em Leitura | `financas-inventario.actions.ts` |
| Regularizar, estornar, escolher sistema | `financas:fechar_periodo` | idem |

`inventario:movimentar`, `ajustar`, `configurar`, `exportar` e `contagens:ver` existem no catálogo e **nenhum código as verifica**. O `OPERADOR` tem tudo do inventário menos `inventario:admin` e `aprovar-discrepancia` (`prisma/seed/rbac.ts:481-485`); `V4` já o reflecte.

Códigos de erro: `STOCK_INSUFICIENTE`, `NAO_ENCONTRADO`, `VALIDACAO`, `TRANSICAO_INVALIDA`, `ESTADO_INCONSISTENTE` (reserva incoerente), `LOCALIZACAO_NAO_ENCONTRADA`, `LIMITE_PLANO_ARMAZENS`, `CONTAGEM_EM_ABERTO`, `CONTAGEM_NAO_ABERTA`, `ITEM_JA_AJUSTADO`, `ITENS_PENDENTES`, `DISCREPANCIA_SEM_APROVACAO`, `CONTAGEM_ABAIXO_DO_RESERVADO`, `CATEGORIA_DUPLICADA`, `SKU_DUPLICADO`, `CONTA_VENDAS_INVALIDA` e os da regularização (I-56, I-63, I-64, I-68, I-69).

## 6. Casos-limite e testes que os cobrem

Testes em `test/integration/`, salvo indicação.

| Caso | Teste |
| --- | --- |
| Saldo 10 reservado 10: baixa de 10 recusada | `stock-nao-negativo-556.test.ts:71` |
| Saldo 10, reserva 4: baixa de 6 passa, de 7 não | `:79` |
| A base recusa saldo negativo e reservado acima do saldo | `:111`, `:119` |
| Vendas AB e BA simultâneas | `ordem-trancas-835.test.ts:139` |
| Contagem contra venda | `:202` |
| Transferências cruzadas L1→L2 e L2→L1 | `:256` |
| Linhas existentes trancadas sem reescrita; ordem por bytes; criação concorrente | `trancar-saldos-835.test.ts:78`, `:157`, `:180` |
| Operações recusadas não deixam saldos a zero | `:224` |
| Contado abaixo do reservado; igual ao reservado passa | `contagem-abaixo-reservado-616.test.ts:146`, `:194` |
| Item justificado não ajusta | `contagem-justificado-81.test.ts:199` |
| 10% sem permissão; exactamente 5% passa | `:244`, `:300` |
| Saldo 0 e contado 3, sem e com permissão | `:342`, `:357` |
| Aprovador e limiar vindos do cliente ignorados | `:263`, `:291`, `:329` |
| Conta fora do grupo 71; duas famílias; nota de crédito; volta a 711 | `conta-vendas-familia-333.test.ts:191`, `:209`, `:220`, `:247` |
| Categoria duplicada, activa e arquivada | `categorias-produto-119.test.ts:107`, `:131` |
| Limite de armazéns com N pedidos simultâneos | `limites-plano-corrida-560.test.ts:206`, `:218` |
| Regularização: primeira, seguinte, estorno, desactualizada, período fechado, mês corrente | `regularizacao-inventario-764.test.ts:222`, `:253`, `:268`, `:350`, `:399`, `:424` |
| Núcleo da regularização e propriedades | `src/server/services/financas/__tests__/regularizacao-inventario.nucleo.test.ts:42-213` |

**Sem teste encontrado:** quantidades com mais de 2 casas, variantes numa contagem, vendas durante a contagem, recontagem concorrente com a reconciliação, cancelar depois de reconciliar, baixa em armazém inactivo e arredondamento do custo médio (os golden do núcleo dão 120, 40, 25 e 12,5, todos exactos).

### Valores que obrigam a arredondar

Calculados à mão a partir das fórmulas, **não** corridos no gespro:

| Ei (qtd / valor) | Recebido (qtd / valor) | Ef qtd | Custo a 6 casas | Valor Ef | O que prova |
| --- | --- | --- | --- | --- | --- |
| 10 / 1000,00 | 20 / 2600,00 | 12 | 120,000000 | 1440,00 | o caso exacto do teste |
| 3 / 10,00 | 4 / 25,55 | 6,5 | 5,078571 | 33,01 | dízima; CMV 2,54 |
| 7 / 100,00 | 0 | 3 | 14,285714 | 42,86 | terceira casa a subir |
| 0 (declarado 12,01) | 0 | 0,5 | 12,010000 | 6,01 | meio cêntimo exacto (6,005): `HALF_EVEN` daria 6,00 |
| 700 000 / 100 000,00 | 0 | 700 000 | 0,142857 | 99 999,90 | sem um único movimento, o CMV é 0,10 (D-11) |

Limiar: 2,15 sobre 44,75 = 4,80% passa; 0,53 sobre 10,50 = 5,05% não passa.

## 7. Defeitos ou regras duvidosas

Não corrigir em silêncio: cada um que se corrija entra em `paridade.md`, com teste.

- **D-1 Quantidades com mais de 2 casas desalinham saldo e movimentos.** O pedido não limita as casas (`v.stock:57`, `v.vendas:60`), a coluna tem 2 e a base arredonda o saldo e o movimento **em separado**. Saldo 10,00 e baixa de 1,255: saldo 8,75, movimento 1,26, reconstrução 8,74. Uma baixa de 0,004 grava um movimento de 0,00. A linha da factura tem 6 casas, a contagem 6 e a regularização 4: uma venda de 0,335 kg factura 0,335 e baixa 0,34. Deduzido das regras do PostgreSQL; **por confirmar** correndo o gespro.
- **D-2 A contagem ignora variantes.** A leitura dos saldos não filtra nem guarda a variante (`contagem:151-159`); com várias, `skipDuplicates` fica com uma qualquer (`contagem:192`) e o ajuste vai sempre para o saldo sem variante (`contagem:484-510`).
- **D-3 Vender entre a abertura e a contagem de um item corrompe o stock.** A diferença mede-se contra o saldo da abertura. Saldo 100, abre, vende 5, conta 95 (certo): diferença −5, e o saldo passa de 95 para **90**. O comentário do `schema` diz que a fotografia «evita drift»; só o evita para vendas posteriores à contagem do item.
- **D-4 Corridas na contagem.** `CONTAGEM_EM_ABERTO` verifica-se fora da transacção e não há índice único (`contagem:110-126`). Os saldos lêem-se antes da transacção (`contagem:138-160`). Contar e justificar lêem o estado sem tranca, logo podem alterar um item depois da reconciliação (`contagem:208-241`). Concluir e cancelar lêem e escrevem sem tranca (`contagem:546-556`, `566-575`).
- **D-5 Uma contagem de «todas as localizações» não conflitua com nenhuma outra**, nem as outras com ela (`contagem:110`). As duas aplicariam a mesma diferença.
- **D-6 A contagem cega só é cega no ecrã.** O serviço devolve sempre `saldoSistema` e `diferenca` (`contagem:73-84`); quem esconde é `itens-table.tsx:107-109`.
- **D-7 A justificação contorna o limiar.** Quem justifica não precisa de `aprovar-discrepancia`: uma falta de 50% justificada reconcilia-se sem ajuste e sem aprovação (`contagem:437-444`).
- **D-8 O utilizador pode atribuir um movimento manual a uma venda.** A entrada e a baixa manuais aceitam `documentoReferenciaTipo` e `documentoReferenciaId` do cliente (`actions:144-156`, `v.stock:81-84`). Uma baixa manual com `Venda` e o id de uma venda entra na escolha da localização ao anular (`venda:938-951`).
- **D-9 Armazéns inactivos continuam a aceitar tudo**, incluindo a localização indicada na venda. `exigirReferenciasDoTenant` só vê se existe (`referencias-tenant.ts:33-46`), nem sequer olha para `deletedAt`.
- **D-10 Dois conceitos de «stock baixo»** (I-20 por produto, I-21 por linha). O indicador do painel usa o segundo (`analytics.service.ts:131-133`). O alerta inclui produtos inactivos.
- **D-11 O valor do inventário deriva sem movimentos**, porque o Ef recalcula-se a partir do custo a 6 casas em vez de herdar o valor (tabela da secção 6).
- **D-12 Stock que entra sem compra toma o custo médio do Ei**, seja qual for o seu custo real, e desce o CMV (I-59). Se a base for zero pede custo; se não for, ninguém avisa ao nível do produto. O ADR admite-o para a carga inicial.
- **D-13 Quantidade e valor da mesma recepção podem cair em meses diferentes**: a quantidade conta pela hora do registo, o valor pela data da recepção. Reconhecido no ADR-0042, «Riscos e pendentes».
- **D-14 `transferenciaRefId` é `transf-` mais milissegundos** (`stock:455`): duas transferências no mesmo milissegundo partilham a referência.
- **D-15 Cancelar uma contagem reconciliada deixa os ajustes** e apaga as observações (I-47).
- **D-16 `quantidadeContada` valida-se com `parseFloat`** (`v.contagem:44-56`): `12abc` passa e rebenta depois como erro interno.
- **D-17 A mensagem de `CONTAGEM_ABAIXO_DO_RESERVADO` engana sem reservas.** Se o saldo tiver descido e o resultado for negativo, pede para libertar reservas que não existem (`contagem:314-321`).
- **D-18 SKU arquivado.** `criarProduto` só procura entre os não arquivados, mas a unicidade cobre todos (`catálogo:223`, `schema` `@@unique`). Dá erro interno em vez de `SKU_DUPLICADO`. Em Java já está certo.
- **D-19 O limite de armazéns contorna-se** com uma localização `FILIAL` ou `PRATELEIRA`: não conta (`limites-plano.ts:142`) e a venda aceita-a em `localizacaoOrigemId`.

**Divergência já existente do lado Java:** criar e alterar produtos exige `produtos:criar` e `produtos:editar`, que o `OPERADOR` não tem em `V4`. No gespro a acção pede `produtos:write`, que ele tem. Um operador cria produtos lá e não aqui, e `paridade.md` não o diz.

## 8. Cenário de paridade proposto

O ficheiro novo segue o molde de `paridade/cenario.py`. Quantidades com 2 casas no máximo, menos no último passo. Como o movimento toma a hora do registo, na parte B o gerador tem de reescrever `createdAt` depois de cada operação, como faz `regularizacao-inventario-764.test.ts:65`.

### Parte A: stock, venda e contagem

Armazéns L1 (o mais antigo) e L2. Produtos A, B, C, E e F; F nunca se move. A e B em famílias diferentes; a família de A tem a conta 712.

| # | Operação | Esperado |
| --- | --- | --- |
| 1 | Entradas em L1: A 100, B 10,50, C 10 | saldos iguais |
| 2 | Baixa A 30, `Perda` | A 70 |
| 3 | Baixa B 10,51 | `STOCK_INSUFICIENTE`, disponível 10,5, nada muda |
| 4 | Transferir A 25,25 de L1 para L2 | L1 44,75; L2 25,25; dois movimentos |
| 5 | Transferir L1 para L1 | recusada na validação |
| 6 | Transferir B 11 para L2 | `STOCK_INSUFICIENTE`; B em L2 sem linha de saldo |
| 7 | Venda POS: A 2, B 0,50, A 1 | A 41,75; B 10,00; três movimentos; receita em 712 e 711; nenhum custo |
| 8 | Venda POS: A 1, C 11 | `STOCK_INSUFICIENTE`; A fica em 41,75; o número não se gasta |
| 9 | Anular a venda do passo 7 | A 44,75; B 10,50; três entradas em L1 |
| 10 | Abrir contagem de L1 | itens A, B, C; F não aparece |
| 11 | Abrir outra em L1 | `CONTAGEM_EM_ABERTO` |
| 12 | Reconciliar | `ITENS_PENDENTES`, 3 |
| 13 | Contar A 42,60 e B 9,97; justificar C sem contar | diferenças −2,15 e −0,53 |
| 14 | Venda POS: C 1 | C 9 |
| 15 | Reconciliar sem permissão de aprovar | `DISCREPANCIA_SEM_APROVACAO` por B, 5,05%; nada muda |
| 16 | Reconciliar com ela | A 42,60; B 9,97; C 9; 2 ajustes; saídas 2,68; aprovador gravado |
| 17 | Reconciliar de novo | `TRANSICAO_INVALIDA` |
| 18 | Concluir; depois cancelar | concluída; `TRANSICAO_INVALIDA` |
| 19 | Entrada C 11 (fica 20); nova contagem; contar 21 e o resto igual | 5% exactos: passa sem aprovação; C 21; um ajuste |
| 20 | E: entrada 3 e baixa 3 em L1; nova contagem; contar E 1 | acima do limiar por saldo zero: exige aprovação |
| 21 | Venda POS: A 1; retirar a conta da família de A; anular a venda | a venda credita 712; a nota de crédito estorna em 712, não em 711 |
| 22 | Venda com 0,335 | **diferença esperada**, conforme a dúvida 3 |

No fim, comparar os saldos, os movimentos por ordem, os números `CTG`, os lançamentos e o invariante I-11.

Vender **antes** de contar o item (D-3) merece um passo próprio, que ficará como diferença esperada se se corrigir.

### Parte B: regularização (só quando entrar)

Repetir os números do teste de referência: em Março entram 10 de A e compram-se 1500 em 211; em Abril recebem-se 20 de A a 130, saem 18 e entram 3 de B; em Maio saem 2. Custos declarados: A 100, B 40.

| Mês | Ei | Compras | Ef | CMV | Ajuste | Saldos no fim |
| --- | --- | --- | --- | --- | --- | --- |
| Abril | 1000 | 2600 | 1560 | 2040 | 500 a 6112 | 211 = 0; 223 = 1560; 6112 = 2540 |
| Maio | 1560 | 0 | 1320 | 240 | | 223 = 1320; 6112 = 2780 |
| Junho | 1320 | 0 | 1320 | 0 | | sem lançamento |

Juntar os produtos da tabela de arredondamentos da secção 6, um caso com CMV negativo e um com `Δ` a dividir-se por 59 e 6112.

## 9. Proposta para Java

### Tabelas

Seguem o estilo de `V5` e `V7`: `uuid`, singular, sem `tenantId`, `CHECK` em vez de enum e triggers `recusar_alteracao`.

**Núcleo:**

```sql
CREATE TABLE categoria_produto (
    id           uuid        PRIMARY KEY,
    nome         text        NOT NULL UNIQUE,
    descricao    text,
    conta_vendas text        REFERENCES conta_pgc CHECK (conta_vendas LIKE '71%'), -- vazia: 711
    activa       boolean     NOT NULL DEFAULT true,
    criado_em    timestamptz NOT NULL
);
ALTER TABLE produto
    ADD categoria     uuid REFERENCES categoria_produto, -- vazia: 711
    ADD codigo_barras text UNIQUE,
    ADD stock_minimo  numeric(18,4) NOT NULL DEFAULT 0 CHECK (stock_minimo >= 0);
```

`ContaVendasCategoria` passa a coluna da categoria: é uma relação de um para um. O serviço continua a exigir que a conta aceite lançamentos. `serie_documento.tipo` passa a aceitar `CONTAGEM_STOCK`, prefixo `CTG`.

**Inventário:**

```sql
CREATE TABLE armazem (
    id        uuid        PRIMARY KEY,
    codigo    text        NOT NULL UNIQUE,
    nome      text        NOT NULL,
    endereco  text,
    activo    boolean     NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL
);
CREATE TABLE saldo_stock (
    produto uuid          NOT NULL REFERENCES produto,
    armazem uuid          NOT NULL REFERENCES armazem,
    saldo   numeric(18,4) NOT NULL DEFAULT 0 CHECK (saldo >= 0),
    PRIMARY KEY (produto, armazem)
);
CREATE TABLE movimento_stock ( -- só acréscimos, por trigger
    id             uuid          PRIMARY KEY,
    produto        uuid          NOT NULL REFERENCES produto,
    armazem        uuid          NOT NULL REFERENCES armazem,
    tipo           text          NOT NULL CHECK (tipo IN ('ENTRADA', 'SAIDA', 'TRANSFERENCIA_ENTRADA', 'TRANSFERENCIA_SAIDA')),
    quantidade     numeric(18,4) NOT NULL CHECK (quantidade > 0),
    transferencia  uuid, -- comum às duas pernas
    documento_tipo text          NOT NULL CHECK (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario', 'StockInicial', 'Perda', 'Manual')),
    documento_id   uuid,
    motivo         text,
    criado_por     uuid          NOT NULL,
    criado_em      timestamptz   NOT NULL,
    CHECK ((transferencia IS NOT NULL) = (tipo LIKE 'TRANSFERENCIA%')),
    CHECK ((documento_id IS NOT NULL) = (documento_tipo IN ('Venda', 'DevolucaoVenda', 'AjusteInventario')))
);
CREATE INDEX movimento_stock_produto ON movimento_stock (produto, criado_em);
CREATE INDEX movimento_stock_data ON movimento_stock (criado_em DESC, id);
CREATE INDEX movimento_stock_documento ON movimento_stock (documento_id);

CREATE TABLE contagem_stock (
    id           uuid        PRIMARY KEY,
    numero       text        NOT NULL UNIQUE, -- CTG/2026/000001
    armazem      uuid        NOT NULL REFERENCES armazem,
    categoria    uuid        REFERENCES categoria_produto,
    cega         boolean     NOT NULL,
    estado       text        NOT NULL CHECK (estado IN ('EM_CONTAGEM', 'RECONCILIADA', 'CONCLUIDA', 'CANCELADA')),
    responsavel  uuid        NOT NULL,
    aprovada_por uuid,
    observacoes  text,
    motivo_cancelamento text CHECK ((motivo_cancelamento IS NOT NULL) = (estado = 'CANCELADA')),
    aberta_em    timestamptz NOT NULL,
    concluida_em timestamptz
);
CREATE UNIQUE INDEX uma_contagem_aberta ON contagem_stock (armazem) WHERE estado = 'EM_CONTAGEM';

CREATE TABLE contagem_stock_item (
    contagem      uuid          NOT NULL REFERENCES contagem_stock,
    produto       uuid          NOT NULL REFERENCES produto,
    saldo_sistema numeric(18,4) NOT NULL,
    contada       numeric(18,4) CHECK (contada >= 0),
    estado        text          NOT NULL CHECK (estado IN ('PENDENTE', 'CONTADO', 'JUSTIFICADO', 'AJUSTADO')),
    justificacao  text,
    movimento     uuid          REFERENCES movimento_stock,
    PRIMARY KEY (contagem, produto),
    CHECK ((estado = 'AJUSTADO') = (movimento IS NOT NULL))
);
```

Notas:

- `codigo_barras` único é mais apertado do que no gespro: com um leitor, dois produtos com o mesmo código não se distinguem. É uma diferença a registar.
- A diferença não se grava: é `contada − saldo_sistema`.
- Uma contagem é de um só armazém. Assim o índice único resolve D-4 e D-5. A de «todas» faz-se com uma por armazém; é uma diferença a registar.
- Uma transferência passa a ter um armazém por linha; o par reconstrói-se por `transferencia`.
- `movimento_stock.documento_id` não tem chave estrangeira: a venda é de outro módulo.
- `DonosDasTabelasTest` recebe `categoria_produto` como `nucleo` e o resto como `inventario`.

Para a regularização, quando entrar: `regularizacao_inventario` (única por período e versão, e só uma `REGULARIZADA` por período, por índice parcial) e `regularizacao_inventario_linha`, com as escalas da secção 1. São do Inventário, porque o Núcleo não pode depender dele. O fecho do período (Núcleo) define a interface de impedimentos e o Inventário implementa-a. O valor das recepções pede-se por uma interface definida no Inventário e implementada por Compras.

### O que o módulo publica (`mz.gestpro.inventario`)

| Interface | Para quem |
| --- | --- |
| `Stock.trancar(produtos, armazem)` | quem vai numerar ou lançar a seguir |
| `Stock.baixar(…)`, `Stock.entrar(…)`, na transacção de quem chama (`MANDATORY`) | POS, devoluções |
| `Stock.saidas(vendaId)` | anulação: de que armazém saiu cada produto |
| `Armazens.porOmissao()` | POS |

`UsoDoModulo` para `INVENTARIO`: há algum armazém ou movimento. `DireitoAosModulos.Direito` só traz o limite de utilizadores: falta-lhe `armazens`, que a Licença já traz (`InformacaoDaLicenca.Limites`), e o cálculo de `excedida` tem de o contar.

Ordem das trancas a acrescentar a `servidor.md`: id do documento → sessões → saldos → séries → diário.

### Endpoints

| Método e caminho | `operationId` | Classe | Permissão |
| --- | --- | --- | --- |
| `GET /categorias`, `GET /categorias/{id}` | `listarCategorias`, `consultarCategoria` | CONSULTA | `produtos:ver` |
| `POST /categorias`, `PUT /categorias/{id}` | `criarCategoria`, `alterarCategoria` | ESCRITA | `produtos:criar`, `produtos:editar` |
| `PUT` e `DELETE /categorias/{id}/activacao` | `activarCategoria`, `desactivarCategoria` | ESCRITA | `produtos:editar` |
| `PUT /categorias/{id}/conta-vendas` | `definirContaDeVendas` | ESCRITA | `financas:configurar` |
| `GET /armazens` | `listarArmazens` | CONSULTA | `inventario:ver` |
| `POST /armazens`, `PUT /armazens/{id}` | `criarArmazem`, `alterarArmazem` | ESCRITA | `inventario:configurar` |
| `PUT` e `DELETE /armazens/{id}/activacao` | `activarArmazem`, `desactivarArmazem` | ESCRITA | `inventario:configurar` |
| `GET /stock/saldos` (produto, armazém, abaixo do mínimo) | `listarSaldos` | CONSULTA | `inventario:ver` |
| `GET /stock/alertas` | `listarAlertasDeStock` | CONSULTA | `inventario:ver` |
| `GET /stock/movimentos` | `listarMovimentosDeStock` | CONSULTA | `inventario:ver` |
| `POST /stock/entradas`, `POST /stock/saidas` | `registarEntradaDeStock`, `registarSaidaDeStock` | ESCRITA | `inventario:movimentar` |
| `POST /stock/transferencias` | `transferirStock` | ESCRITA | `inventario:movimentar` |
| `GET /contagens`, `GET /contagens/{id}` | `listarContagens`, `consultarContagem` | CONSULTA | `inventario:contagens:ver` |
| `POST /contagens` | `abrirContagem` | ESCRITA | `inventario:contagens:abrir` |
| `PUT /contagens/{id}/itens/{produto}` | `contarItem` | ESCRITA | `inventario:contagens:registar` |
| `PUT /contagens/{id}/itens/{produto}/justificacao` | `justificarItem` | ESCRITA | `inventario:contagens:justificar` |
| `POST /contagens/{id}/reconciliacao` | `reconciliarContagem` | ESCRITA | `inventario:contagens:reconciliar` |
| `POST /contagens/{id}/conclusao` | `concluirContagem` | ENCERRAMENTO | `inventario:contagens:concluir` |
| `POST /contagens/{id}/cancelamento` | `cancelarContagem` | ENCERRAMENTO | `inventario:contagens:cancelar` |

- As permissões mais finas que o gespro não usa (`movimentar`, `configurar`, `contagens:ver`) dão o mesmo resultado nos cinco papéis de `V4` e dizem o que fazem.
- Entradas, saídas e transferências levam um `id` escolhido pelo Posto, como a factura: repetir o pedido não move duas vezes. O gespro não tem esta protecção.
- As saídas e entradas manuais só aceitam `Manual`, `Perda` e `StockInicial` (D-8).
- Numa contagem cega em `EM_CONTAGEM`, a resposta não traz `saldoSistema` nem diferença (D-6).
- Reconciliar é ESCRITA porque move stock; em Leitura só se conclui ou cancela. Se deve passar como «fechar o que ficou a meio», é decisão de licenciamento.

## 10. Dúvidas reais

1. **A regularização entra na primeira versão?** Sem Compras, nada escreve em 211: as compras seriam sempre zero, o CMV seria `Ei − Ef` e a mercadoria nova baixaria o custo. Também faltam os períodos e a confirmação legal do sistema periódico (ADR-0042, questão 1).
   *Recomendo:* **não**. Portá-la com Compras e o fecho de períodos, e declarar em `paridade.md` que a primeira versão não reconhece custo das vendas. Os resultados da Instalação ficam sobreavaliados até lá, e o cliente-piloto e o contabilista têm de o saber.
2. **Guardar o custo unitário do stock inicial na importação?** O custo não se recupera depois, mas nada o leria na primeira versão.
   *Recomendo:* sim, como coluna opcional da importação e do movimento `StockInicial`, sem efeito em nenhuma conta e com esse aviso no ecrã. Se a resposta à dúvida 1 for sim, passa a obrigatório.
3. **Escala das quantidades: 2 ou 4 casas?** A factura em Java aceita 4; o gespro baixa stock a 2 e perde o acerto (D-1).
   *Recomendo:* 4 em todo o lado e recusar mais do que isso. É diferença esperada, só visível a partir da terceira casa.
4. **Serviços no POS.** No gespro tudo o que se vende tem de ter stock (I-25).
   *Recomendo:* um campo `controla_stock` no produto, por omissão verdadeiro, lido pela venda e editado na ficha. Sem ele, quem vende um serviço tem de inventar stock. É uma regra nova: precisa de aprovação.
5. **Localizações ou só armazéns?** Outros tipos não têm efeito no stock e furam o limite da Licença (D-19).
   *Recomendo:* só armazéns; as outras localizações chegam com ATIVOS.
6. **Corrigir D-3 (vender antes de contar)?** Numa loja aberta é o caso normal, e o resultado é stock errado.
   *Recomendo:* corrigir: ao contar cada item, voltar a fixar `saldo_sistema` com o saldo desse momento, com a linha trancada. A diferença fica certa com vendas antes e depois. Registar como diferença esperada.
7. **Justificar sem aprovação (D-7) e cancelar depois de reconciliar (D-15).**
   *Recomendo:* exigir `aprovar-discrepancia` também para reconciliar itens justificados acima do limiar, contando-os primeiro; e não permitir cancelar uma contagem reconciliada. São mudanças de comportamento: precisam de aprovação.
8. **Encomendas entram na primeira versão?** Decide se há reservas. Âmbito do relatório do POS.
   *Recomendo:* não; sem elas, saem `reserva_stock`, `saldo_reservado`, I-30 a I-33 e I-44.
9. **Armazém por omissão.** «O activo mais antigo» muda sem aviso se alguém o desactivar.
   *Recomendo:* cada Terminal POS indica o seu armazém. Manter a regra do gespro só como sugestão ao criar o terminal.
10. **O `OPERADOR` deve criar produtos?** No gespro sim, em Java não (fim da secção 7).
    *Recomendo:* dar-lhe `produtos:criar` e `produtos:editar` numa migração, para igualar.
