# Compras e contas a pagar

Feito no servidor: as tabelas (V28 a V30), os tipos de série, as interfaces, os códigos de erro e todas as operações, que estão em `api-v1.yaml`. Os corpos, os filtros e os estados que cada uma aceita estão na secção 8.

Marcas: **[D]** decidido pelo dono do produto; **[R]** recomendação nossa, que segue assim até alguém dizer o contrário; **[C]** por confirmar pelo contabilista. O que não tem marca é consequência técnica. As diferenças para o gespro que aqui se dizem entram em `paridade.md`, cada uma com o seu teste, quando o código existir.

## 1. Donos

| Dono | Tabelas |
| --- | --- |
| Núcleo, pacote `nucleo.dividas` | `conta_pagar`, `conta_pagar_iva`, `conta_pagar_cancelamento`, `conta_pagar_documento`, `pagamento_fornecedor` |
| Compras, pacote `compras` | `circuito_*`, `aprovacao_*`, `requisicao_compra*`, `cotacao_compra*`, `pedido_compra*`, `recepcao_compra*` |
| Inventário | nenhuma nova: `movimento_stock` passa a aceitar a entrada de uma recepção (V29) |

As dívidas e os pagamentos funcionam sem o módulo Compras, também com ele em Leitura: paga-se o que se deve, e nada novo se recebe.

**O que não se guarda, porque se calcula:** situação da conta a pagar, pago e em falta; cotação vencida; nível de aprovação corrente; quantidade já recebida de cada linha; recepção com divergência (há alguma rejeitada). Os estados `PENDENTE` da requisição, `PARCIAL` da recepção e os do pagamento não existem: no gespro ninguém os escreve.

## 2. Interfaces entre módulos

As assinaturas estão no código, com o que cada uma promete:

| Interface | O que dá | Implementação |
| --- | --- | --- |
| `nucleo.ContasAPagar` | reconhecer a dívida de uma recepção: numera, grava e lança D 211, D 44311, C 421 | feita, em `nucleo.dividas` |
| `nucleo.Fornecedores` | o que quem compra precisa de saber de um fornecedor, também dos inactivos | feita, no Núcleo |
| `nucleo.PedidosDasRecepcoes` | de que pedido veio a recepção que deu uma dívida, para a conta o mostrar. Responde também com Compras desligado ou em Leitura | feita, em Compras |
| `nucleo.TaxasDeIva.vigente` | a taxa de uma categoria num dia, para converter uma linha sem produto | feita |
| `nucleo.Lancamentos.exigirPeriodoAberto`, `aceitaLancamento` | ver `periodos.md`. Aqui `fiscal` é **sempre falso**: nada lança em 4432x | feita |
| `inventario.Stock.entrarDaRecepcao` | uma entrada por linha, com custo | feita |
| `contratos.Pessoas` | nomes, e quem tem uma permissão | feita, na Identidade |

O armazém é obrigatório se alguma linha aceite controlar stock, e por isso Compras tem de o saber antes: usa `Produtos.trancar` e decide por `controlaStock`. Se vier sem ser preciso, grava-se tal como veio, para o mesmo pedido repetido ser igual ao gravado. Venha ou não a ser preciso, verifica-se sempre com `Armazens.exigirActivo`, **depois** de ver se o pedido é repetido: inexistente dá `NAO_ENCONTRADO`, não um erro da chave estrangeira, e uma repetição não falha por o armazém se ter desactivado entretanto.

Compras implementa `contratos.UsoDoModulo` (há alguma linha em `circuito_aprovacao`, `requisicao_compra`, `cotacao_compra` ou `pedido_compra`). Nenhum módulo vendido tem secção de diagnóstico: também não a tem. Implementa também `contratos.DadosExportaveis`, que já existe.

**Custo das vendas, mais tarde:** o Inventário definirá uma interface que Compras implementa: por produto, `Σ aceite` e `Σ aceite × líquido ÷ quantidade` das recepções com `data` no período, arredondado depois da soma. `recepcao_compra.data` (a da mercadoria) e `registada_em` (quando o stock entrou) ficam já separadas, e o custo fica no movimento. Nada mais é preciso agora.

## 3. Séries

`REQUISICAO_COMPRA` (`REQ`), `COTACAO_RFQ` (`RFQ`), `PEDIDO_COMPRA` (`PC`), `CONTA_PAGAR` (`CP`) e `PAGAMENTO` (`PAG`): os nomes e prefixos do gespro. A recepção não tem número. Nenhum tem cadeia de hashes; aceitam datas anteriores à última, e podem nascer no ano anterior **[R]**, porque a factura de um fornecedor chega atrasada. As regras estão em `servidor.md`, «Séries».

Anos: `REQ` e `PC` pela data do documento; `RFQ` e um `PC` convertido, por hoje; `CP` pela emissão ou recepção; `PAG` pela data do pagamento. Tudo na mesma transacção do documento: nenhum número se perde.

## 4. Trancas

Encaixa em `servidor.md`, «Ordem das trancas em toda a aplicação». O que cada nível ganha:

1. `circuito:`, `requisicao:`, `cotacao:`, `pedido:`, `recepcao:`, `conta-pagar:`, `pagamento:` com o `id` do Posto (nenhuma operação usa mais de uma);
2. as linhas de `circuito_aprovacao` (`FOR SHARE` ao submeter e enviar, `FOR NO KEY UPDATE` ao mudar), `requisicao_compra`, `cotacao_compra`, `pedido_compra`, `fornecedor` (`FOR NO KEY UPDATE`, só ao registar uma conta com número de documento), `conta_pagar`; depois `nucleo:taxas`; **por fim `periodos:passados`, se a data é de um mês que já passou, e `periodo:AAAA-MM`, ambas partilhadas**;
3. a sessão de caixa, com `exigirAbertaComSaldo`;
4. produtos `FOR SHARE`, saldos;
5. uma só de `REQUISICAO_COMPRA`, `COTACAO_RFQ`, `PEDIDO_COMPRA`, `CONTA_PAGAR`, `PAGAMENTO`;
6. um só diário: `CP`, `CX` ou `BN`.

| Operação | 1 | 2 | 3 | 4 | 5 | 6 |
| --- | --- | --- | --- | --- | --- | --- |
| Receber | `recepcao:` | pedido, `periodos:passados`*, `periodo:` da recepção | | produtos, saldos | CP | `CP` |
| Converter | `pedido:` | requisição, cotação, `nucleo:taxas` | | | PC | |
| Criar pedido | `pedido:` | `nucleo:taxas` | | | PC | |
| Conta à mão | `conta-pagar:` | fornecedor, `nucleo:taxas`, `periodos:passados`*, `periodo:` do documento e, se esse não aceitar, o de hoje | | | CP | `CP` |
| Cancelar conta | | conta, `periodo:` de hoje | | | | `CP` |
| Pagar | `pagamento:` | conta, `periodos:passados`*, `periodo:` do pagamento | caixa | | PAG | `CX` ou `BN` |
| Submeter, enviar, decidir | | circuito, requisição ou pedido | | | | |
| Criar um circuito | `circuito:` | | | | | |
| Mudar ou activar um circuito | | circuito | | | | |
| Responder, adjudicar, cancelar e enviar uma cotação | | cotação | | | | |
| Editar, cancelar requisição ou pedido; confirmar, pôr em trânsito, fechar em falta | | requisição ou pedido | | | | |
| Criar requisição ou cotação | `requisicao:` ou `cotacao:` | | | | REQ ou RFQ | |

\* Só quando a data é de um mês que já passou; quem a toma é `exigirPeriodoAberto`.

Receber não lê taxas, e por isso não toma `nucleo:taxas`: as da recepção são as do pedido, e `Produtos.trancar` também não a toma.

Porque não há impasse: ninguém no Núcleo, Faturação ou POS tranca uma linha de Compras ou de dívidas; quem fecha o mês toma só `periodos:passados`, `periodo:` e o diário `OP`. O estado do documento, o que já se recebeu e o que já se pagou lêem-se em instruções **posteriores** à tranca da linha.

**O que fica assente com os períodos:**

1. `periodo:` toma-se antes dos produtos e saldos, não só antes das séries. O gespro faz pedido → série → período → diário; aqui o período vem antes da série, para ninguém esperar pelo fecho com uma série presa.
2. Receber toma sempre o período da data da recepção, mesmo sem dívida (linhas a custo zero ou só rejeitadas), senão o custo das vendas de um mês fechado mudava depois. É uma diferença: o gespro só o verifica ao lançar.
3. Nada aqui é `fiscal`: um mês com o IVA apurado e por fechar ainda aceita recepções, contas e pagamentos.
4. **[R][C]** O IVA de uma conta à mão vai a 44311, e não a 4432x como no gespro, até o contabilista responder sobre o pro rata. Diferença declarada, com teste. Com saldo em 4432x o mês recusava-se, cancelar a conta não o resolvia (o estorno leva a data de hoje), e todos os meses seguintes ficavam por apurar.
5. Um pagamento de hoje num mês fechado não existe; um com data passada num mês fechado dá `PERIODO_FECHADO`, e o utilizador usa a data de hoje.
6. Compras não tem impedimentos para `ImpedimentosDoFecho`: nada fica por lançar.

## 5. Operações HTTP

Módulo `COMPRAS`, menos as de `/contas-a-pagar`, que são `NUCLEO`. Nenhuma passa por PIN nem é aprovável por supervisor. As que numeram são `EMISSAO`, e por isso recusam-se com o relógio recuado; o `id` vem no corpo e repetir o mesmo pedido devolve o documento, com outros dados dá `OPERACAO_JA_REGISTADA`. Listas com `pesquisa` e `pagina` (50 por página), como as que já existem.

| Operação | Permissão | Classe |
| --- | --- | --- |
| `GET /compras/circuitos` | `compras:configurar` | CONSULTA |
| `POST /compras/circuitos`, `PUT …/{id}`, `POST …/{id}/activacao` | `compras:configurar` | ESCRITA |
| `GET /compras/aprovadores` (activos com `compras:aprovacao:decidir`) | `compras:configurar` | CONSULTA |
| `GET /compras/requisicoes`, `/{id}` | `compras:ver` | CONSULTA |
| `POST /compras/requisicoes` | `compras:requisicao:criar` | EMISSAO |
| `PUT /compras/requisicoes/{id}` (só cabeçalho; a data fica no mesmo ano) | `compras:requisicao:editar` | ESCRITA |
| `POST …/{id}/submissao` | `compras:requisicao:submeter` | ESCRITA |
| `POST …/{id}/cancelamento` `{motivo}` | `compras:requisicao:cancelar` | ESCRITA |
| `POST …/{id}/decisao` `{nivel, aprovada, observacoes}` | `compras:aprovacao:decidir` | ESCRITA |
| `GET /compras/cotacoes`, `/{id}` | `compras:ver` | CONSULTA |
| `POST /compras/cotacoes` | `compras:cotacao:criar` | EMISSAO |
| `POST …/{id}/envio` | `compras:cotacao:enviar` | ESCRITA |
| `PUT …/{id}/respostas/{fornecedor}` | `compras:cotacao:resposta` | ESCRITA |
| `POST …/{id}/adjudicacao` `{fornecedor}` | `compras:cotacao:adjudicar` | ESCRITA |
| `POST …/{id}/cancelamento` `{motivo}` | `compras:cotacao:cancelar` | ESCRITA |
| `GET /compras/pedidos`, `/{id}` (com recepções e a dívida de cada uma) | `compras:ver` | CONSULTA |
| `POST /compras/pedidos` | `compras:pedido:criar` | EMISSAO |
| `POST /compras/pedidos/conversao` `{id, requisicao, cotacao}` | `compras:pedido:criar` | EMISSAO |
| `PUT /compras/pedidos/{id}` (só cabeçalho) | `compras:pedido:editar` | ESCRITA |
| `POST …/{id}/envio`, `/confirmacao`, `/transito` | `compras:pedido:enviar` | ESCRITA |
| `POST …/{id}/decisao` | `compras:aprovacao:decidir` | ESCRITA |
| `POST …/{id}/cancelamento`, `/fecho-em-falta` `{motivo}` | `compras:pedido:cancelar` | ESCRITA |
| `POST …/{id}/recepcoes` | `compras:recebimento:registar` | EMISSAO |
| `GET /contas-a-pagar`, `/{id}`, `/antiguidade` | `fornecedores:ver` | CONSULTA |
| `GET /contas-a-pagar/contas-a-debitar` (as que servem numa conta à mão) | `compras:conta-pagar:criar` | CONSULTA |
| `POST /contas-a-pagar` | `compras:conta-pagar:criar` | EMISSAO |
| `POST /contas-a-pagar/{id}/cancelamento` `{motivo}` | `compras:conta-pagar:cancelar` | ESCRITA |
| `POST /contas-a-pagar/{id}/pagamentos` | `compras:pagamento:registar`, mais a do meio | EMISSAO |

- A permissão do meio é a que a Faturação já usa: `caixa:operar` em numerário, `financas:banca:escrita` nos outros. O gespro não pede a segunda, mas os três papéis que pagam (ADMIN, GESTOR, FINANCEIRO) já a têm: nenhum perde nada. `Meio` e `Meios` são da Faturação, e o Núcleo não os pode usar: `nucleo.dividas` tem os seus cinco meios, sobre `ContasBancarias` e `ObjectProvider<Gaveta>`; sem Caixa instalado, ou sem sessão no pedido, o numerário dá `SESSAO_CAIXA_FECHADA`; com o módulo desligado, em Leitura ou indisponível, o código desse estado, como diz `Gaveta`.
- Quem recebe cria a dívida sem ter permissão de contas a pagar, como no gespro: é consequência da recepção, não uma escolha de quem recebe.
- Criar e receber devolvem os valores calculados no servidor. O Posto nunca manda subtotais, totais, taxa de uma linha com produto, nem o valor da dívida.
- O pagamento em numerário traz `abrirGaveta`, com a regra de `Gaveta.impulso`.
- **Em Leitura o menu «Circuitos» não aparece a ninguém:** só o vê quem tem `compras:configurar`, que então não é efectiva. Cada documento mostra os seus níveis e decisões, e os circuitos vão na exportação integral.
- Levam Auditoria os circuitos, a edição de requisição e de pedido, submeter e converter uma requisição, enviar, responder e adjudicar uma cotação, enviar, confirmar e pôr em trânsito um pedido, e todos os cancelamentos e fechos em falta. As decisões, recepções e pagamentos já dizem quem os fez.

## 6. Regras que os contratos fixam

- **Datas:** nenhuma pode ser futura, por dia de Maputo (`PEDIDO_INVALIDO`): requisição, cotação, pedido, recepção, emissão, documento do fornecedor e pagamento. As previsões (validade, entrega, vencimento) podem.
- **Recepção:** `aceite + rejeitada = recebida`, sem tolerância. Por linha do pedido, `Σ recebida deste pedido de entrada + já aceite ≤ pedida`: o rejeitado não conta para as seguintes. Data não anterior à do pedido.
- **IVA por taxa:** cada dívida com IVA conhecido grava em `conta_pagar_iva` uma linha por taxa, com base e IVA. Numa recepção a soma das linhas é a base e o IVA da dívida: cada linha arredonda-se em separado, e o cêntimo que sobre fica na de maior base (o da base) e na de maior IVA (o do IVA). Uma linha a zero não se grava (numa conta à mão, com a base e o IVA a zero, é `PEDIDO_INVALIDO`); se o acerto deixasse uma linha negativa, passa à seguinte que o suporte. É informação: não muda o lançamento, e permite mais tarde deduzir sem adivinhar.
- **Valor da dívida:** telescópico, sobre o pedido inteiro: acumulado depois menos acumulado antes, base e IVA arredondados em separado, meio para cima. Sem dívida, sem número e sem lançamento se der 0,00; o cêntimo que faltar sai na recepção seguinte.
- **Total do pedido:** arredonda base e IVA juntos, como no gespro. Por isso pode diferir um cêntimo da soma das dívidas (0,5 × 0,07 a 16%: pedido 0,04, dívida 0,05). O que se deve é a soma das dívidas.
- **Conversão:** linhas, quantidades e preços da cotação vencedora, sem desconto; `COTACAO_INCOMPLETA` se faltar o preço de alguma: recusa-se logo ao adjudicar, e a conversão volta a ver, por defesa. Converte-se sempre uma requisição; a cotação é dela ou não tem requisição, como no gespro. Se for de outra, `COTACAO_DE_OUTRA_REQUISICAO`. Taxa: a do produto no dia; sem produto, a NORMAL; sem nenhuma, `TAXA_IVA_SEM_VIGENCIA`. Uma cotação e uma requisição convertem-se uma só vez.
- **Aprovação:** ao submeter ou enviar com um circuito activo grava-se a fotografia de **todos** os níveis cuja banda inclui o valor (limites incluídos); nenhum: o mais alto. Nível corrente: o primeiro, por ordem, sem quórum. Só nesse se decide, uma vez cada pessoa. Uma rejeição acaba com o documento. Sem circuito activo, a requisição fica APROVADA e o pedido confirma-se à mão. Cada aprovador verifica-se (activo, com `compras:aprovacao:decidir`) ao gravar o circuito e outra vez ao submeter ou enviar: `APROVADOR_SEM_PERMISSAO`, com `nomes` nos detalhes, separados por `; `. Se deixar de o poder ser depois disso e o quórum ficar impossível, cancela-se o documento, que em EM_APROVACAO e em ENVIADO se pode cancelar.
- **[D]** **Quórum:** `QUALQUER_UM`, um; `TODOS`, todos; `MAIORIA`, metade arredondada para cima, como no gespro: com quatro aprovadores bastam dois.
- **[R]** Verificam-se só os aprovadores dos níveis fotografados. A banda usa a estimativa sem IVA na requisição e o total com IVA no pedido.
- **Pedido com circuito:** em ENVIADO com aprovações por decidir, `confirmacao` recusa com `PEDIDO_EM_APROVACAO`. O último quórum põe-no CONFIRMADO; a rejeição, CANCELADO, com o motivo.
- **Conta à mão:** a data do documento guarda-se sempre. O lançamento leva essa data (ou a da emissão, sem documento); se esse mês já não aceitar, leva a do registo, e a resposta di-lo em `lancadaEm`. **[R][C]** O gespro recusa, e uma factura que chegasse depois do fecho só entrava com data falsa. Com bloco `iva`: uma linha por taxa (`taxa`, `base`, `iva`), sem repetir; a soma de tudo é o valor, e `|IVA − base × taxa| ≤ 1,00` em cada uma, senão `IVA_NAO_BATE`. As taxas têm de estar em vigor no dia do documento. **[R]** o gespro não confere o IVA com a taxa; o metical de folga é para o IVA arredondado linha a linha. **[R][C]** Só o IVA à taxa da categoria NORMAL se separa: D conta (valor − esse IVA), D 44311 esse IVA, C 421 total. O das outras taxas vai ao gasto. Sem IVA à taxa NORMAL, ou sem o bloco: D conta total, C 421, com `base` e `iva` vazios na conta (as linhas guardam-se na mesma). Uma factura de 1000 a 16% e 1000 a 5% dá D conta 2050, D 44311 160, C 421 2210, e guarda as duas linhas. O mesmo número de documento do mesmo fornecedor, no mesmo ano, só entra uma vez enquanto a conta não for cancelada: lê-se com o fornecedor trancado.
- **Cancelar conta:** estorno com a data de hoje, no diário `CP`. Nem de recepção, nem com pagamentos.
- **Pagar:** D 421, C conta do meio; origem `PAGAMENTO`, documento `PagamentoFornecedor`. Não mais do que falta, sem tolerância. Data não anterior à emissão.
- **Vencimento:** data + dias de pagamento do fornecedor. Vencida é estar em falta com o dia de Maputo do vencimento já passado, mesmo paga em parte.

## 7. Erros

Dos que já havia: `NAO_ENCONTRADO`, `PEDIDO_INVALIDO`, `SEM_PERMISSAO`, `OPERACAO_JA_REGISTADA`, `TAXA_IVA_SEM_VIGENCIA`, `DESCONTO_EXCEDE_A_LINHA`, `VENCIMENTO_ANTERIOR_A_EMISSAO`, `VALOR_DEMASIADO_GRANDE`, `SERIE_NAO_ENCONTRADA`, `SERIES_POR_CONFIRMAR`, `REGISTO_DE_SERIES_INDISPONIVEL`, `ARMAZEM_INACTIVO`, `PAGAMENTO_EXCEDE_SALDO`, `PAGAMENTO_ANTERIOR_A_EMISSAO`, `MEIO_PAGAMENTO_SEM_PERMISSAO`, `CONTA_BANCARIA_INVALIDA`, `SESSAO_CAIXA_FECHADA`, `TERMINAL_DE_OUTRO_POSTO`, `SALDO_DE_CAIXA_INSUFICIENTE`. E `PERIODO_FECHADO`.

| Código | HTTP | Mensagem | No gespro |
| --- | --- | --- | --- |
| `DOCUMENTO_NOUTRO_ESTADO` | 409 | O documento já não está no estado que esta operação exige. | `TRANSICAO_INVALIDA`, `ESTADO_INVALIDO` |
| `CIRCUITO_EM_USO` | 409 | Já existe um circuito com esse nome. | `WORKFLOW_DUPLICADO` |
| `CIRCUITO_ACTIVO_REPETIDO` | 409 | Já há um circuito activo para este tipo de documento. | `WORKFLOW_ACTIVO_DUPLICADO` |
| `APROVADOR_SEM_PERMISSAO` | 422 | Um dos aprovadores está desactivado ou não pode aprovar compras. | — |
| `APROVACAO_ENCERRADA` | 409 | Este documento já não espera a sua decisão. | `APROVACAO_ENCERRADA`, `NAO_ENCONTRADO` |
| `PEDIDO_EM_APROVACAO` | 409 | O pedido ainda espera aprovação. | — |
| `FORNECEDOR_INACTIVO` | 409 | O fornecedor está desactivado. | — |
| `COTACAO_SEM_FORNECEDORES` | 409 | Esta cotação não tem fornecedores, e já não se podem juntar. Cancele-a e crie outra com os fornecedores a convidar. | igual |
| `FORNECEDOR_NAO_CONVIDADO` | 422 | Este fornecedor não foi convidado para a cotação. | igual |
| `COTACAO_VENCIDA` | 409 | A validade da cotação já passou. | — |
| `VENCEDOR_SEM_RESPOSTA` | 409 | Este fornecedor ainda não respondeu. | igual |
| `COTACAO_DE_OUTRA_REQUISICAO` | 409 | A cotação pertence a outra requisição. | igual |
| `COTACAO_INCOMPLETA` | 409 | Este fornecedor não deu preço a todas as linhas da cotação. | — |
| `COTACAO_JA_CONVERTIDA` | 409 | Esta cotação já deu um pedido. | — |
| `QUANTIDADE_EXCEDIDA` | 409 | Recebe-se mais do que falta entregar. | igual |
| `RECEPCAO_ANTERIOR_AO_PEDIDO` | 422 | A mercadoria não pode ter chegado antes do pedido. | — |
| `CONTA_DEBITO_INVALIDA` | 422 | Esta conta não serve para registar uma despesa. | `CONTA_CONTABIL_OBRIGATORIA` |
| `IVA_NAO_BATE` | 422 | A base, a taxa e o IVA não batem com o valor. | `PARTIDAS_DESEQUILIBRADAS` |
| `DOCUMENTO_DO_FORNECEDOR_REPETIDO` | 409 | Esta factura do fornecedor já foi registada. | — |
| `CONTA_DE_RECEPCAO` | 409 | Esta dívida nasceu de uma recepção e não se cancela. | `CONTA_PAGAR_DE_RECEPCAO` |
| `CONTA_COM_PAGAMENTOS` | 409 | A conta já tem pagamentos. | igual |
| `CONTA_A_PAGAR_TERMINADA` | 409 | Esta conta já foi paga ou cancelada. | `ESTADO_INVALIDO`, `TRANSICAO_INVALIDA` |

`VALOR_DEMASIADO_GRANDE` (10 000 000 000 000 ou mais): valor estimado da requisição, total de uma resposta, total de um pedido, criado ou convertido.

`CONTA_DEBITO_INVALIDA` é para uma conta que vem no pedido mas não serve; sem conta é `PEDIDO_INVALIDO`.

Motivo em falta, itens repetidos, casas a mais e quantidades que não somam são `PEDIDO_INVALIDO`. `CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO` não existe: o pedido nem entra no corpo.

## 8. Corpos, filtros e estados

Dinheiro e quantidades em texto (`"1234.50"`), como no resto da API: 2 casas no dinheiro, 4 nas quantidades; a mais dá `PEDIDO_INVALIDO`. `?` é opcional. Instantes em RFC 3339; `dia` é `AAAA-MM-DD`. Toda a linha tem `ordem` na resposta, e é por ela que se refere.

### Estados aceites

Noutro estado: `DOCUMENTO_NOUTRO_ESTADO`, com `documento` (`REQUISICAO_COMPRA`, `COTACAO_RFQ` ou `PEDIDO_COMPRA`), `numero` e `estado` nos detalhes: numa conversão pode ser qualquer dos dois. «Não vencida» verifica-se depois do estado, e vencida dá `COTACAO_VENCIDA`. Repetir uma mudança já feita também o dá: o Posto relê o documento.

| Operação | De | Para |
| --- | --- | --- |
| Requisição: editar | RASCUNHO | igual |
| submeter | RASCUNHO | EM_APROVACAO, ou APROVADA sem circuito activo |
| decidir | EM_APROVACAO (senão `APROVACAO_ENCERRADA`) | igual, APROVADA ou REJEITADA |
| cancelar | RASCUNHO, EM_APROVACAO, APROVADA | CANCELADA |
| converter | APROVADA, com uma cotação ADJUDICADA, dela ou sem requisição | CONVERTIDA |
| Cotação: enviar | RASCUNHO, com convidados (senão `COTACAO_SEM_FORNECEDORES`), não vencida | ENVIADA |
| responder | ENVIADA, RESPONDIDA, não vencida | RESPONDIDA |
| adjudicar | RESPONDIDA, não vencida, com preço do vencedor em todas as linhas (senão `COTACAO_INCOMPLETA`) | ADJUDICADA |
| cancelar | RASCUNHO, ENVIADA, RESPONDIDA, mesmo vencida | CANCELADA |
| Pedido: editar | RASCUNHO | igual |
| enviar | RASCUNHO, com o fornecedor activo (senão `FORNECEDOR_INACTIVO`). Depois disso já não se verifica: confirma-se, recebe-se e paga-se na mesma | ENVIADO |
| decidir | ENVIADO com aprovações por decidir (senão `APROVACAO_ENCERRADA`) | igual, CONFIRMADO ou CANCELADO |
| confirmar | ENVIADO sem aprovações por decidir (senão `PEDIDO_EM_APROVACAO`) | CONFIRMADO |
| pôr em trânsito | CONFIRMADO | EM_TRANSITO |
| receber | EM_TRANSITO, RECEBIDO_PARCIAL | RECEBIDO_TOTAL se todas as linhas estiverem completas; senão RECEBIDO_PARCIAL se já se aceitou algo; senão igual |
| cancelar | RASCUNHO, ENVIADO, CONFIRMADO | CANCELADO. A requisição fica CONVERTIDA |
| fechar em falta | RECEBIDO_PARCIAL | FECHADO_EM_FALTA |
| Conta a pagar: pagar | em falta > 0 e não cancelada (senão `CONTA_A_PAGAR_TERMINADA`) | calcula-se |
| cancelar | sem origem, sem pagamentos, não cancelada | cancelada |

Situação de uma conta na resposta, por esta ordem: `CANCELADA`, `PAGA` (em falta 0), `VENCIDA`, `PARCIALMENTE_PAGA`, `ABERTA`.

### Corpos

| Operação | Corpo |
| --- | --- |
| Circuito (criar e alterar) | `id` (só ao criar), `tipo` (`REQUISICAO_COMPRA`, `PEDIDO_COMPRA`; não muda), `nome` 1–100, `activo`, `niveis` ≥ 1: `nivel` ≥ 1 sem repetir, `nome`, `minimo`, `maximo` > `minimo`, `quorum`, `aprovadores` ≥ 1 sem repetir. Alterar substitui todos os níveis e não mexe no que já corre. Criar outra vez com o mesmo `id`: se o circuito gravado for igual, devolve-o; se não, mesmo por ter sido alterado entretanto, `OPERACAO_JA_REGISTADA` |
| Circuito: activação | `activo` |
| Requisição | `id`, `data`, `departamento` 1–100, `prioridade?` (MEDIA), `justificacao` 10–2000, `entregaDesejada?` dia, `observacoes?` ≤ 2000, `linhas` 1–200: `produto?`, `descricao` 1–500, `unidadeMedida` 1–30, `quantidade` > 0, `precoEstimado` ≥ 0, `observacoes?` |
| Requisição: editar | o cabeçalho, sem `id` nem linhas; `data` no mesmo ano |
| Cotação | `id`, `requisicao?` (em qualquer estado, como no gespro, que não o verifica; por isso não se tranca. A inexistente dá `NAO_ENCONTRADO`, e a conversão é que a exige APROVADA), `validaAte` dia ≥ hoje, `observacoes?`, `fornecedores` (pode vir vazia; sem repetir; activos), `linhas` 1–200: `produto?`, `descricao`, `unidadeMedida`, `quantidade`, `especificacoes?`. Não há como convidar depois |
| Cotação: responder | `prazoEntregaDias` 1–365, `condicoesPagamento?` ≤ 200, `observacoes?`, `linhas` ≥ 1: `ordem` sem repetir, `precoUnitario` > 0, `prazoEntregaDias?` 1–365 (o da resposta), `marca?`, `observacoes?`. Substitui a resposta inteira |
| Cotação: adjudicar | `fornecedor`. O gespro aceita observações e deita-as fora: aqui nem entram |
| Pedido | `id`, `fornecedor` activo, `data`, `condicoesPagamento` 1–200, `prazoEntregaDias` 1–365, `entregaPrevista` dia, `enderecoEntrega` 1–500, `observacoes?`, `linhas` 1–200: `produto?`, `descricao`, `unidadeMedida`, `quantidade` > 0, `precoUnitario` > 0, `desconto?` ≥ 0 (valor da linha), `taxaIva?` (obrigatória sem produto, recusada com ele), `observacoes?` |
| Pedido: converter | `id`, `requisicao` (a da cotação, se ela tiver uma), `cotacao`. Data de hoje; condições e prazo da resposta, ou «30 dias» e 30; entrega prevista hoje mais o prazo; endereço «A definir» |
| Pedido: editar | `condicoesPagamento`, `prazoEntregaDias` 1–365, `entregaPrevista`, `enderecoEntrega`, `observacoes?` |
| Decisão (requisição e pedido) | `nivel`, `aprovada`, `observacoes?` (obrigatórias ao rejeitar). Um `nivel` que não seja o corrente: `APROVACAO_ENCERRADA` |
| Recepção | `id`, `data`, `armazem?`, `guia?` ≤ 100, `observacoes?`, `linhas` 1–200: `pedidoLinha`, `recebida` > 0, `aceite`, `rejeitada`, `motivoRejeicao?`, `observacoes?`. A mesma linha do pedido pode repetir-se. Falta o armazém quando é preciso: `PEDIDO_INVALIDO` |
| Conta à mão | `id`, `fornecedor` (pode estar inactivo), `descricao` 1–500, `valor` > 0, `contaDebito`, `emitidaEm`, `venceEm`, `observacoes?`, `documento?`: `numero` 1–100, `data`; `iva?`: `tipoAquisicao`, `linhas` ≥ 1: `taxa` sem repetir, `base`, `iva`, não ambos a zero. `iva` exige `documento` |
| Pagamento | `id`, `valor` > 0, `pagoEm`, `meio` (`DINHEIRO`, `TRANSFERENCIA`, `CHEQUE`, `MPESA`, `EMOLA`), `contaBancaria?`, `sessaoCaixa?`, `referencia?` ≤ 200, `observacoes?` |
| Cancelar, fechar em falta | `motivo` 1–500 |

### Filtros e respostas

Além de `pesquisa` e `pagina`: requisições `estado`, `prioridade`; cotações `estado` (com `VENCIDA`, calculada: RASCUNHO, ENVIADA ou RESPONDIDA com a validade passada. Filtrar por um desses três traz também as vencidas), `requisicao`; pedidos `estado`, `fornecedor`; contas `situacao`, `fornecedor`, `venceDesde`, `venceAte`. Da mais recente para a mais antiga; as contas, da que vence primeiro para a que vence depois. 
Cada página traz `indicadores`, sobre todos os documentos e não só os filtrados, como no gespro; nas cotações, ao contrário do gespro, as vencidas não contam como abertas nem como respondidas:

| Lista | `indicadores` |
| --- | --- |
| requisições | `total`, `pendentes` (EM_APROVACAO), `aprovadas` (APROVADA), `valor` (Σ do valor estimado de todas, em qualquer estado) |
| cotações | `total`, `emAberto` (ENVIADA não vencida), `comResposta` (RESPONDIDA não vencida), `adjudicadas` |
| pedidos | `total`, `emAndamento` (ENVIADO, CONFIRMADO, EM_TRANSITO, RECEBIDO_PARCIAL), `recebidos` (RECEBIDO_TOTAL), `valor` (Σ do total de todos, em qualquer estado) |
| contas | `total`, `emDivida` (Σ em falta das não canceladas), `vencidas`, `liquidadas` (PAGA) |

Cada `GET …/{id}`, e cada criação ou mudança, devolve o documento inteiro:
- **circuito:** `id`, `tipo`, `nome`, `activo`, níveis por ordem, com os aprovadores (`id`, `nome`, `podeAprovar`). A lista traz os mesmos campos, sem páginas: são poucos;
- **requisição:** cabeçalho, linhas, níveis (com `corrente`, aprovadores e decisões), e o pedido em que deu;
- **cotação:** cabeçalho, linhas, convidados com a resposta, vencedor, `vencida`, o pedido em que deu;
- **pedido:** cabeçalho, totais, linhas com `recebida` (soma do aceite), `emFalta` e `controlaStock` (o do produto de hoje; falso sem produto), níveis, recepções (com `comDivergencia`, e a conta: id, número, valor, em falta, vencimento), requisição e cotação;
- **conta:** cabeçalho, documento, IVA por taxa, `lancadaEm`, origem (`recepcao` e `pedido`, com `id` e `numero`), `pago`, `emFalta`, `situacao`, pagamentos e cancelamento, com `porNome` (o nome de hoje, de `contratos.Pessoas`);
- **pagamento:** o pagamento, a conta como ficou e `abrirGaveta?`.

`GET /compras/aprovadores`: lista de `id` e `nome`, por nome, sem páginas.

`GET /contas-a-pagar/contas-a-debitar`: lista de `codigo` e `nome`, por código, sem páginas.

`GET /contas-a-pagar/antiguidade`: por fornecedor, `corrente`, `de1a30`, `de31a60`, `de61a90`, `mais90` e `total`, em dias civis de Maputo depois do vencimento. Só contas em falta.

**Exportar:** sem operação própria. Compras e o Núcleo publicam as tabelas todas por `contratos.DadosExportaveis`, que passa também em Leitura.

## 9. Decidido, e o que mudava se voltasse atrás

**[D]** Aceites em 2027-01-01.

| # | Decisão | O que muda |
| --- | --- | --- |
| 1 | Corrigir três defeitos do gespro: converter as linhas da cotação vencedora, vencer pelos dias do fornecedor, e não confirmar um pedido por aprovar | A conversão lê as linhas da requisição; `reconhecer` recebe o vencimento; sai `PEDIDO_EM_APROVACAO` e a fotografia do pedido. Tabelas iguais |
| 2 | Não registar já a factura sobre uma recepção | Uma operação `POST /contas-a-pagar/{id}/documento`, um lançamento C 44311 / D 4432x, e quem escreva `conta_pagar_documento`. A tabela já lá está, e a base de cada taxa lê-se em `conta_pagar_iva`. Só depois da resposta sobre o pro rata |
| 3 | Sem devolução nem correcção de recepção | Tabela de devolução e saída de stock com a mesma origem. `recepcao_compra` não muda |
| 4 | Sem anulação de pagamento | Tabela `pagamento_fornecedor_anulacao`, e a soma do pago passa a saltá-los, também no trigger |
| 5 | Aprovar a própria requisição | Uma recusa em `decisao` |
| 6 | Um armazém por recepção; linhas sem produto sem stock | `armazem` passa para a linha; `Stock` recebe-o por linha e tranca saldos de vários |
| 7 | Sem contactos, documentos e avaliações | Tabelas do Núcleo à parte |
| 8 | Sessão indicada pelo Posto, recusa sem saldo | Nada a mudar na base |
| 9 | 211 cresce sem custo das vendas: **[C]** | Só lançamentos futuros; os de um mês fechado não se corrigem |

## 10. Por recomendação nossa

Nenhuma destas foi ainda confirmada: todas são **[R]**. A 10 e a 13 são de contabilidade, e por isso também **[C]**.

| # | Pergunta | Recomendação, já escrita aqui | Desfazer |
| --- | --- | --- | --- |
| 10 | Linhas sem produto, e produtos sem stock, debitam 211 Mercadorias e 44311 no gespro. Um serviço fica no activo e acaba no custo das vendas | Manter a conta do gespro por agora e juntar à pergunta 9 do contabilista. Até lá, os serviços registam-se como conta à mão, com a conta de gasto certa, e o ecrã di-lo | Lançamentos só por estorno: decidir **antes** de o primeiro cliente receber um serviço |
| 11 | Uma cotação sem requisição converte-se as vezes que se quiser no gespro | Uma cotação, um pedido (`UNIQUE`) | Fácil: tirar a restrição |
| 12 | Quem ficou por decidir num nível já aprovado ainda decide no gespro, e pode duplicar o nível seguinte ou rejeitar | Só o nível corrente decide | Fácil |
| 13 | IVA a 5% numa conta à mão | Não mexer no pacote de taxas. Só se separa o IVA à taxa da categoria NORMAL, e fica em 44311; o das outras vai ao gasto. Guardam-se a base e o IVA de cada taxa | Uma conta paga não se cancela e um mês fechado não se corrige; mas `conta_pagar_iva` diz quanto faltou deduzir, e regulariza-se num mês aberto |
| 14 | Contas a debitar numa conta à mão: no gespro qualquer uma, até 421 ou 111 | Recusar 11, 12, 42 e 443. O ecrã escolhe de `GET /contas-a-pagar/contas-a-debitar`, que já as tira | Fácil |
| 15 | As séries de Compras podem nascer no ano anterior | Sim | Os números emitidos ficam |
| 16 | Conferir o IVA de uma conta à mão com a taxa, e a que folga | 1,00 MT para cada lado, em cada taxa. Limite: numa factura muito pequena a folga não distingue 5% de 16% (base 9,00: 0,45 contra 1,44). O tratamento das linhas a 5% é o da 13, **[C]** | Fácil |
