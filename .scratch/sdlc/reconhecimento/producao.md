# PRODUCAO: regras do gespro (commit 4362766)

Abreviaturas: `ps` = services/pessoas-projetos/producao.service.ts · `int` = producao.interface.ts · `st` = services/inventario/stock.service.ts · `val` = lib/validations/producao.ts · `act` = server/actions/producao.actions.ts · `sch` = prisma/schema/pessoas-projetos.prisma · `ecr` = app/(dashboard)/producao.
Testes (test/integration): `T164` producao-ordens · `T165` producao-bom-roteiro · `T166` producao-qualidade · `T557` ordem-producao-tranca · `T835` ordem-trancas. `TU` = producao.service.test.ts.
Destino: **P** portar · **D** diferença esperada · **N** não portar. Nada foi executado.

## 0. Âmbito e tamanho

- `ps` 1303, `int` 317, `act` 253, `val` 266 linhas; ecrãs ~4900. Do stock a produção usa só reservar/consumir/libertar/entrar/baixar (`st:785-927`, INVENTARIO).
- Módulo na análise: `PRODUCAO` → `INVENTARIO` (já assim em `Modulo.java`; o pacote `mz.gestpro.producao` está vazio).
- De outro módulo: ecrã «Mão de obra» lê assiduidade (RH, `rh.service.ts:1097-1116`); relatório em `plataforma/relatorios.service.ts:40` (Analytics).
- O que o módulo **faz** de facto: lista de materiais → ordem → reserva → baixa e entrada do acabado. Roteiros e centros de trabalho são cadastro sem efeito; não há custo gravado, lançamentos, MRP nem capacidade.
- Fora, recomendado: operações da ordem (O-30), custo de roteiro e apuramento (sem chamador), mão de obra, «MRP»/«CRP» como cálculo, `tempoLead`, fornecedor principal.

## 1. Regras

### 1.1 Lista de materiais (BOM)

- O-1 Cabeçalho: produto, código (único), versão (única por produto, `sch:1081-1082`), estado (omissão RASCUNHO, mas a criação aceita ATIVO, `val:CreateEstruturaProdutoSchema`), unidade de produção. Componente: produto, quantidade >0, unidade (texto livre), custo unitário ≥0 (digitado), perda 0..1 (`val:64-67`). T165 não cobre a criação. **P**
- O-2 A quantidade do componente é **por 1 unidade do acabado**; `unidadeProducao` não entra no cálculo e não há lote base (`ps:169-173`). **P**
- O-3 Não há conversão de unidades: o número sai do stock na unidade do produto, seja qual for a `unidadeMedida` escrita (`ps:680-688`). **D**: a unidade é a do produto, só de leitura.
- O-4 Quantidade e custo gravam-se com 2 casas (`sch:1100,1102`): 0,004 vira 0,00. **D**: 4 casas (como o stock Java), recusar casas a mais e zero.
- O-5 Perda (desperdício): `necessário = quantidade × fator / (1 − perda)`; no 1.º nível o fator é a quantidade da ordem (`ps:171-173`). Com perda = 1 (aceite por `val`) calcula **sem** perda. Vírgula flutuante, sem arredondar. TU testa uma cópia (`explodirInline`), não o código. **D**: decimal, 0 ≤ perda < 1, uma divisão só por linha e arredondar a 4 casas meio-para-cima no fim.
- O-6 Níveis: árvore por `componentePaiId`; os filhos multiplicam pelo necessário do pai (já com perda) (`ps:189`). A liberação explode sempre tudo e devolve **o pai e os filhos** (`ps:176-189,670`). A lista de um subconjunto nunca é seguida pelo produto: só os filhos escritos nesta lista. A coluna `nivel` nunca é escrita (`sch:1103`). A UI não cria filhos. **D/N**: primeira entrega a um só nível; um subconjunto fabrica-se com a sua própria ordem.
- O-7 Ciclos: só se compara o produto do novo componente com os **antepassados** (`ps:79-110`); o produto acabado pode ser componente de si próprio; um pai de outra lista é aceite e o filho nunca aparece. TU testa cópia. **D**: a um nível, basta recusar componente = acabado.
- O-8 Só componentes `ativo` entram (`ps:123`). Nada escreve `ativo=false` depois de criar.
- O-9 Estados: ver §2. Vários ATIVO do mesmo produto são aceites; a liberação usa um **qualquer** (`findFirst` sem ordem, `ps:664-667`). **D**: índice único parcial «um ATIVO por produto»; activar passa o anterior a SUBSTITUIDO.
- O-10 Versões: não há cópia nem fotografia. Editar cabeçalho recusa só SUBSTITUIDO (`ps:333-335`); acrescentar e remover componentes não verifica o estado (`ps:352-398`). Remover um pai promove os filhos a raiz (FK `ON DELETE SET NULL`), ao contrário de `int` («cascade»). **D**: componentes só se mudam em RASCUNHO; alterar uma ATIVA = nova versão.

### 1.2 Ordem de produção

- O-11 Criar (`ps:571-605`): número e ordem na mesma transacção, estado PLANEADA. Não valida produto, código, nome, unidade (vêm do cliente) nem o roteiro. `dataFim ≥ dataInicio` (`val`). Quantidade `Decimal(18,2)`: 0,001 vira 0. **P**; **D**: produto lido do Núcleo, controla stock, 4 casas, id escolhido pelo Posto.
- O-12 Editar (`ps:607-632`): prioridade, lote, n.º de série, responsável, datas, observações; recusa CONCLUIDA/CANCELADA; quantidade não muda; sem tranca e sem revalidar as datas. Sem ecrã. **P**
- O-13 Transição: `FOR UPDATE` na ordem, depois o mapa (`ps:644-659`). T557:154,195; T164:414. **P**
- O-14 **Liberar** (PLANEADA→LIBERADA, `ps:661-710`): explode a lista ATIVA × quantidade; armazém de código fixo `MP` (`ps:46-66`, erro `LOCALIZACAO_NAO_CONFIGURADA`); tranca módulos (partilhada) e saldos; reserva linha a linha e grava um `ConsumoProducao` com `reservaId`, prevista = real. Tudo ou nada: `STOCK_INSUFICIENTE`. T164:283,338. **P**; **D**: armazéns escolhidos na ordem.
- O-15 **Sem lista ATIVA libera na mesma, sem reservas** (`ps:669`), e a conclusão cria acabado a partir de nada. T557:195 conta com isto. **D**: recusar `SEM_LISTA_DE_MATERIAIS` (e lista sem componentes).
- O-16 A reserva não sai do stock: sobe `saldoReservado` se `saldo − reservado ≥ quantidade` (`st:609-630`); venda e baixa não tocam no reservado (`st:579-602`); a base impõe `0 ≤ reservado ≤ saldo` (migração saldo_stock_nao_negativo). A contagem recusa ficar abaixo do reservado (`contagem-stock.service.ts:290-372`). **P**
- O-17 Arredondamento real: a quantidade vai em flutuante (105,263157894…), a condição compara o valor cru e a coluna grava 2 casas. Com disponível 105,26 é recusada. `custoTotal` da linha = **cru** × custo, arredondado pela base (`ps:174-185,700-704`). **D**: arredondar antes de reservar e de custear.
- O-18 **Iniciar** (LIBERADA→EM_PRODUCAO): só `dataInicioReal` (`ps:777`). **Pausar/retomar**: só estado; a UI não tem botões (`ecr/ordens/[id]/_components/transicoes-ordem.tsx`). **P**
- O-19 **Consumo manual** (`ps:835-888`): ordem `FOR UPDATE`, LIBERADA ou EM_PRODUCAO; baixa imediata de `MP` (`baixarStock`, só o não reservado) e grava o movimento. T164:439,487,505,518. **P**
- O-20 O consumo manual é **sempre extra**: as reservas confirmam-se por inteiro na conclusão (`ps:731-741`); não há forma de consumir menos que o previsto, devolver sobras, nem de o manual descontar na reserva do mesmo material. A UI envia prevista = real (`registar-consumo-form.tsx:81-82`). T164:467. **P** como paridade; ver dúvida 2.
- O-21 Custo do consumo manual: `custoUnitario` vem do **cliente** (a UI manda `precoCompra`, `registar-consumo-form.tsx:84`); `custoTotal = unit × qtd` em Decimal (`ps:852-854`). **D**: o servidor decide o custo.
- O-22 **Qualidade** (`ps:794-828`): só EM_PRODUCAO, `FOR UPDATE`; reprovar exige motivo; guarda quem e quando; só a última avaliação. Consumir depois de aprovar não a limpa. T166:205-401. **P**
- O-23 **Concluir** (`ps:713-761`): todas as operações CONCLUIDA/CANCELADA; qualidade aprovada (`QUALIDADE_NAO_APROVADA`); armazém `PA`; uma só tranca ordenada (acabado + reservas); confirma cada reserva (reserva CONSUMIDA, SAIDA, baixa saldo e reservado, `st:851-889`); ENTRADA do acabado pela quantidade **da ordem** (`ps:744-754`), documento `ProducaoOutput`; `dataFimReal`, progresso 100. T164:283,352,381. **P**
- O-24 **Não há produção parcial, refugo nem rendimento**: uma ordem entra uma vez, inteira. Menos produto que o planeado só se acerta por ajuste de stock fora do módulo. Ver dúvida 1.
- O-25 **Cancelar** (`ps:764-772`): de PLANEADA, LIBERADA, EM_PRODUCAO, PAUSADA; liberta as reservas; o consumido à mão **não volta**. Sem motivo. T164:394; T835:217. **P**; **D**: motivo obrigatório.
- O-26 Trancas (`ps:644,673-678,729,766`): ordem → módulos → saldos (`produto, variante, local`, COLLATE "C", cria a zero, `st:757-783`) → movimentos. T835:217,274. **P**
- O-27 Idempotência: transições protegidas pelo estado; criar e consumo manual não (duplo clique baixa duas vezes). **D**: id do Posto.
- O-28 Datas: ano da série em Maputo (`faturacao.service.ts:455-461`); «atrasadas» = `dataPrevisaoFim < agora` (`ps:1205`), com a data gravada à meia-noite UTC: atrasada logo no próprio dia. **D**: dia civil de Maputo, atrasada só depois do dia.

### 1.3 Roteiros, centros de trabalho, custos

- O-29 Centro: código único (`CENTRO_CODIGO_DUPLICADO`), capacidade ≤24 h/dia, custo/hora ≥0, desactivar = editar `ativo` (`ps:205-247`, `val`). T165:222-379. Roteiro: operações com tempos (minutos), custo/hora próprio, eficiência; estados §2 (T165:449-483). **P** como cadastro.
- O-30 `OperacaoOrdem` **não tem escritor** (`git grep` em src, test e prisma): o roteiro da ordem nunca é copiado. Logo `OPERACOES_PENDENTES` nunca dispara, o progresso é 0 ou 100 e `transitarOperacao` (`ps:891-930`) é código morto. **N**
- O-31 Custo do roteiro (`ps:530-545`): `Σ (prep+operação+limpeza)/60 × custoHora / eficiência`, sem a quantidade; sem chamador. **N**
- O-32 Apuramento (`ps:932-985`): materiais = Σ `custoTotal`; centros = horas das operações × custo/hora (sempre 0, O-30); mão de obra = 0; «variação de materiais» compara com o estimado **total**. Sem chamador. **N**
- O-33 **O acabado não tem custo**: não se grava no movimento (`MovimentoStock` não tem a coluna), nem no produto, nem na ordem. `custoRealizado` não tem escritor (`sch:1207`) e o relatório mostra-o (sempre 0); `custoEstimado` não vem no formulário (0). **D**: ver dúvida 3.

## 2. Estados (transições reais)

| Entidade | Mapa (`int:96-140`) | Quem escreve de facto |
|---|---|---|
| Ordem | PLANEADA→LIBERADA\|CANCELADA; LIBERADA→EM_PRODUCAO\|CANCELADA; EM_PRODUCAO→CONCLUIDA\|PAUSADA\|CANCELADA; PAUSADA→EM_PRODUCAO\|CANCELADA | todos; PAUSADA só por chamada directa à acção |
| BOM | RASCUNHO→ATIVO\|INATIVO; ATIVO→INATIVO\|SUBSTITUIDO; INATIVO→ATIVO | UI só ATIVO/INATIVO; ninguém escreve SUBSTITUIDO pela UI |
| Roteiro | RASCUNHO→EM_REVISAO\|ATIVO; EM_REVISAO→RASCUNHO\|ATIVO; ATIVO→INATIVO\|SUBSTITUIDO; INATIVO→ATIVO | UI só ATIVO/INATIVO |
| Operação da ordem | PENDENTE→EM_ANDAMENTO… | ninguém (O-30) |
| Reserva | ATIVA→CONSUMIDA\|LIBERADA | liberar, concluir, cancelar |

Transições de BOM e roteiro lêem e escrevem sem tranca (`ps:412-421,519-528`).

## 3. Lançamentos

**Nenhum.** `ps` não importa contabilidade; não há produtos em curso, variação da produção nem custo. O ADR-0042 (periódico, CMV por período) não trata a produção.
Consequência se houver regularização no futuro (`regularizacao-inventario.nucleo.ts:55-76`): os materiais consumidos saem do inventário final (vão ao custo) e o acabado entra **sem valor recebido** — pede custo declarado quando não tem base, ou herda o médio antigo — e vai a 22x (mercadorias), embora a V6 tenha 212 e 612 (aceitam lançamento) e 23 e 25 (de agregação, não aceitam).

## 4. Numeração

Série `ORDEM_PRODUCAO`, prefixo `OP` (`tenant-bootstrap.ts:168`), por ano de Maputo de «agora», `OP/{ano}/{6 dígitos}` (formato comum das séries), **dentro** da transacção de criação (`ps:576`): sem falhas. Não é fiscal: sem hash nem regra de datas. Listas, roteiros e centros têm código digitado.

## 5. Permissões e ecrãs

| Permissão (`rbac.ts:262-277`) | ADMIN | GESTOR | OPERADOR | FINANCEIRO | LEITURA |
|---|---|---|---|---|---|
| producao:ver, ordens:read, bom:read, roteiros:read | ✓ | ✓ | ✓ | ✓ | ✓ |
| ordens:create/update, bom:create/update, roteiros:create/update, centros:create/update, anular | ✓ | ✓ | ✓ | – | – |

- `producao:criar`, `iniciar`, `concluir`: nada as usa. `anular` só em `cancelarOrdemProducao` (encerramento, `act:~247`), que **nenhum ecrã chama**: a UI cancela por `ordens:update`, bloqueada em Leitura → reservas presas.
- Quem produz também aprova a qualidade e cancela (`ordens:update`).
- Já em Java (V4). Não há `producao:centros:read`.

| Ecrã | Mostra |
|---|---|
| Painel | 10 atalhos |
| Estrutura (lista, nova, detalhe) | componentes a um nível, activar/desactivar; **não se edita nem se acrescenta depois** |
| Roteiros (lista, novo, detalhe), centros (lista, novo, editar) | cadastro |
| Ordens (lista, nova, detalhe, consumo, reprovar) | estado, prioridade, progresso, consumos (prevista, real, origem, reservado/baixado), qualidade |
| Planeamento, capacidade, custos, qualidade, mão de obra, relatórios | listas e KPI; planeamento e capacidade não calculam nada |

Exportação CSV/XLSX de ordens (`export.service.ts:78,122`, `producao:ordens:read`).

## 6. Dependências

- Lê: produtos (Núcleo), armazéns e saldos (Inventário), assiduidade (RH, dispensável), `pedidoVendaId`/`clienteId` soltos sem uso (N).
- Escreve: só stock, pelo Inventário. Nada publica para outros módulos.
- gespro não deixa desligar o módulo (nem Inventário) com reservas activas (`modulos.service.ts:83-94`). Em Java: `contratos.UsoDoModulo` e diagnóstico.

## 7. Defeitos do gespro

| # | Defeito (prova) | Consequência | Recomendação |
|---|---|---|---|
| G-1 | Liberar sem lista activa não reserva (`ps:669`) | Acabado criado do nada | D: recusar |
| G-2 | Explosão inclui pai **e** filhos (`ps:176-189`) | Consumo em duplicado | D: um nível |
| G-3 | Várias listas ATIVO, escolha ao acaso (`ps:664`) | Materiais errados, não reproduzível | D: única |
| G-4 | Lista ATIVA alterável; sem fotografia (`ps:352-398`) | Não se sabe com que receita se fabricou | D: gravar na ordem lista, versão e linhas |
| G-5 | Flutuante, 2 casas, custo sobre valor cru (`ps:171-185`) | Custo ≠ qtd × unit (31578,95 contra 105,26 × 300 = 31578,00) | D: decimal, 4 casas |
| G-6 | Perda = 1 calcula como 0 (`ps:172`) | Necessidade errada | Recusar |
| G-7 | `OperacaoOrdem` sem escritor | Roteiro, progresso, mão de obra decorativos | N |
| G-8 | `custoRealizado` lido sem escritor; `apurarCusto`, `calcularCusto` sem chamador | Relatório mostra 0 | N / D |
| G-9 | Custo do consumo manual enviado pelo cliente (`ps:852`) | Custo falsificável | D |
| G-10 | «Taxa de qualidade» = aprovadas/concluídas (`relatorios.service.ts:~55`) | Sempre 100% (concluir exige aprovação) | N ou redefinir |
| G-11 | Cancelamento de encerramento sem ecrã | Em Leitura não se libertam reservas | D: cancelar é encerramento |
| G-12 | TU testa cópias de ciclo e explosão (`TU:~183-300`) | Cálculo sem prova | Testes próprios no Java |
| G-13 | Armazéns `MP`/`PA` fixos; só o seed de demonstração os cria (`prisma/seed/inventario.ts:17-18`) | Erro na primeira utilização | D |
| G-14 | Produto, roteiro e componentes não validados ao criar | Documentos com referências falsas | D |
| G-15 | Sem idempotência (O-27); editar e transições de BOM sem tranca | Baixa dupla | D |

## 8. O que o Java já tem e o que falta (c103b99)

- `inventario.Stock` publica: `trancar(armazem, produtos)`, `baixarDaVenda`, `trancarDaVenda`, `reporDaVenda`, `disponivel`. **Nada serve a produção.**
- **Não há reservas** (nem tabela, nem coluna em `saldo_stock`, só `saldo ≥ 0`); a fase 2 deixou-as fora de propósito (inventario.md, «só se houver encomendas»).
- `movimento_stock` (V10): tipos ENTRADA/SAIDA chegam; `documento_tipo` precisa de `ConsumoProducao` e `ProducaoAcabado`; alterar os três CHECK (`documento_tipo`, `documento_id` obrigatório, `custo_unitario` só em StockInicial).
- `trancar` aceita **um** armazém. A conclusão mexe em dois; duas chamadas quebram a ordem global (produto, armazém). Falta `trancar(Set<armazem>, Set<produto>)` público (o privado `trancarSaldos` já existe e faz o produto cartesiano).
- Métodos a publicar: `reservar(documento, armazem, linhas)`, `consumirReservas(documento)`, `libertar(documento)`, `baixarDaProducao`, `entrarDaProducao(documento, armazem, produto, qtd, custo)`.
- Reservas mexem em: `mover` (`saldo − reservado ≥ q`), `disponivel` (POS), transferências, contagem (`CONTAGEM_ABAIXO_DO_RESERVADO`), ecrã de saldos, `ARMAZEM` desactivado.
- Núcleo: `Series.Tipo` só tem FAT/FR/NC/ND/VND/CXS/CTG → juntar `ORDEM_PRODUCAO("OP")` e o CHECK de `serie_documento`; entra no Registo externo sem hash. Há `Produtos.obter/trancar`.
- **Custo no movimento:** a produção em paridade não precisa dele. Compras propõe gravá-lo nas recepções (compras.md C-36); se o fizer, o consumo pode valer-se do último custo, mas continua sem haver custo médio. «Depois não se recupera»: gravar na entrada do acabado o custo unitário calculado, e nas saídas de consumo o usado, custa duas colunas já existentes.

## 9. Proposta

**Tabelas.** Produção: `lista_materiais` (único ATIVO por produto), `lista_materiais_linha`, `centro_trabalho`, `roteiro`, `roteiro_operacao`, `ordem_producao` (armazéns, lista usada, motivo de cancelamento, qualidade), `ordem_material` (fotografia: prevista, unit., armazém; sem actualização salvo o movimento), `ordem_consumo` (só acréscimos). Inventário: `reserva_stock` + `saldo_stock.reservado` (CHECK `0 ≤ reservado ≤ saldo`). Quantidades (18,4), custo unitário (18,6), dinheiro (18,2).

**Operações HTTP** (~25): `/producao/listas` GET C, POST E, GET, PUT E (só RASCUNHO), …/activar, /desactivar E, …/explosao C; `/producao/centros` GET C, POST E, PUT E; `/producao/roteiros` GET C, POST E, GET, …/estado E; `/producao/ordens` GET C, POST M, GET, PUT E, …/liberar, /iniciar, /pausar, /retomar, /concluir, /cancelar, /qualidade, /consumos E; exportação CSV C. Concluir e liberar não numeram: E. Cancelar = encerramento (permitido em Leitura).

**Ordem das trancas** (encaixa em servidor.md): 1) advisory `ordem-producao:` / `consumo-producao:` pelo id do Posto; 2) a ordem (`FOR NO KEY UPDATE`), depois a lista ao liberar; 4) produtos `FOR SHARE`, depois todos os saldos (dois armazéns) de uma vez; 5) série ORDEM_PRODUCAO (só na criação, sem stock). Sem diários.

**Cenário de paridade** (à mão). Mesa M; lista: A 2,5/un perda 5% custo 300,00; B 8/un perda 2% custo 2,50. Saldos em MP: A 200, B 1000. Ordem de 40 M.

| Passo | gespro (2 casas) | Java proposto (4 casas) |
|---|---|---|
| Necessário A = 2,5×40/0,95; B = 8×40/0,98 | 105,26 ; 326,53 | 105,2632 ; 326,5306 |
| Liberar: A saldo/reservado/disponível | 200 / 105,26 / 94,74 | 200 / 105,2632 / 94,7368 |
| Liberar: B | 1000 / 326,53 / 673,47 | 1000 / 326,5306 / 673,4694 |
| Custo das linhas | A 31578,95 ; B 816,33 ; Σ 32395,28 | A 31578,96 ; B 816,33 ; Σ 32395,29 |
| Consumo manual 5 A a 320,00 (ordem EM_PRODUCAO) | A 195 / 105,26; 1600,00 | A 195 / 105,2632 |
| Aprovar e concluir | A 89,74; B 673,47; M +40; reservado 0 | A 89,7368; B 673,4694; M +40 |
| Custo total / unitário (nada disto é gravado no gespro) | 33995,28 / 849,882 | 33995,29 / 849,882250 |

Caso de paridade exacta: perda 20% em A (2,5×40/0,8 = 125) e 0% em B (320): saldos finais A 70 (com o consumo de 5), B 680, M 40, nos dois.
Recusas (só o código): stock insuficiente, sem qualidade, transição inválida, cancelar concluída. Cancelar LIBERADA repõe disponível 200 e 1000.
Comparar: estados, número, saldos, reservado, movimentos (tipo, armazém, qtd, ordem). Não há lançamentos nem hashes.

**Produção parcial e refugo (só se a dúvida 1 for aceite; `diferenca`).** Declaração 1: 25 boas → consome por proporção A 65,7895, B 204,0816 (25/40, 4 casas); valor 19736,85 + 510,20 = 20247,05. Declaração final: 15 → o resto, A 39,4737, B 122,4490; valor **telescópico** (total − já atribuído) 11842,11 + 306,13 = 12148,24; Σ 32395,29 (arredondar cada declaração à parte daria 32395,28). Refugo: 36 boas e 4 refugadas com consumo total → entram 36, unitário 32395,29/36 = 899,869167.

## 10. Dúvidas

1. **Produção parcial e refugo?** Recomendo na 1.ª entrega só: concluir com «quantidade boa produzida» (≤ planeada, omissão a planeada), consumo igual, diferença registada como refugo. Várias entradas parciais ficam para depois. Muda: uma coluna e o contrato. Desfazer: baixo (juntar parciais depois é aditivo).
2. **Consumo real ≠ previsto?** Recomendo permitir, ao concluir, indicar o real por linha (menos liberta, mais baixa do disponível). Sem isso o stock de materiais erra sempre que há desvio. Desfazer: baixo no contrato; movimentos gravados errados só se corrigem por ajuste.
3. **Custo do acabado?** Recomendo só materiais, gravado na ordem e no movimento de entrada, sem mão de obra nem centro (não há operações) e sem lançamento. Origem do unitário: o da lista (digitado), até haver custo médio. Desfazer: **alto** se não se gravar (perde-se); baixo se se gravar e não se usar.
4. **Reservas ou transferência para um armazém «em produção»?** Recomendo reservas (paridade, O-16). A alternativa poupa o toque no caminho do POS, mas muda saldos por armazém. Desfazer: **alto** (movimentos só de acréscimos).
5. **Lista a vários níveis?** Recomendo um nível. Desfazer: baixo.
6. **Roteiros e centros?** Recomendo portar só como cadastro na 2.ª vaga, ou deixar fora e dizê-lo na venda: não fazem nada. Desfazer: baixo.
7. **Contabilidade?** Nada agora. Perguntar ao contabilista como valorizar o acabado (23/612) antes de haver regularização no desktop. Desfazer: médio (lançamentos só por estorno).
8. **Lotes/rastreabilidade?** `lote` e `numeroSerie` são texto na ordem, sem ligação ao stock: manter assim.

**Difícil de desfazer:** modelo de reservas no saldo; `documento_tipo` e custo nos movimentos; prefixo OP; casas decimais.
**Riscos:** reservas alteram o código mais quente e já testado (POS, contagens, trancas) — testes de concorrência novos; paridade só exacta com quantidades de 2 casas; vender o módulo como «MRP/capacidade/custos» seria prometer o que o gespro não faz.

## 11. Estimativa relativa a Compras (= 1,0)

| Medida | Compras | Produção | Razão |
|---|---|---|---|
| Linhas de serviço a portar | 2280 | ~800 (1303 menos mortas e leituras de página) | 0,35 |
| Tabelas | ~17 | 8 + 1 no Inventário | 0,5 |
| Operações | ~30 | ~25 | 0,8 |
| Grupos de ecrãs | 7 | 4 | 0,6 |
| Lançamentos | 5 tipos | 0 | 0 |
| Peças no Núcleo | contas a pagar, pagamentos | 1 tipo de série | ~0,05 |
| Peças no Inventário | 1 método | reservas (POS, contagem, saldos) + 5 métodos | + |

**Factor 0,5** em paridade com os defeitos corrigidos (das quais ~0,2 são reservas no Inventário). **0,65** com quantidade boa, consumo real e custo gravado (dúvidas 1-3). Sem roteiros e centros: −0,1.

## 12. Lido e suposto

- Inteiros: `ps`, `int`, `val`, `act`, `transicoes-ordem.tsx`, `registar-consumo-form.tsx`; `st:485-976`; `Stock.java`, `StockNaBase.java`, `Modulo.java`, V10.
- Em parte: `sch` (modelos de produção e stock), formulários de nova ordem/lista/roteiro, detalhe da ordem, custos, relatórios, mão de obra, `rbac.ts`, T164, TU, ADR-0042, regularização (nucleo), servidor.md (trancas), V9/V12 (CHECK de séries).
- Só pesquisados (nomes dos testes ou grep): T165, T166, T557, T835, modulos.service, export.service, inventario.md, plano de contas.
- Não abertos: e2e, seed de produção (só grep), ecrãs de capacidade, planeamento, qualidade e tabelas.
- (suposição) formato de 6 dígitos da OP; (suposição) nenhuma outra migração gespro põe CHECK nas tabelas de produção.

## 13. Conferido pelo orquestrador
Lido no código: O-5, O-6, O-13 a O-16, O-19 a O-25, O-30, O-33, e em Java a falta de reservas e os CHECK da V10. Cenário do §9 e exemplo de produção parcial refeitos e certos.
