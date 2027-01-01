# Operações de Compras: corpos, filtros e estados (RASCUNHO)

Permissões e classes em `compras.md`, secção 5. Dinheiro e quantidades em texto (`"1234.50"`), como no resto da API: 2 casas no dinheiro, 4 nas quantidades; a mais dá `PEDIDO_INVALIDO`. `?` é opcional. Instantes em RFC 3339; `dia` é `AAAA-MM-DD`. Toda a linha tem `ordem` na resposta, e é por ela que se refere.

## Estados aceites

Noutro estado: `DOCUMENTO_NOUTRO_ESTADO`, com `estado` nos detalhes. «Não vencida» verifica-se depois do estado, e vencida dá `COTACAO_VENCIDA`. Repetir uma mudança já feita também o dá: o Posto relê o documento.

| Operação | De | Para |
| --- | --- | --- |
| Requisição: editar | RASCUNHO | igual |
| submeter | RASCUNHO | EM_APROVACAO, ou APROVADA sem circuito activo |
| decidir | EM_APROVACAO (senão `APROVACAO_ENCERRADA`) | igual, APROVADA ou REJEITADA |
| cancelar | RASCUNHO, EM_APROVACAO (G-13), APROVADA | CANCELADA |
| converter | APROVADA, com cotação ADJUDICADA | CONVERTIDA |
| Cotação: enviar | RASCUNHO, com convidados (senão `COTACAO_SEM_FORNECEDORES`), não vencida | ENVIADA |
| responder | ENVIADA, RESPONDIDA, não vencida | RESPONDIDA |
| adjudicar | RESPONDIDA, não vencida | ADJUDICADA |
| cancelar | RASCUNHO, ENVIADA, RESPONDIDA, mesmo vencida | CANCELADA |
| Pedido: editar | RASCUNHO | igual |
| enviar | RASCUNHO | ENVIADO |
| decidir | ENVIADO com aprovações por decidir (senão `APROVACAO_ENCERRADA`) | igual, CONFIRMADO ou CANCELADO |
| confirmar | ENVIADO sem aprovações por decidir (senão `PEDIDO_EM_APROVACAO`) | CONFIRMADO |
| pôr em trânsito | CONFIRMADO | EM_TRANSITO |
| receber | EM_TRANSITO, RECEBIDO_PARCIAL | RECEBIDO_TOTAL se todas as linhas estiverem completas; senão RECEBIDO_PARCIAL se já se aceitou algo; senão igual |
| cancelar | RASCUNHO, ENVIADO, CONFIRMADO | CANCELADO. A requisição fica CONVERTIDA (G-12) |
| fechar em falta | RECEBIDO_PARCIAL | FECHADO_EM_FALTA |
| Conta a pagar: pagar | em falta > 0 e não cancelada (senão `CONTA_A_PAGAR_TERMINADA`) | calcula-se |
| cancelar | sem origem, sem pagamentos, não cancelada | cancelada |

Situação de uma conta na resposta, por esta ordem: `CANCELADA`, `PAGA` (em falta 0), `VENCIDA`, `PARCIALMENTE_PAGA`, `ABERTA`.

## Corpos

| Operação | Corpo |
| --- | --- |
| Circuito (criar e alterar) | `id` (só ao criar), `tipo` (`REQUISICAO_COMPRA`, `PEDIDO_COMPRA`; não muda), `nome` 1–100, `activo`, `niveis` ≥ 1: `nivel` ≥ 1 sem repetir, `nome`, `minimo`, `maximo` > `minimo`, `quorum`, `aprovadores` ≥ 1 sem repetir. Alterar substitui todos os níveis e não mexe no que já corre. Criar outra vez com o mesmo `id`: se o circuito gravado for igual, devolve-o; se não, mesmo por ter sido alterado entretanto, `OPERACAO_JA_REGISTADA` |
| Circuito: activação | `activo` |
| Requisição | `id`, `data`, `departamento` 1–100, `prioridade?` (MEDIA), `justificacao` 10–2000, `entregaDesejada?` dia, `observacoes?` ≤ 2000, `linhas` 1–200: `produto?`, `descricao` 1–500, `unidadeMedida` 1–30, `quantidade` > 0, `precoEstimado` ≥ 0, `observacoes?` |
| Requisição: editar | o cabeçalho, sem `id` nem linhas; `data` no mesmo ano |
| Cotação | `id`, `requisicao?` (em qualquer estado, como no gespro, que não o verifica; por isso não se tranca. A inexistente dá `NAO_ENCONTRADO`, e a conversão é que a exige APROVADA), `validaAte` dia ≥ hoje, `observacoes?`, `fornecedores` (pode vir vazia; sem repetir; activos), `linhas` 1–200: `produto?`, `descricao`, `unidadeMedida`, `quantidade`, `especificacoes?`. Não há como convidar depois |
| Cotação: responder | `prazoEntregaDias` ≥ 1, `condicoesPagamento?` ≤ 200, `observacoes?`, `linhas` ≥ 1: `ordem` sem repetir, `precoUnitario` > 0, `prazoEntregaDias?` (o da resposta), `marca?`, `observacoes?`. Substitui a resposta inteira |
| Cotação: adjudicar | `fornecedor`. O gespro aceita observações e deita-as fora: aqui nem entram |
| Pedido | `id`, `fornecedor` activo, `data`, `condicoesPagamento` 1–200, `prazoEntregaDias` ≥ 1, `entregaPrevista` dia, `enderecoEntrega` 1–500, `observacoes?`, `linhas` 1–200: `produto?`, `descricao`, `unidadeMedida`, `quantidade` > 0, `precoUnitario` > 0, `desconto?` ≥ 0 (valor da linha), `taxaIva?` (obrigatória sem produto, recusada com ele), `observacoes?` |
| Pedido: converter | `id`, `requisicao`, `cotacao`. Data de hoje; condições e prazo da resposta, ou «30 dias» e 30; entrega prevista hoje mais o prazo; endereço «A definir» |
| Pedido: editar | `condicoesPagamento`, `prazoEntregaDias`, `entregaPrevista`, `enderecoEntrega`, `observacoes?` |
| Decisão (requisição e pedido) | `nivel`, `aprovada`, `observacoes?` (obrigatórias ao rejeitar). Um `nivel` que não seja o corrente: `APROVACAO_ENCERRADA` |
| Recepção | `id`, `data`, `armazem?`, `guia?` ≤ 100, `observacoes?`, `linhas` 1–200: `pedidoLinha`, `recebida` > 0, `aceite`, `rejeitada`, `motivoRejeicao?`, `observacoes?`. A mesma linha do pedido pode repetir-se. Falta o armazém quando é preciso: `PEDIDO_INVALIDO` |
| Conta à mão | `id`, `fornecedor` (pode estar inactivo), `descricao` 1–500, `valor` > 0, `contaDebito`, `emitidaEm`, `venceEm`, `observacoes?`, `documento?`: `numero` 1–100, `data`; `iva?`: `tipoAquisicao`, `base`, `foraDaTaxa?` (0), `taxa`, `valor`. `iva` exige `documento` |
| Pagamento | `id`, `valor` > 0, `pagoEm`, `meio` (`DINHEIRO`, `TRANSFERENCIA`, `CHEQUE`, `MPESA`, `EMOLA`), `contaBancaria?`, `sessaoCaixa?`, `referencia?` ≤ 200, `observacoes?` |
| Cancelar, fechar em falta | `motivo` 1–500 |

## Filtros e respostas

Além de `pesquisa` e `pagina`: requisições `estado`, `prioridade`; cotações `estado` (com `VENCIDA`, calculada), `requisicao`; pedidos `estado`, `fornecedor`; contas `situacao`, `fornecedor`, `venceDesde`, `venceAte`. Da mais recente para a mais antiga; as contas, da que vence primeiro para a que vence depois. 
Cada página traz `indicadores`, sobre todos os documentos e não só os filtrados, como no gespro:

| Lista | `indicadores` |
| --- | --- |
| requisições | `total`, `pendentes` (EM_APROVACAO), `aprovadas` (APROVADA), `valor` (Σ do valor estimado de todas, em qualquer estado) |
| cotações | `total`, `emAberto` (ENVIADA não vencida), `comResposta` (RESPONDIDA não vencida), `adjudicadas` |
| pedidos | `total`, `emAndamento` (ENVIADO, CONFIRMADO, EM_TRANSITO, RECEBIDO_PARCIAL), `recebidos` (RECEBIDO_TOTAL), `valor` (Σ do total de todos, em qualquer estado) |
| contas | `total`, `emDivida` (Σ em falta das não canceladas), `vencidas`, `liquidadas` (PAGA) |


Cada `GET …/{id}`, e cada criação ou mudança, devolve o documento inteiro:
- **circuito:** `id`, `tipo`, `nome`, `activo`, níveis por ordem, com os aprovadores (`id`, `nome`, `podeAprovar`). A lista traz os mesmos campos, sem páginas: são poucos;
- **requisição:** cabeçalho, linhas, níveis (com `corrente`, aprovadores e decisões), e o pedido em que deu;
- **cotação:** cabeçalho, linhas, convidados com a resposta, vencedor, `vencida`;
- **pedido:** cabeçalho, totais, linhas com `recebida` (soma do aceite) e `emFalta`, níveis, recepções (com `comDivergencia`, e a conta: id, número, valor, em falta, vencimento), requisição e cotação;
- **conta:** cabeçalho, documento e IVA, origem, `pago`, `emFalta`, `situacao`, pagamentos, cancelamento;
- **pagamento:** o pagamento, a conta como ficou e `abrirGaveta?`.

`GET /compras/aprovadores`: lista de `id` e `nome`, por nome, sem páginas.

`GET /contas-a-pagar/antiguidade`: por fornecedor, `corrente`, `de1a30`, `de31a60`, `de61a90`, `mais90` e `total`, em dias civis de Maputo depois do vencimento. Só contas em falta.

**Exportar:** sem operação própria. `fase-2/exportacao` (ainda por integrar em c103b99) traz a exportação geral, em que cada dono publica as suas tabelas por `contratos.DadosExportaveis` e passa em Leitura. Compras e o Núcleo juntam lá as vinte tabelas. Confirmar quando essa pista entrar.
