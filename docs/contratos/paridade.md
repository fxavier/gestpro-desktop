# Paridade da fatura com o gespro

`paridade/gerar.sh` corre o gespro no commit `4362766` sobre `fatura-cenario.json` e escreve `fatura-4362766.json`. O teste Java emite o mesmo cenário pela API, com o relógio parado em 2026-06-01, e compara tudo: número, totais, linhas, serialização do hash, hash, lançamento, balancetes e conteúdo do PDF. Depois das faturas, o mesmo com 12 notas de débito (`notasDebito`), menos o PDF, que o gespro não tem: o hash delas leva no fim o número da fatura, vazio se não houver, e o motivo. Uma diferença que não esteja aqui é um erro.

## Diferenças esperadas

Cada uma tem o seu teste, menos as que são só funções por fazer (assinaladas com †): aí não há comportamento que testar.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Período fechado | `PERIODO_FECHADO` | Ainda não há fecho. A fatura sai: prova-o `SemFechoDePeriodosTest`. O teste do cenário salta este passo, senão mudava os números seguintes |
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
| Custo das vendas | Acerto mensal | Não há: faltam as compras e o fecho de períodos |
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

## Diferenças esperadas de Compras

`ComprasParidadeTest` repete pela API os 192 passos de `compras-cenario.json` e compara com `compras-4362766.json`: 105 dão o mesmo, campo a campo, e nos outros cada valor diferente é o que esta tabela diz. Prova as linhas sem outro teste indicado. As marcas **[R]** e **[C]** são as de `compras.md`.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Motivo de cancelar um documento de compra | Substitui as observações | Campo próprio; as observações não mudam. Também `RequisicoesTest.cancelaSeAntesEDepoisDeAprovada` |
| Linhas e preços de um pedido convertido | Os da requisição | Os da cotação adjudicada. Também `ConversaoTest.asLinhasSaoDaCotacaoAosPrecosDoVencedor` |
| Vencimento da dívida de uma recepção | Data mais o prazo de entrega do pedido | Data mais os dias de pagamento do fornecedor |
| Conta debitada por uma recepção | Vazia na dívida | 211, gravada na dívida |
| Conta a pagar sem IVA à taxa normal | Base e IVA gravados, e uma partida a zero | **[R][C]** Valor inteiro na conta debitada, base e IVA vazios, sem partida a zero; as linhas por taxa guardam-se. Também `ContasAMaoTest.semIvaDaTaxaNormalNaoHaBaseNemIva` |
| Decidir num nível que já passou | Aceita, e duplica o nível seguinte | `APROVACAO_ENCERRADA`: só o nível corrente decide. Também `AprovacoesTest.osNiveisDecidemPorOrdemEUmDeCadaVez` |
| Cancelar uma requisição em aprovação | Recusado | Aceite |
| Total de uma requisição | Arredonda-se no fim | A soma das linhas arredondadas |
| Nível que não é o seguinte | Salta-se, e a requisição fica aprovada | Segue-se o nível seguinte que cobre o valor |
| Níveis de aprovação por decidir | Cada nível nasce quando lá se chega | Nascem todos ao submeter ou enviar. Também `AprovacoesTest.mudarOuDesactivarOCircuitoNaoMexeNoQueJaCorre` |
| Pedido com circuito activo | Envia-se e confirma-se sem aprovação | Enviar abre a aprovação; antes dela, `PEDIDO_EM_APROVACAO`. Também `EstadosDosPedidosTest.comCircuitoSoOUltimoQuorumConfirma` |
| Enviar um pedido a um fornecedor desactivado | Aceita | `FORNECEDOR_INACTIVO`, só no envio; depois confirma-se, recebe-se e paga-se na mesma: `RecepcoesTest.umFornecedorDesactivadoSoNaoRecebePedidosNovos` |
| Cotação com a validade passada | Adjudica-se | `COTACAO_VENCIDA`. Também `CotacoesNoTempoTest.aValidadeAcabaAMeiaNoiteDeMaputo` |
| Adjudicar a quem não deu preço a tudo | Aceita e converte | `COTACAO_INCOMPLETA` |
| Converter duas vezes a mesma cotação | Aceita com outra requisição | `COTACAO_JA_CONVERTIDA` |
| Conta a pagar vencida | Paga em parte, deixa de estar vencida | Calcula-se: continua vencida. Também `DividasNoTempoTest.venceMeiaNoiteDeMaputoDepoisDoDia` |
| IVA de uma conta a pagar sem documento | Aceita base e IVA sem tipo, mesmo que não somem | `PEDIDO_INVALIDO`: o IVA exige tipo de aquisição e documento |
| IVA de uma conta a pagar à mão | 44321 ou 44323, conforme o tipo de aquisição | **[R][C]** 44311, e só o da taxa normal; o resto vai ao gasto. Também `ContasAMaoTest.soOIvaDaTaxaNormalSeSeparaEOResteVaiAoGasto` e `nadaVaiParaOIvaDedutivel` |
| IVA de cada taxa numa dívida | Uma só taxa por conta | Base e IVA de cada taxa |
| IVA de uma conta à mão contra a taxa | Não se confere | **[R]** `IVA_NAO_BATE` com mais de 1,00 de diferença em cada taxa: `ContasAMaoTest.oIvaConfereSeComATaxaComUmMeticalDeFolga` |
| Mesmo documento do mesmo fornecedor | Entra as vezes que se quiser | Uma vez por ano; depois, `DOCUMENTO_DO_FORNECEDOR_REPETIDO`: `ContasAMaoTest.oMesmoDocumentoDoMesmoFornecedorSoEntraUmaVezPorAno` |
| Contas a debitar numa conta à mão | Qualquer uma | `CONTA_DEBITO_INVALIDA` em 11, 12, 42 e 443: `ContasAMaoTest.haContasQueNaoServemParaUmaDespesa` |
| Conta a pagar sem conta a debitar | `CONTA_CONTABIL_OBRIGATORIA` | `PEDIDO_INVALIDO`, no campo `contaDebito`. Também `ContasAMaoTest.oQueFaltaOuNaoCabeRecusaSe` |
| Factura de um mês fechado | Recusada | **[R]** Guarda a sua data e lança-se no dia do registo: `DividasComMesFechadoTest.umaFacturaQueChegaDepoisDoFechoGuardaASuaDataELancaHoje`. Uma recepção num mês fechado recusa-se: `RecepcoesEPeriodosTest.numMesFechadoNaoEntraNadaNemSequerORejeitado` |
| Motivo de cancelar uma conta a pagar | Na conta e nas observações do estorno | Só no cancelamento da conta; o lançamento não tem observações. Também `CancelarContasTest.estornaComADataDeHojeELibertaODocumento` |
| Histórico das partidas de uma dívida ou de um pagamento | Vazio | O do lançamento; num estorno, o do lançamento que se estorna |
| Total de saídas de um caixa aberto | A coluna só se escreve ao fechar: até lá 0,00, embora a lista o mostre somado | Somado a cada leitura |
| Documento de um pagamento a fornecedor | `Pagamento` | `PagamentoFornecedor` |
| Permissão do meio ao pagar a um fornecedor | Só o numerário a exige (`caixa:operar`) | Todos: `caixa:operar` em dinheiro, `financas:banca:escrita` nos outros: `PagamentosTest.semAPermissaoDoMeioNaoSePaga` |
| Desconto maior do que a linha de um pedido | Aceite | `DESCONTO_EXCEDE_A_LINHA` |
| Casas a mais no preço | Aceites | `PEDIDO_INVALIDO` |
| Número de um pedido que falha | Perde-se | Não se gasta |
| Armazéns de uma recepção | Um por linha | Um por recepção; com mais, `PEDIDO_INVALIDO` |
| Códigos das recusas de Compras | Os do gespro | Os da secção 7 de `compras.md` |
