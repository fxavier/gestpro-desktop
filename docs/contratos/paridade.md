# Paridade da fatura com o gespro

`paridade/gerar.sh` corre o gespro no commit `4362766` sobre `fatura-cenario.json` e escreve `fatura-4362766.json`. O teste Java emite o mesmo cenário pela API, com o relógio parado em 2026-06-01, e compara tudo: número, totais, linhas, serialização do hash, hash, lançamento, balancetes e conteúdo do PDF. Depois das faturas, o mesmo com 12 notas de débito (`notasDebito`), menos o PDF, que o gespro não tem: o hash delas leva no fim o número da fatura, vazio se não houver, e o motivo. Uma diferença que não esteja aqui é um erro.

## Diferenças esperadas

Cada uma tem o seu teste, menos as que são só funções por fazer (assinaladas com †): aí não há comportamento que testar.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Moeda | `MOEDA_NAO_SUPORTADA` se não for MZN | O pedido não tem moeda, é sempre MZN: mandá-la dá `PEDIDO_INVALIDO` |
| Desconto maior do que a linha | `VALIDACAO` | `DESCONTO_EXCEDE_A_LINHA` |
| Taxa reduzida de 5% | Recusada: só conhece 0% e 16% | Aceite desde 2023-01-01 |
| Taxa de IVA de um produto | Guarda a taxa | Guarda a categoria de IVA; a taxa é a que vigora no dia |
| Taxa que não existe | `VALIDACAO` | `TAXA_IVA_SEM_VIGENCIA` |
| Vencimento antes da emissão | `VALIDACAO` | `VENCIMENTO_ANTERIOR_A_EMISSAO` |
| Campos das recusas `VALIDACAO` | Nomes do formulário do gespro | Outro código, sem campo |
| Estado da fatura; tipo e estado do lançamento | `EMITIDA`; `AUTOMATICO`, `LANCADO` | Não se gravam: nesta fase só há um valor possível |
| Datas no PDF | Dia em UTC, o fuso do servidor de produção | Dia em Maputo |
| Emoji e caracteres de controlo no PDF | Conforme o tipo de letra | «?». O hash e os dados não mudam |
| Quantidade no PDF | Duas casas: 0,335 kg sai 0,34 e a conta não bate | As casas que tem, no mínimo duas |
| Total pago no PDF | «0,00» | Não aparece: não há pagamentos nesta fase |
| `DELETE` de uma fatura | A base aceita | A base recusa |
| Casas decimais da quantidade | Sem limite, arredondada a 4 no hash | No máximo 4 |
| Linhas por fatura | Sem limite | 200 |
| Histórico do cliente † | Tabela própria, com uma linha por facto | Consulta sobre os documentos e, para desactivar e activar, sobre a Auditoria (Q-10). Sem descrições nem ajustes à mão, e a desactivação sem motivo também aparece |
| Total do documento | Sem limite | `VALOR_DEMASIADO_GRANDE` a partir de 10 000 000 000 000 |
| Algarismos da quantidade e do preço | Sem limite | Os do contrato; a mais dá `PEDIDO_INVALIDO` |
| Confirmação do e-mail para emitir † | Obrigatória | Não existe: pode não haver e-mail |
| E-mail, telefone e morada do cliente | Obrigatórios | Opcionais |
| Categoria do produto e conta de vendas por família † | Existem | Fase 2: tudo a 711 |
| Série do ano seguinte | Criada em Dezembro ou por botão | Criada na primeira emissão desse ano, em cada tipo de documento. Depois de o ano passar já não nasce: um documento com data dele dá `SERIE_NAO_ENCONTRADA` |

## Diferenças esperadas da fase 2

`paridade/gerar.sh` escreve também `stock-4362766.json` e `pos-4362766.json`. Cada passo guarda o resultado ou o código da recusa e tudo o que mudou; uma recusa não muda nada. `--defeitos` reproduz os defeitos do gespro, fora da referência.

O teste Java trata à parte os passos com `diferenca`. A venda a 5% salta-se, para não mudar os números e hashes seguintes. Os saldos finais de G também diferem, por causa das 4 casas. De uma recusa compara-se só o código, e não o pormenor.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| `OPERADOR` e `LEITURA` não consultam folhas salariais nem recibos | Ambos com `rh:payroll:read` | Sem ela: os salários de todos só os vêem `ADMIN`, `GESTOR` e `FINANCEIRO` |
| `OPERADOR` cria e altera produtos | Com `produtos:write` | Com `produtos:criar` e `produtos:editar`, que são as que o servidor verifica |
| Fechar ou cancelar o caixa de outra pessoa | Ninguém pode | Quem tiver `caixa:fechar_de_outro` (ADMIN e GESTOR), ou com a aprovação por PIN de quem a tem; senão `APROVACAO_NECESSARIA`. A Auditoria guarda quem fechou e quem aprovou |
| Vender no caixa de outra pessoa | `SESSAO_CAIXA_DE_OUTRO_UTILIZADOR` | O caixa é do terminal: cada operador vende nele com a sua sessão POS |
| Fechar o caixa sem Licença válida | Recusado | Passa |
| Sangria acima do saldo esperado | Aceita | `SALDO_DE_CAIXA_INSUFICIENTE` |
| Sangria e reforço no caixa de outra pessoa | Aceites | Só com `caixa:fechar_de_outro` |
| Terminais POS | Nenhum serviço os cria | Criam-se e desactivam-se |
| Quantidades de stock | 2 casas no saldo, sem limite no pedido: divergem | 4 casas em todo o lado; a mais dá `PEDIDO_INVALIDO` |
| Vender durante uma contagem | O ajuste repõe o que se vendeu entre abrir e contar | Ao contar, fixa-se o saldo desse momento |
| Contagem de todos os armazéns | Uma só | Uma por armazém |
| Diferença justificada acima de 5% | Sem aprovação e sem contar | Exige contagem e aprovação |
| Cancelar uma contagem reconciliada | Aceita, e os ajustes ficam | `CONTAGEM_NAO_ABERTA` |
| Produto que nunca teve stock no armazém | Não se pode contar | Acrescenta-se à contagem |
| Serviços | Precisam de stock para se venderem | `controlaStock` falso: vendem-se sem stock |
| Código de barras | Pode repetir-se | Único |
| Movimento manual | Pode dizer que é uma venda | Só `Manual`, `Perda` e `StockInicial` |
| Custo das vendas | Acerto mensal | Não há: faltam as compras. O fecho grava `sem_custo_das_vendas` |
| Permissões `caixa:configurar` e `pos:configurar` | Não existem | ADMIN e GESTOR |
| Preço, taxa e desconto no POS | Os que o Posto mandar | Os do produto; sem desconto |
| Quem anula ou devolve com vários caixas abertos | Sai de um qualquer | Sai do caixa onde tem a sessão POS |
| Abrir outra vez a sessão POS | `SESSAO_JA_ABERTA` | Devolve a mesma |
| Histórico das partidas ao devolver o dinheiro | Vazio | O do lançamento |
| Aviso de limite de crédito ao vender | Uma frase em `avisos` | Os dois valores em `avisoDeCredito`; a frase é do ecrã |
| Anular uma venda com nota de crédito | `VENDA_COM_NOTA_CREDITO` se houver alguma não cancelada | Só se houver uma por liquidar; senão anula-se o que resta |
| Anular uma venda a crédito já recebida na Faturação | `NC_COMPENSACAO_EXCEDE_SALDO` | Abate-se o que falta pagar e devolve-se o que se recebeu |
| Devolver parte de uma venda | Pede-se, aprova-se e processa-se, em passos separados | Um só pedido, que o supervisor pode aprovar com o PIN |
| Meios de pagamento | `M-PESA` e `E-MOLA` na Faturação, `MPESA` e `EMOLA` no POS | Sempre `MPESA` e `EMOLA` |
| Anular um recebimento | Não há; estornar o lançamento deixa a fatura paga | Há, com lançamento contrário |
| Anular um recebimento já devolvido por uma nota de crédito | Não há | `RECEBIMENTO_JA_DEVOLVIDO`: o dinheiro saía duas vezes. Com `naoCobrado` (cheque devolvido, transferência falhada) anula-se, e o que a nota devolveu volta a ser dívida |
| Receber ou devolver dinheiro no caixa de outro Posto | Não há Postos | `TERMINAL_DE_OUTRO_POSTO` |
| Lançamento de um recebimento | Documento `Fatura` ou `NotaDebito` | Documento `Recebimento` |
| Linhas da nota de crédito | Livres, só o total conta | Cada uma credita uma linha da fatura; a última leva o que sobra, sem passar um cêntimo |
| Data de uma nota de crédito ou de débito | Pode ser anterior à da fatura | `NOTA_ANTERIOR_A_FATURA` |
| Data futura em faturas, notas e recebimentos | Aceite nas faturas; nas notas e recebimentos não se comparou | `PEDIDO_INVALIDO`: uma só data futura fechava a série a tudo o que viesse antes |
| Facturas passadas em papel numa paragem | Não há | Registam-se com o número e a data do papel, sem gastar números nossos (provisório, questão C7). Permissão nova `faturacao:contingencia:registar`: ADMIN, GESTOR e FINANCEIRO |
| Ano sem série, com data futura | `SERIE_NAO_ENCONTRADA` | `PEDIDO_INVALIDO` |
| Receber com uma nota de crédito por liquidar | Até ao que está em aberto | Até ao que está em aberto menos as notas por liquidar |
| Nota de débito ou fatura a crédito ao Consumidor Final | Só o POS recusa | `CLIENTE_TECNICO` |
| Nota de débito sem conta a creditar, ou com uma que não serve | `CONTA_CREDITO_OBRIGATORIA`; `CONTA_NATUREZA_INVALIDA` | `CONTA_CREDITO_INVALIDA` nos dois casos |
| Motivo de cancelar uma nota | No mínimo 3 caracteres | No mínimo 5 |
| Nota de crédito por liquidar no crédito utilizado | Abate a toda a dívida do cliente | Só até ao que está em aberto na sua fatura |
| Desactivar um cliente com notas de crédito que cobrem a dívida | Aceita | `CLIENTE_COM_DIVIDA`: primeiro liquida-se a nota |
| Liquidar uma nota de crédito | Tudo numa só forma | Abate a dívida e devolve só o que se recebeu a mais |
| Reembolso de uma fatura por pagar | Sai dinheiro | Abate-se à dívida |
| Notas de débito no crédito utilizado | Não contam | Contam |
| PDF das notas | Não há | Há |
| Talão do POS | «Não serve de factura» | É o próprio documento fiscal, com tudo o que o PDF leva e o mesmo hash |
| Impressões | Sem registo nem marca | Registadas; depois da primeira levam «2.ª via» |
| Fatura vencida com pagamento parcial | Deixa de contar como vencida | Continua vencida |
| Fornecedor | E-mail obrigatório; prazo de pagamento a partir de 1 dia | E-mail opcional; prazo a partir de 0 dias |
| Cliente, produto e fornecedor | Sem auditoria | Com auditoria |
| Importação de cadastros e stock | Não há | Há |
| Anular 0,335 a 10,00 | Nota de 0,34 com um desconto de 0,05 inventado | Nota de 0,335, sem desconto |
| Saída manual de stock | Motivo opcional | Motivo obrigatório |
| Contagem cega | Só o ecrã esconde o saldo | O servidor não o manda |
| Motivo de cancelar uma contagem | Junto às observações | Campo próprio |
| Contar ou reconciliar uma contagem já fechada | `TRANSICAO_INVALIDA` | `CONTAGEM_NAO_ABERTA` |
| Quem reconciliou | Só se houve aprovação | Sempre |
| Armazém inactivo | Aceita movimentos | Recusa entradas, transferências para lá e vendas. Deixa sair, e deixa contar: um excedente contado entra |
| Transferência | Sem tipo de documento | `Manual` |
| Deixar de controlar stock | Não existe | `PRODUTO_COM_STOCK` com saldo ou numa contagem aberta |

## Diferenças esperadas do fecho do mês

`paridade/gerar-fecho.sh` corre o gespro sobre dois cenários, `fecho-so-16` e `fecho-com-isenta`, e o `FechoParidadeTest` repete-os pela API. Nas linhas com ‡ o nosso lado tem teste, mas os cenários não confirmam o do gespro: lê-se só no código dele. A linha com † não tem teste: diz o que não existe aqui.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Stock movimentado no mês | Impede o fecho: `SISTEMA_INVENTARIO_POR_ESCOLHER` ou `INVENTARIO_NAO_REGULARIZADO` | Não impede |
| Mês com operações isentas ou a 5% | `PRORATA_NAO_SUPORTADO` | Apura-se. Só se recusa se uma conta 4432x tiver saldo. Os cenários só têm isentas; as vendas a 5% prova-as `ApurarIvaTest.apuraPorTaxaESaldaAsContasNoUltimoInstanteDoMes` |
| Conta do IVA com o saldo do lado contrário (devoluções acima das vendas) | Fica por saldar e o crédito perde-se | Salda-se, passa a 4438 e entra no mês seguinte |
| Divergência nas linhas do apuramento do IVA | Compara o lançado com base × taxa: dá por divergência os cêntimos do arredondamento (0,05 no cenário) | Compara o lançado com o IVA dos documentos, e não com base × taxa; com sinal e só acima de 0,01: no cenário não há nenhuma |
| Histórico das partidas do apuramento | Nulo | «Apuramento do IVA» |
| Histórico das partidas dos recebimentos | Nulo | O do lançamento |
| Documento do lançamento do apuramento ‡ | `PeriodoContabil`, o mês | `ApuramentoIva`, o apuramento. A referência não guarda o tipo, e por isso o cenário não o compara |
| Saldo na 4432 ou 4433 sem subconta ‡ | Ignora | Salda |
| Saldo do mês na 443, 4434, 44343, 4435 ou 4438 ‡ | Ignora | Não apura, com erro do servidor: nenhuma operação deixa lá saldo, e por isso é um defeito e não uma recusa com código |
| Mês por acabar | Apura-se e fecha-se | `PERIODO_POR_TERMINAR` |
| Mês anterior por fechar | Só conta dentro do mesmo ano | Conta também de um ano para o outro |
| Apurar e estornar fora de ordem ‡ | Aceita | Recusa |
| Reabrir | Qualquer mês fechado | Só o último |
| Impedimentos do fecho | Uma lista de códigos, sem um código geral. Três têm outro nome: `SESSAO_CAIXA_ABERTA`, `IVA_NAO_APURADO`, `PERIODO_ANTERIOR_ABERTO` | `PERIODO_COM_IMPEDIMENTOS`, com a lista: `CAIXA_ABERTO`, `IVA_POR_APURAR`, `MES_ANTERIOR_ABERTO` |
| Impedimentos do gespro que aqui não se aplicam † | `RASCUNHOS_NO_PERIODO` e `PERIODO_COM_RASCUNHOS`; `DOCUMENTO_SEM_LANCAMENTO`; `VENDAS_POS_POR_INTEGRAR`; `RECONCILIACAO_EM_ANDAMENTO`; `INVENTARIO_REGULARIZACAO_DESACTUALIZADA` | Não existem, porque esses estados também não. Pela mesma ordem: não há lançamentos nem documentos fiscais em rascunho; um documento fiscal, mesmo em papel, grava-se com o lançamento dele e a base obriga a tê-lo; uma venda lança sempre logo; não há reconciliação bancária (volta a ver-se com a Tesouraria); o fecho não tem custo das vendas |
| Estornar ou declarar fora de estado | `TRANSICAO_INVALIDA` | `IVA_JA_DECLARADO` ou `PERIODO_NAO_APURADO` |
| Data da entrega da declaração ‡ | Sem limites | Anterior ao fim do mês ou futura, `PEDIDO_INVALIDO` |
| Exercício e período 13 | Criam-se | Não existem |
| Lançamentos à mão | Há | Não há |
| Devolução no POS | Número próprio (NDV), que entra no motivo da nota e nos históricos | Sem número: o motivo é o do pedido |
| Verificação dos documentos antes de fechar | Não se exige | Exige-se, depois do fim do mês: `INTEGRIDADE_POR_VERIFICAR` |
| Caixa aberto antes do mês ‡ | Só impedem os do próprio mês | Também impede |
| Balancete gravado no fecho | Só as contas com movimento, com o saldo do mês | Todas as que têm movimento ou saldo, com o saldo acumulado |
| Histórico da devolução em dinheiro | «Devolução em numerário da nota de crédito» | «Devolução da nota de crédito» |
