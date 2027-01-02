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
| Custo das vendas | Acerto mensal | Não há: o fecho não apura resultado (`periodos.md`). O fecho grava `sem_custo_das_vendas` |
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

## Diferenças esperadas de Compras

`ComprasParidadeTest` repete pela API os 194 passos de `compras-cenario.json` e compara com `compras-4362766.json`, campo a campo: 106 dão o mesmo, e nos outros cada valor diferente é o que esta tabela diz. Os valores exactos dos dois lados, um por linha, estão em `compras-diferencas.txt`. O cenário prova as linhas que não citam um teste; as que dizem «Também» têm os dois. As marcas **[R]** e **[C]** são as de `compras.md`.

*(lido, não corrido)* quer dizer que o lado do gespro se leu no código do commit `4362766`, mas o cenário não o corre: só o nosso lado tem teste. «Só lido no código» diz o mesmo, mas só da parte que vem a seguir; o resto dessa linha o cenário corre. `ComprasParidadeTest.asDiferencasSaoAsDeParidade` tem a lista das linhas e confere a marca.

Não se comparam com um valor nosso, porque aqui não existem: `tipoDocumento` da conta, `entregaReal` do pedido, o estado do pagamento e as observações do lançamento. Exige-se só que o gespro lá tenha sempre `FACTURA`, vazio, `CONCLUIDO` e vazio (menos nos estornos, que têm linha). `validade` e `entregaPrevista` comparam-se pelo dia de Maputo, que é o que aqui se grava. O custo unitário do stock não se compara: o movimento do gespro não o tem; prova-o `RecepcoesTest.umPedidoEmTresRecepcoes`.

Uma folga do gespro não é diferença, porque nunca se observa: ao pagar, aceita até 0,001 a mais do que falta e dá a conta por paga com 0,001 em falta, mas o seu esquema só deixa passar duas casas, no pagamento (`validations/compras.ts:461`) e na conta (`validations/compras.ts:405`). Aqui não há folga, e três casas também se recusam: `PagamentosTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto`.

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Motivo de cancelar um documento de compra | Nas observações: na requisição substitui-as; na cotação e no pedido junta-se a elas (`Cancelada: …`, `Cancelado: …`) (só lido no código: a junção, na cotação, a observações que já havia) | Campo próprio; as observações não mudam. Também `RequisicoesTest.cancelaSeAntesEDepoisDeAprovada` |
| Motivo de rejeitar uma requisição | Só na decisão de quem rejeitou | Na decisão e no campo próprio da requisição. Também `AprovacoesTest.umaRejeicaoAcabaComARequisicao` |
| Linhas e preços de um pedido convertido | Os da requisição | Os da cotação adjudicada. Também `ConversaoTest.asLinhasSaoDaCotacaoAosPrecosDoVencedor` |
| Vencimento da dívida de uma recepção | Data mais o prazo de entrega do pedido | Data mais os dias de pagamento do fornecedor |
| Conta debitada por uma recepção | Vazia na dívida | 211, gravada na dívida |
| Conta a pagar sem IVA à taxa normal | Base e IVA gravados. Com tipo de aquisição, o IVA vai a 4432x seja qual for a taxa; só num documento isento essa partida é de zero (só lido no código: as outras taxas) | **[R][C]** Valor inteiro na conta debitada, base e IVA vazios, sem partida de IVA; as linhas por taxa guardam-se. Também `ContasAMaoTest.semIvaDaTaxaNormalNaoHaBaseNemIva` |
| Decidir num nível que já passou | Aceita, e duplica o nível seguinte | `APROVACAO_ENCERRADA`: só o nível corrente decide. Também `AprovacoesTest.osNiveisDecidemPorOrdemEUmDeCadaVez` |
| Cancelar uma requisição em aprovação | Recusado | Aceite |
| Total de uma requisição | Arredonda-se no fim | A soma das linhas arredondadas |
| Nível que não é o seguinte | Salta-se, e a requisição fica aprovada | Segue-se o nível seguinte que cobre o valor |
| Níveis de aprovação por decidir | Cada nível nasce quando lá se chega. O circuito relê-se a cada decisão: mudá-lo ou desactivá-lo a meio muda quem falta aprovar e quando acaba (só lido no código: a releitura) | Nascem todos ao submeter ou enviar. Também `AprovacoesTest.mudarOuDesactivarOCircuitoNaoMexeNoQueJaCorre` |
| Pedido com circuito activo | Envia-se e confirma-se sem aprovação | Enviar abre a aprovação; antes dela, `PEDIDO_EM_APROVACAO`. Também `EstadosDosPedidosTest.comCircuitoSoOUltimoQuorumConfirma` |
| Comprar a um fornecedor desactivado | Não se verifica: convida-se, encomenda-se, converte-se e envia-se *(lido, não corrido)* | `FORNECEDOR_INACTIVO` ao criar a cotação, ao criar o pedido, ao converter e ao enviar: `CotacoesTest.osPedidosInvalidosNaoGastamNumero`, `PedidosTest.osPedidosInvalidosNaoDeixamRasto`, `ConversaoTest.asRecusasNaoDeixamNada`. Depois de enviado confirma-se, recebe-se e paga-se na mesma: `RecepcoesTest.umFornecedorDesactivadoSoNaoRecebePedidosNovos` |
| Cotação com a validade passada | Não se verifica: cria-se já passada, envia-se, responde-se e adjudica-se (só lido no código: criar, enviar e responder) | Criá-la dá `PEDIDO_INVALIDO`; enviar, responder e adjudicar, `COTACAO_VENCIDA`. Também `CotacoesNoTempoTest.aValidadeAcabaAMeiaNoiteDeMaputo` |
| Indicadores das cotações | Contam como abertas todas as `ENVIADA` e como respondidas todas as `RESPONDIDA`, mesmo vencidas *(lido, não corrido)* | As vencidas não contam como abertas nem como respondidas: `CotacoesNoTempoTest.aValidadeAcabaAMeiaNoiteDeMaputo` |
| Adjudicar a quem não deu preço a tudo | Aceita e converte | `COTACAO_INCOMPLETA` |
| Converter duas vezes a mesma cotação | Aceita com outra requisição | `COTACAO_JA_CONVERTIDA` |
| Conta a pagar vencida | O estado fica `ABERTA` ou `PARCIALMENTE_PAGA`: só `actualizarVencidas` escreve `VENCIDA`, e nenhum código do servidor a chama. O filtro e o indicador de vencidas vêem a data (só lido no código: o filtro e o indicador) | Calcula-se a cada leitura, também quando está paga em parte. Também `DividasNoTempoTest.venceMeiaNoiteDeMaputoDepoisDoDia` |
| Antiguidade das dívidas a fornecedores | Blocos de 24 horas desde o instante do vencimento: antes de passarem as primeiras 24, a dívida ainda é corrente *(lido, não corrido)* | Dias de Maputo: no dia seguinte ao do vencimento já tem 1 dia, e está entre 1 e 30: `ListaDeContasTest.noDiaSeguinteAoVencimentoJaContaUmDiaMesmoSemPassarem24Horas` |
| IVA de uma conta a pagar sem documento | Aceita base e IVA sem tipo, mesmo que não somem | `PEDIDO_INVALIDO`: o IVA exige tipo de aquisição e documento |
| IVA de uma conta a pagar à mão | 44321, 44322 ou 44323, conforme o tipo de aquisição (só lido no código: o 44322) | **[R][C]** 44311, e só o da taxa normal; o resto vai ao gasto. Também `ContasAMaoTest.soOIvaDaTaxaNormalSeSeparaEOResteVaiAoGasto` e `ContasAMaoTest.nadaVaiParaOIvaDedutivel` |
| IVA de cada taxa numa dívida | Uma só taxa por conta, vazia se a recepção as mistura | Base e IVA de cada taxa |
| IVA de uma conta à mão contra a taxa | Não se confere, nem se a taxa existe *(lido, não corrido)* | **[R]** `IVA_NAO_BATE` com mais de 1,00 de diferença em cada taxa: `ContasAMaoTest.oIvaConfereSeComATaxaComUmMeticalDeFolga`. `TAXA_IVA_SEM_VIGENCIA` se não vigora no dia do documento: `ContasAMaoTest.oIvaQueNaoSomaOuNaoDizNadaRecusaSe` |
| Mesmo documento do mesmo fornecedor | Entra as vezes que se quiser; o número guarda-se como vem *(lido, não corrido)* | Uma vez por ano; depois, `DOCUMENTO_DO_FORNECEDOR_REPETIDO`: `ContasAMaoTest.oMesmoDocumentoDoMesmoFornecedorSoEntraUmaVezPorAno`. O número guarda-se em maiúsculas e sem espaços à volta: `ContasAMaoTest.soOIvaDaTaxaNormalSeSeparaEOResteVaiAoGasto` |
| Número do documento do fornecedor sem a data | Aceite: lança-se na emissão *(lido, não corrido)* | `PEDIDO_INVALIDO`, no campo `documento.data`: `ContasAMaoTest.oDocumentoTrazNumeroEData` |
| Contas a debitar numa conta à mão | Qualquer uma que aceite lançamentos *(lido, não corrido)* | `CONTA_DEBITO_INVALIDA` também em 11, 12, 42 e 443: `ContasAMaoTest.haContasQueNaoServemParaUmaDespesa` |
| Conta a pagar sem conta a debitar | `CONTA_CONTABIL_OBRIGATORIA` | `PEDIDO_INVALIDO`, no campo `contaDebito`. Também `ContasAMaoTest.oQueFaltaOuNaoCabeRecusaSe` |
| Factura de um mês fechado | `PERIODO_FECHADO`, pelo mês da data do documento (sem ela, da emissão) *(lido, não corrido)* | **[R][C]** Guarda a sua data e lança-se no dia do registo: `DividasComMesFechadoTest.umaFacturaQueChegaDepoisDoFechoGuardaASuaDataELancaHoje` |
| Recepção num mês fechado | `PERIODO_FECHADO` só se houver dívida para lançar: o rejeitado e o oferecido entram *(lido, não corrido)* | `PERIODO_FECHADO` sempre: `RecepcoesEPeriodosTest.numMesFechadoNaoEntraNadaNemSequerORejeitado` |
| Conta à mão com IVA num mês com o IVA apurado | `PERIODO_IVA_APURADO`, ao registar e ao cancelar *(lido, não corrido)* | Aceite até o mês fechar, porque o IVA vai a 44311: `DividasComIvaApuradoTest.numMesApuradoEPorFecharRegistaSePagaSeECancelaSe` |
| Motivo de cancelar uma conta a pagar | Na conta e nas observações do estorno | Só no cancelamento da conta; o lançamento não tem observações. Também `CancelarContasTest.estornaComADataDeHojeELibertaODocumento` |
| Histórico das partidas de uma dívida ou de um pagamento | Vazio | O do lançamento; num estorno, o do lançamento que se estorna |
| Total de saídas de um caixa aberto | A coluna só se escreve ao fechar: até lá 0,00, embora a lista o mostre somado (só lido no código: a lista) | Somado a cada leitura |
| Documento de um pagamento a fornecedor | `Pagamento` | `PagamentoFornecedor` |
| Permissão do meio ao pagar a um fornecedor | Só o numerário a exige (`caixa:operar`). O cenário corre a recusa em numerário; que os outros meios não a exigem foi só *(lido, não corrido)* | Todos: `caixa:operar` em dinheiro, `financas:banca:escrita` nos outros: `PagamentosTest.semAPermissaoDoMeioNaoSePaga` |
| Desconto maior do que a linha de um pedido | Aceite | `DESCONTO_EXCEDE_A_LINHA` |
| Casas a mais no preço, na quantidade e no desconto | Aceites; também nos limites de um circuito (só lido no código: a quantidade, o desconto e o circuito) | `PEDIDO_INVALIDO`: 2 no dinheiro, 4 nas quantidades. Também `RequisicoesTest.osPedidosInvalidosNaoGastamNumero`, `PedidosTest.osPedidosInvalidosNaoDeixamRasto`, `RecepcoesTest.asRecusasNaoDeixamNada` e `CircuitosTest.osPedidosInvalidosNaoGravamNada` |
| Número de um pedido que falha | Perde-se, tal como o de uma requisição ou de uma cotação: numeram-se à parte do documento. Numa conversão e numa conta a pagar não se perde (só lido no código: a requisição e a cotação) | Não se gasta nenhum. Também `RequisicoesTest.osPedidosInvalidosNaoGastamNumero` e `CotacoesTest.osPedidosInvalidosNaoGastamNumero` |
| Armazéns de uma recepção | Um por linha | Um por recepção; com mais, `PEDIDO_INVALIDO` |
| Códigos das recusas de Compras | Os do gespro | Os da secção 7 de `compras.md` |
| Aprovador desactivado ou sem permissão | Não se verifica *(lido, não corrido)* | `APROVADOR_SEM_PERMISSAO` ao gravar ou activar o circuito, e ao submeter ou enviar: `CircuitosTest.soAprovaQuemEstaActivoETemAPermissao`, `AprovacoesTest.oAprovadorQueDeixouDePoder` e `EstadosDosPedidosTest.umaRejeicaoCancelaOPedido` |
| Tipo de um circuito que já existe | Muda-se ao editar *(lido, não corrido)* | Não muda; mandá-lo dá `PEDIDO_INVALIDO`: `CircuitosTest.osPedidosInvalidosNaoGravamNada` |
| Passar uma requisição para outro ano | Aceite, com o número do ano antigo *(lido, não corrido)* | `PEDIDO_INVALIDO`: `RequisicoesTest.soOCabecalhoDeUmRascunhoSeEdita` |
| Pedido à mão com requisição ou cotação | Aceita ligá-lo, sem passar pela conversão *(lido, não corrido)* | O corpo não as tem: `PEDIDO_INVALIDO`. Só a conversão os liga: `PedidosTest.osPedidosInvalidosNaoDeixamRasto` |
| Taxa de IVA de uma linha com produto | A que vier no pedido *(lido, não corrido)* | A do produto; mandá-la dá `PEDIDO_INVALIDO`: `PedidosTest.osPedidosInvalidosNaoDeixamRasto` |
| Taxa reduzida de 5% num pedido | Recusada, à mão e na conversão *(lido, não corrido)* | Aceite: `RecepcoesTest.linhasComTaxasDiferentesEOCentimo` |
| Produto que não existe numa linha | Aceite: a base não liga a linha ao produto *(lido, não corrido)* | `NAO_ENCONTRADO`: `RequisicoesTest.osPedidosInvalidosNaoGastamNumero`, `CotacoesTest.osPedidosInvalidosNaoGastamNumero` e `PedidosTest.osPedidosInvalidosNaoDeixamRasto` |
| Datas futuras em Compras | Aceites na requisição, no pedido, na recepção, na conta a pagar e no pagamento *(lido, não corrido)* | `PEDIDO_INVALIDO` depois do dia de hoje em Maputo: `RequisicoesTest.osPedidosInvalidosNaoGastamNumero`, `PedidosTest.osPedidosInvalidosNaoDeixamRasto`, `RecepcoesTest.asRecusasNaoDeixamNada`, `ContasAMaoTest.asDatasSaoDeMaputoENenhumaEFutura` e `PagamentosTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto` |
| Recepção anterior ao pedido | Aceite *(lido, não corrido)* | `RECEPCAO_ANTERIOR_AO_PEDIDO`, pelo dia de Maputo: `RecepcoesTest.asRecusasNaoDeixamNada` |
| Folga nas quantidades de uma recepção | 0,0001, no que falta receber e na soma de aceite e rejeitada; com 0,0001 por entregar, o pedido já fica `RECEBIDO_TOTAL` *(lido, não corrido)* | Nenhuma: `QUANTIDADE_EXCEDIDA` e `PEDIDO_INVALIDO`: `RecepcoesTest.asRecusasNaoDeixamNada`. Com 0,0001 por entregar, o pedido fica `RECEBIDO_PARCIAL`: `RecepcoesTest.enquantoFaltarUmDecimoDeMilesimoOPedidoNaoEstaRecebido` |
| Armazém de uma recepção que não mexe em stock | Não se verifica *(lido, não corrido)* | Se vier, tem de existir e estar activo: `RecepcoesTest.asRecusasNaoDeixamNada` |
| Pagamento anterior à emissão da conta | Aceite *(lido, não corrido)* | `PAGAMENTO_ANTERIOR_A_EMISSAO`, pelo dia de Maputo: `PagamentosTest.noDiaDaEmissaoPagaSeAQualquerHora` |
| Pagar a um fornecedor mais do que há no caixa | Aceite: só se exige o caixa aberto *(lido, não corrido)* | `SALDO_DE_CAIXA_INSUFICIENTE`: `PagamentosTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto` |
| Caixa de onde sai o pagamento a um fornecedor | O que quem paga tem aberto *(lido, não corrido)* | O que o pedido indicar, de quem for, mas deste Posto; senão `TERMINAL_DE_OUTRO_POSTO`: `PagamentosTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto` |
| Conta bancária num pagamento em numerário | Ignorada *(lido, não corrido)* | `PEDIDO_INVALIDO`: `PagamentosTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto` |
| Criar duas vezes o mesmo documento de compra | O pedido não tem identificação: uma requisição, cotação, encomenda, conta, recepção ou pagamento grava-se outra vez, se ainda couber; um circuito dá `WORKFLOW_DUPLICADO` e uma conversão `ESTADO_INVALIDO` *(lido, não corrido)* | O Posto manda o `id`: repetir devolve o que está gravado, e com outros dados dá `OPERACAO_JA_REGISTADA`. `CircuitosTest.repetirOPedidoDevolveOQueJaExiste`, `RequisicoesTest.repetirOPedidoDevolveAMesmaRequisicaoSemGastarNumero`, `CotacoesTest.repetirOPedidoDevolveAMesmaCotacaoSemGastarNumero`, `PedidosTest.repetirOPedidoDevolveOMesmoSemGastarNumero`, `ConversaoTest.repetirDevolveOMesmoPedido`, `RecepcoesTest.repetirAMesmaRecepcaoEntraUmaVez`, `ContasAMaoTest.repetirDevolveAMesmaEComOutrosDadosRecusa` e `PagamentosTest.repetirDevolveOMesmoEComOutrosDadosRecusa` |
| Limites dos corpos de Compras | O pedido não limita linhas, prazo de entrega, datas nem valores; um texto obrigatório pode ter só espaços, menos o motivo de cancelar um pedido, de o fechar em falta e de rejeitar *(lido, não corrido)* | 200 linhas, 365 dias, datas de 2000 a 2100, e `VALOR_DEMASIADO_GRANDE`; só espaços é como vazio: `RequisicoesTest.osPedidosInvalidosNaoGastamNumero`, `PedidosTest.osPedidosInvalidosNaoDeixamRasto` e `ContasAMaoTest.asDatasSaoDeMaputoENenhumaEFutura` |
| Observações de uma linha, resposta, decisão ou pagamento | Até 500 numa linha e 1000 nas outras; cada linha da resposta exige o seu prazo *(lido, não corrido)* | Até 2000; o prazo por linha é opcional: `RecepcoesTest.asObservacoesVaoAteDoisMilCaracteres` |
