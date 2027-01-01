# Contratos de Compras (RASCUNHO)

Para o coordenador fechar **ao mesmo tempo** que os da fase 3 (`fase-3-piloto/plano.md`, 2.3), antes de qualquer pista. Base: c103b99. Regras e provas: `../regras/compras.md` (C-n, G-n, N-n).
Corpos, filtros e estados aceites por operação: `operacoes.md`. Tabelas: `nucleo-dividas.sql`, `inventario-recepcao.sql`, `compras.sql`, por esta ordem. Aplicam-se por cima de V1 a V23 no PostgreSQL 18, e aplicaram-se outra vez depois da última mudança. As barreiras recusaram 16 casos na versão anterior: **repetem-se** nos testes das migrações. Os ficheiros não têm número: a V24 pode ser da fase 3.

O que está marcado **[novo]** saiu da revisão e não estava nas nove recomendações aceites: segue **por recomendação nossa**, ainda sem resposta do utilizador (secção 9).

## 1. Donos

| Dono | Tabelas |
| --- | --- |
| Núcleo, pacote `nucleo.dividas` | `conta_pagar`, `conta_pagar_iva`, `conta_pagar_cancelamento`, `conta_pagar_documento`, `pagamento_fornecedor` |
| Compras, pacote `compras` | `circuito_*`, `aprovacao_*`, `requisicao_compra*`, `cotacao_compra*`, `pedido_compra*`, `recepcao_compra*` |
| Inventário | nenhuma nova; três CHECK de `movimento_stock` |

`DonosDasTabelasTest` recebe as vinte e uma. As dívidas e os pagamentos funcionam sem o módulo Compras, também com ele em Leitura: paga-se o que se deve, e nada novo se recebe.

**O que não se guarda, porque se calcula:** situação da conta a pagar, pago e em falta; cotação vencida; nível de aprovação corrente; quantidade já recebida de cada linha; recepção com divergência (há alguma rejeitada). Os estados `PENDENTE` da requisição, `PARCIAL` da recepção e os do pagamento não existem: no gespro ninguém os escreve.

## 2. Interfaces entre módulos

```java
package mz.gestpro.nucleo;

/** Dívidas a fornecedores que nascem noutro módulo. Implementa-a nucleo.dividas. */
public interface ContasAPagar {
    enum Origem { RECEBIMENTO_COMPRA }   // grava-se «RecebimentoCompra»

    /**
     * @param data   a da recepção: dá o ano da série, o mês do lançamento e a emissão
     * @param linhas uma por taxa, sem repetir, a 2 casas. A soma é o valor da dívida, maior do que zero
     */
    record Divida(Origem origem, UUID origemId, UUID fornecedor, Instant data, List<PorTaxa> linhas, String descricao) {}

    record PorTaxa(BigDecimal taxa, BigDecimal base, BigDecimal iva) {}

    record Reconhecida(UUID conta, String numero) {}

    /**
     * Numera, grava e lança D 211 base, D 44311 IVA, C 421 total, sem as partidas a zero. Vence «dias de pagamento» do
     * fornecedor depois de {@code data}. Exige a transacção de quem chama, que já tomou o período com {@link Lancamentos#exigirPeriodoAberto}
     * e todas as trancas de stock: aqui só se tomam a série e o diário. Chama-se no máximo uma vez por transacção.
     */
    Reconhecida reconhecer(Divida divida, UUID autor);

    /** Só leitura, pelas origens pedidas. As recepções que não geraram dívida faltam no resultado. */
    Map<UUID, Resumo> daOrigem(Origem origem, Set<UUID> ids);

    record Resumo(UUID conta, String numero, BigDecimal valor, BigDecimal emFalta, Instant vencimento) {}
}

/** O que quem compra precisa de saber de um fornecedor. */
public interface Fornecedores {
    record Fornecedor(UUID id, String codigo, String nome, String nuit, int diasPagamento, boolean activo) {}

    /** Recusa com NAO_ENCONTRADO. Traz também os inactivos: receber e pagar a um inactivo é permitido, encomendar não. */
    Map<UUID, Fornecedor> obter(Set<UUID> ids);
}
```

- `TaxasDeIva` ganha `BigDecimal vigente(String categoria, Instant data)`: a conversão de uma linha sem produto usa a NORMAL do dia. Nula se não houver. Toma `nucleo:taxas` partilhada, como `exigirVigentes`. Hoje só há `exigirVigentes` (`TaxasDeIva.java`).
- `Lancamentos.exigirPeriodoAberto(Instant data, boolean fiscal)` e `aceitaLancamento` são da fase 3 (`periodos.md`). Aqui `fiscal` é **sempre falso**: nada lança em 4432x.

```java
package mz.gestpro.inventario;
public interface Stock {
    /** @param custoUnitario líquido de desconto e sem IVA, a 6 casas: (quantidade × preço − desconto) ÷ quantidade da linha do pedido, meio para cima */
    record Recebida(UUID produto, BigDecimal quantidade, BigDecimal custoUnitario) {}

    /**
     * Só linhas com quantidade > 0. Um movimento ENTRADA por linha, pela ordem recebida, documento RecebimentoCompra. Ignora os produtos que não controlam stock.
     * Recusa com ARMAZEM_INACTIVO ou NAO_ENCONTRADO. Tranca os produtos (FOR SHARE) e os saldos todos de uma vez.
     * Quem chama já tem nucleo:taxas, partilhada: {@code Produtos.trancar} toma-a, e aqui já seria fora de ordem.
     */
    void entrarDaRecepcao(UUID recepcao, UUID armazem, List<Recebida> linhas, UUID autor);
}
```

O armazém é obrigatório se alguma linha aceite controlar stock, e por isso Compras tem de o saber antes: usa `Produtos.trancar` e decide por `controlaStock`. Se vier sem ser preciso, grava-se tal como veio, para o mesmo pedido repetido ser igual ao gravado. Venha ou não a ser preciso, verifica-se sempre com `Armazens.exigirActivo`, **depois** de ver se o pedido é repetido: inexistente dá `NAO_ENCONTRADO`, não um erro da chave estrangeira, e uma repetição não falha por o armazém se ter desactivado entretanto.

`StockNaBase.Razao` e o enum `documentoTipo` de `api-v1.yaml` recebem `RecebimentoCompra`, senão a consulta de movimentos falha.

```java
package mz.gestpro.contratos;
/** Implementa a Identidade. Hoje ninguém fora dela sabe o nome de um utilizador. */
public interface Pessoas {
    record Pessoa(UUID id, String nome) {}
    Map<UUID, String> nomes(Set<UUID> ids);
    /** Activos cujo papel tem esta permissão, por nome. */
    List<Pessoa> activasCom(String permissao);
}
```

Compras implementa `contratos.UsoDoModulo` (há alguma linha em `circuito_aprovacao`, `requisicao_compra`, `cotacao_compra` ou `pedido_compra`). Nenhum módulo vendido tem secção de diagnóstico: também não a tem. Implementa também `contratos.DadosExportaveis`, que já existe.

**Custo das vendas, mais tarde:** o Inventário definirá uma interface que Compras implementa: por produto, `Σ aceite` e `Σ aceite × líquido ÷ quantidade` das recepções com `data` no período, arredondado depois da soma. `recepcao_compra.data` (a da mercadoria) e `registada_em` (quando o stock entrou) ficam já separadas, e o custo fica no movimento. Nada mais é preciso agora.

## 3. Séries

Acrescentar a `Series.Tipo`: `REQUISICAO_COMPRA("REQ")`, `COTACAO_RFQ("RFQ")`, `PEDIDO_COMPRA("PC")`, `CONTA_PAGAR("CP")`, `PAGAMENTO("PAG")`. São os nomes e prefixos do gespro. A recepção não tem número.

O `enum` passa a dizer duas coisas de cada tipo, e deixa de haver a lista `RegistoDeSeries.SEM_CADEIA`:

| | Com cadeia de hashes | Datas crescentes | Pode nascer no ano anterior |
| --- | --- | --- | --- |
| `FATURA`, `FATURA_RECIBO`, `NOTA_CREDITO`, `NOTA_DEBITO` | sim | sim | não |
| `VENDA`, `SESSAO_CAIXA`, `CONTAGEM_STOCK` | não | sim | não |
| os cinco de Compras | não | **não** | **sim** [novo] |

- **Datas:** a factura de um fornecedor chega com data anterior à última registada. Nos cinco, `numerar` não recusa `DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE` e grava em `ultima_data` **a maior** das duas datas: o trigger `so_avancar_serie` (V17) recusa que ela recue, e a recepção inteira desfazia-se. A data mínima posta por `ENCERRAR` também não os recusa.
- **Ano anterior:** hoje uma série só nasce no ano corrente ou no seguinte (`SeriesNaBase.numerar`). Uma factura de Dezembro registada em Janeiro, numa loja que não tinha registado nenhuma nesse ano, dava `SERIE_NAO_ENCONTRADA`.
- Entram no Registo externo e em `ENCERRAR` como todas, só com o número.
- **Prefixo de um tipo que ainda não tem série:** `criarSeFaltar` só herda o sufixo de uma série aberta **do mesmo tipo**. Um tipo novo, numa base que já encerrou séries, nascia com o prefixo simples, contra `servidor.md` («nenhum prefixo simples nasce depois de se encerrar»), e podia repetir um número: emite-se `PC/2027/000001`; o computador morre; num novo repõe-se, com um programa de antes desta fase, uma cópia também de antes; encerra-se, e só os tipos antigos ganham sufixo; actualiza-se, e sai outro `PC/2027/000001`. Sem série aberta do mesmo tipo, herda-se o sufixo de qualquer série aberta que o tenha (são todos iguais, da última decisão).
- **Nenhum tipo da fase 2 cai neste caso.** `ENCERRAR` abre uma série por cada `Tipo.values()` (`DecisaoDasSeries.encerrar`), por isso só fica de fora um tipo que o programa que encerra não conheça. Os sete de hoje já existiam todos em cbbfd87, antepassado de 7100020, o commit que trouxe o Registo externo e `ENCERRAR`; 7100020 e c103b99 (ponta da integração da fase 2) têm os mesmos sete. `main` tem os mesmos sete desde cb4db7a; o da fase 1 só conhecia `FATURA`, mas não sabia encerrar. As facturas de contingência não têm série. O caso nasce com o primeiro tipo que uma fase posterior acrescente, seja ela qual for: a correcção tem de entrar com esse tipo ou antes.
- **O teste que o mostra vermelho antes da correcção** (`umTipoNovoDepoisDeEncerrarNaoNasceComOPrefixoSimples`, ao lado de `MigracaoDoRegistoTest`, sobre `CenarioDeReposicao`):
  0. preparar uma licença de prova com `COMPRAS` (a do `Emissor` dos testes não o traz) e um fornecedor; sem isto o pedido é recusado antes de chegar à série, e o vermelho seria pela razão errada;
  1. emitir uma factura e um pedido: `FAT/2027/000001` e `PC/2027/000001`. Este último já está nas mãos do fornecedor;
  2. parar; pôr a base como a deixaria um programa de antes desta fase (desfazer a migração, como `voltarAV16`: largar primeiro as tabelas com chave para `serie_documento`, e depois apagar as séries dos cinco tipos novos com `SET LOCAL session_replication_role = replica`, como `MigracaoDaContingenciaTest`, porque o trigger das séries recusa o `DELETE`) e apagar o registo: é o computador novo com a cópia antiga;
  3. encerrar **como o programa antigo**, que só conhece sete tipos. O teste não tem esse programa: arranca-se o de hoje, decide-se `ENCERRAR`, pára-se, e apagam-se outra vez, da mesma maneira, as séries dos cinco tipos novos, **da base e do registo**: se `PC-XXXX` ficasse só no registo dava `SERIES_POR_CONFIRMAR`, outra vez vermelho pela razão errada. Confirmar antes de seguir que `FAT-XXXX/2027` está aberta e que não há nenhuma série `PEDIDO_COMPRA`, senão o teste não prova nada;
  4. arrancar (a migração já foi aplicada no arranque do passo 3) e criar um pedido de 2027.
  - Vermelho hoje: sai `PC/2027/000001`, o mesmo número do passo 1. Verde depois: `PC-XXXX/2027/000001`, com o `XXXX` da factura do passo 3.
  - Contraprova, verde antes e depois: numa base que nunca encerrou, o primeiro pedido é `PC/2027/000001`.
  - Ainda não foi corrido: precisa dos tipos novos no `enum`, que é código do produto.
- **Outro teste obrigatório na série do coordenador:** uma cópia de antes desta migração, reposta ao lado de um registo que já tem `CP/2027`. A base não conhece a série; o número não pode voltar a sair.

Anos: `REQ` e `PC` pela data do documento; `RFQ` e um `PC` convertido, por hoje; `CP` pela emissão ou recepção; `PAG` pela data do pagamento. Tudo na mesma transacção do documento: nenhum número se perde (no gespro perdem-se, C-63).

## 4. Trancas

Encaixa em `servidor.md`, «Ordem das trancas em toda a aplicação», com as duas trancas da fase 3 no fim do nível 2. Texto a acrescentar a cada nível:

1. `circuito:`, `requisicao:`, `cotacao:`, `pedido:`, `recepcao:`, `conta-pagar:`, `pagamento:` com o `id` do Posto (nenhuma operação usa mais de uma);
2. as linhas de `circuito_aprovacao` (`FOR SHARE` ao submeter e enviar, `FOR NO KEY UPDATE` ao mudar), `requisicao_compra`, `cotacao_compra`, `pedido_compra`, `fornecedor` (`FOR NO KEY UPDATE`, só ao registar uma conta com número de documento), `conta_pagar`; depois `nucleo:taxas`; **por fim `periodos:passados`, se a data é de um mês que já passou, e `periodo:AAAA-MM`, ambas partilhadas**;
3. a sessão de caixa, com `exigirAbertaComSaldo`;
4. produtos `FOR SHARE`, saldos;
5. uma só de `REQUISICAO_COMPRA`, `COTACAO_RFQ`, `PEDIDO_COMPRA`, `CONTA_PAGAR`, `PAGAMENTO`;
6. um só diário: `CP`, `CX` ou `BN`. A lista passa a `VD`, `CP`, `CX`, `BN`; `OP` é do fecho.

| Operação | 1 | 2 | 3 | 4 | 5 | 6 |
| --- | --- | --- | --- | --- | --- | --- |
| Receber | `recepcao:` | pedido, `nucleo:taxas`, `periodos:passados`*, `periodo:` da recepção | | produtos, saldos | CP | `CP` |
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

Receber toma `nucleo:taxas` embora não leia taxas, porque `Produtos.trancar` a toma (`ProdutosNaBase.java:74`).

Porque não há impasse: ninguém no Núcleo, Faturação ou POS tranca uma linha de Compras ou de dívidas; quem fecha o mês toma só `periodos:passados`, `periodo:` e o diário `OP`. O estado do documento, o que já se recebeu e o que já se pagou lêem-se em instruções **posteriores** à tranca da linha.

**Fechado com o contrato dos períodos:**

1. `periodo:` toma-se antes dos produtos e saldos, não só antes das séries. O gespro faz pedido → série → período → diário; aqui o período vem antes da série, para ninguém esperar pelo fecho com uma série presa.
2. Receber toma sempre o período da data da recepção, mesmo sem dívida (linhas a custo zero ou só rejeitadas), senão o custo das vendas de um mês fechado mudava depois. É uma diferença: o gespro só o verifica ao lançar.
3. Nada aqui é `fiscal`: um mês com o IVA apurado e por fechar ainda aceita recepções, contas e pagamentos.
4. **[novo]** O IVA de uma conta à mão vai a 44311, e não a 4432x como no gespro, até o contabilista responder sobre o pro rata. Diferença declarada, com teste. Com saldo em 4432x o mês recusava-se, cancelar a conta não o resolvia (o estorno leva a data de hoje), e todos os meses seguintes ficavam por apurar.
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
| `POST /contas-a-pagar` | `compras:conta-pagar:criar` | EMISSAO |
| `POST /contas-a-pagar/{id}/cancelamento` `{motivo}` | `compras:conta-pagar:cancelar` | ESCRITA |
| `POST /contas-a-pagar/{id}/pagamentos` | `compras:pagamento:registar`, mais a do meio | EMISSAO |

- A permissão do meio é a que a Faturação já usa: `caixa:operar` em numerário, `financas:banca:escrita` nos outros. O gespro não pede a segunda, mas os três papéis que pagam (ADMIN, GESTOR, FINANCEIRO) já a têm na V4: nenhum perde nada. `Meio` e `Meios` são da Faturação, e o Núcleo não os pode usar: `nucleo.dividas` tem os seus cinco meios, sobre `ContasBancarias` e `ObjectProvider<Gaveta>`; sem Caixa, o numerário dá `SESSAO_CAIXA_FECHADA`.
- Quem recebe cria a dívida sem ter permissão de contas a pagar, como no gespro: é consequência da recepção, não uma escolha de quem recebe.
- Criar e receber devolvem os valores calculados no servidor. O Posto nunca manda subtotais, totais, taxa de uma linha com produto, nem o valor da dívida.
- O pagamento em numerário traz `abrirGaveta`, com a regra de `Gaveta.impulso`.
- `AuditoriaDasOperacoesTest`: levam Auditoria os circuitos, a edição de requisição e de pedido, e todos os cancelamentos e fechos em falta. As decisões, recepções e pagamentos já dizem quem os fez.

## 6. Regras que os contratos fixam

- **Datas:** nenhuma pode ser futura, por dia de Maputo (`PEDIDO_INVALIDO`): requisição, cotação, pedido, recepção, emissão, documento do fornecedor e pagamento. As previsões (validade, entrega, vencimento) podem.
- **Recepção:** `aceite + rejeitada = recebida`, sem tolerância. Por linha do pedido, `Σ recebida deste pedido de entrada + já aceite ≤ pedida`: o rejeitado não conta para as seguintes. Data não anterior à do pedido.
- **IVA por taxa:** cada dívida com IVA conhecido grava em `conta_pagar_iva` uma linha por taxa, com base e IVA. Numa recepção a soma das linhas é a base e o IVA da dívida: cada linha arredonda-se em separado, e o cêntimo que sobre fica na de maior base (o da base) e na de maior IVA (o do IVA). Uma linha a zero não se grava; se o acerto deixasse uma linha negativa, passa à seguinte que o suporte. É informação: não muda o lançamento, e permite mais tarde deduzir sem adivinhar.
- **Valor da dívida:** telescópico, sobre o pedido inteiro: acumulado depois menos acumulado antes, base e IVA arredondados em separado, meio para cima. Sem dívida, sem número e sem lançamento se der 0,00; o cêntimo que faltar sai na recepção seguinte.
- **Total do pedido:** arredonda base e IVA juntos, como no gespro. Por isso pode diferir um cêntimo da soma das dívidas (0,5 × 0,07 a 16%: pedido 0,04, dívida 0,05). O que se deve é a soma das dívidas.
- **Conversão:** linhas, quantidades e preços da cotação vencedora, sem desconto; recusa `COTACAO_INCOMPLETA` se faltar o preço de alguma. Taxa: a do produto no dia; sem produto, a NORMAL; sem nenhuma, `TAXA_IVA_SEM_VIGENCIA`. Uma cotação e uma requisição convertem-se uma só vez.
- **Aprovação:** ao submeter ou enviar com um circuito activo grava-se a fotografia de **todos** os níveis cuja banda inclui o valor (limites incluídos); nenhum: o mais alto. Nível corrente: o primeiro, por ordem, sem quórum. Só nesse se decide, uma vez cada pessoa. Uma rejeição acaba com o documento. Sem circuito activo, a requisição fica APROVADA e o pedido confirma-se à mão. Cada aprovador verifica-se (activo, com `compras:aprovacao:decidir`) ao gravar o circuito e outra vez ao submeter ou enviar: `APROVADOR_SEM_PERMISSAO`, com os nomes nos detalhes. Se deixar de o poder ser depois disso e o quórum ficar impossível, cancela-se o documento, que em EM_APROVACAO e em ENVIADO se pode cancelar.
- **Pedido com circuito:** em ENVIADO com aprovações por decidir, `confirmacao` recusa com `PEDIDO_EM_APROVACAO`. O último quórum põe-no CONFIRMADO; a rejeição, CANCELADO, com o motivo.
- **Conta à mão:** a data do documento guarda-se sempre. O lançamento leva essa data (ou a da emissão, sem documento); se esse mês já não aceitar, leva a do registo, e a resposta di-lo em `lancadaEm`. **[novo]** O gespro recusa, e uma factura que chegasse depois do fecho só entrava com data falsa. Com bloco `iva`: uma linha por taxa (`taxa`, `base`, `iva`), sem repetir; a soma de tudo é o valor, e `|IVA − base × taxa| ≤ 1,00` em cada uma, senão `IVA_NAO_BATE`. As taxas têm de estar em vigor no dia do documento. **[novo]** o gespro não confere o IVA com a taxa; o metical de folga é para o IVA arredondado linha a linha. Só o IVA à taxa da categoria NORMAL se separa: D conta (valor − esse IVA), D 44311 esse IVA, C 421 total. O das outras taxas vai ao gasto. Sem IVA à taxa NORMAL, ou sem o bloco: D conta total, C 421, com `base` e `iva` vazios na conta (as linhas guardam-se na mesma). Uma factura de 1000 a 16% e 1000 a 5% dá D conta 2050, D 44311 160, C 421 2210, e guarda as duas linhas. O mesmo número de documento do mesmo fornecedor, no mesmo ano, só entra uma vez enquanto a conta não for cancelada: lê-se com o fornecedor trancado.
- **Cancelar conta:** estorno com a data de hoje, no diário `CP`. Nem de recepção, nem com pagamentos.
- **Pagar:** D 421, C conta do meio; origem `PAGAMENTO`, documento `PagamentoFornecedor`. Não mais do que falta, sem tolerância. Data não anterior à emissão.
- **Vencimento:** data + dias de pagamento do fornecedor. Vencida é estar em falta com o dia de Maputo do vencimento já passado, mesmo paga em parte.

## 7. Erros

Já existem e servem: `NAO_ENCONTRADO`, `PEDIDO_INVALIDO`, `SEM_PERMISSAO`, `OPERACAO_JA_REGISTADA`, `TAXA_IVA_SEM_VIGENCIA`, `DESCONTO_EXCEDE_A_LINHA`, `VENCIMENTO_ANTERIOR_A_EMISSAO`, `VALOR_DEMASIADO_GRANDE`, `SERIE_NAO_ENCONTRADA`, `SERIES_POR_CONFIRMAR`, `REGISTO_DE_SERIES_INDISPONIVEL`, `ARMAZEM_INACTIVO`, `PAGAMENTO_EXCEDE_SALDO`, `PAGAMENTO_ANTERIOR_A_EMISSAO`, `MEIO_PAGAMENTO_SEM_PERMISSAO`, `CONTA_BANCARIA_INVALIDA`, `SESSAO_CAIXA_FECHADA`, `TERMINAL_DE_OUTRO_POSTO`, `SALDO_DE_CAIXA_INSUFICIENTE`. Da fase 3: `PERIODO_FECHADO`.

| Novo | HTTP | Mensagem | No gespro |
| --- | --- | --- | --- |
| `DOCUMENTO_NOUTRO_ESTADO` | 409 | O documento já não está no estado que esta operação exige. | `TRANSICAO_INVALIDA`, `ESTADO_INVALIDO` |
| `CIRCUITO_EM_USO` | 409 | Já existe um circuito com esse nome. | `WORKFLOW_DUPLICADO` |
| `CIRCUITO_ACTIVO_REPETIDO` | 409 | Já há um circuito activo para este tipo de documento. | `WORKFLOW_ACTIVO_DUPLICADO` |
| `APROVADOR_SEM_PERMISSAO` | 422 | Um dos aprovadores está desactivado ou não pode aprovar compras. | — |
| `APROVACAO_ENCERRADA` | 409 | Este documento já não espera a sua decisão. | `APROVACAO_ENCERRADA`, `NAO_ENCONTRADO` |
| `PEDIDO_EM_APROVACAO` | 409 | O pedido ainda espera aprovação. | — |
| `FORNECEDOR_INACTIVO` | 409 | O fornecedor está desactivado. | — |
| `COTACAO_SEM_FORNECEDORES` | 409 | Convide pelo menos um fornecedor. | igual |
| `FORNECEDOR_NAO_CONVIDADO` | 422 | Este fornecedor não foi convidado para a cotação. | igual |
| `COTACAO_VENCIDA` | 409 | A validade da cotação já passou. | — |
| `VENCEDOR_SEM_RESPOSTA` | 409 | Este fornecedor ainda não respondeu. | igual |
| `COTACAO_DE_OUTRA_REQUISICAO` | 409 | A cotação pertence a outra requisição. | igual |
| `COTACAO_INCOMPLETA` | 409 | O vencedor não deu preço a todas as linhas. | — |
| `COTACAO_JA_CONVERTIDA` | 409 | Esta cotação já deu um pedido. | — |
| `QUANTIDADE_EXCEDIDA` | 409 | Recebe-se mais do que falta entregar. | igual |
| `RECEPCAO_ANTERIOR_AO_PEDIDO` | 422 | A mercadoria não pode ter chegado antes do pedido. | — |
| `CONTA_DEBITO_INVALIDA` | 422 | Esta conta não serve para registar uma despesa. | `CONTA_CONTABIL_OBRIGATORIA` |
| `IVA_NAO_BATE` | 422 | A base, a taxa e o IVA não batem com o valor. | `PARTIDAS_DESEQUILIBRADAS` |
| `DOCUMENTO_DO_FORNECEDOR_REPETIDO` | 409 | Esta factura do fornecedor já foi registada. | — |
| `CONTA_DE_RECEPCAO` | 409 | Esta dívida nasceu de uma recepção e não se cancela. | `CONTA_PAGAR_DE_RECEPCAO` |
| `CONTA_COM_PAGAMENTOS` | 409 | A conta já tem pagamentos. | igual |
| `CONTA_A_PAGAR_TERMINADA` | 409 | Esta conta já foi paga ou cancelada. | `ESTADO_INVALIDO` |

Motivo em falta, itens repetidos, casas a mais e quantidades que não somam são `PEDIDO_INVALIDO`. `CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO` não existe: o pedido nem entra no corpo.

## 8. Se alguma decisão mudar

As nove recomendações estão aceites (2027-01-01). O que mudava se uma voltasse atrás:

| # | Decisão | O que muda |
| --- | --- | --- |
| 1 | Corrigir G-1, G-2, G-3 | G-1: a conversão lê as linhas da requisição. G-2: `reconhecer` recebe o vencimento. G-3: sai `PEDIDO_EM_APROVACAO` e a fotografia do pedido. Tabelas iguais |
| 2 | Não registar já a factura sobre uma recepção | Uma operação `POST /contas-a-pagar/{id}/documento`, um lançamento C 44311 / D 4432x, e quem escreva `conta_pagar_documento`. A tabela já lá está, e a base de cada taxa lê-se em `conta_pagar_iva`. Só depois da resposta sobre o pro rata |
| 3 | Sem devolução nem correcção de recepção | Tabela de devolução e saída de stock com a mesma origem. `recepcao_compra` não muda |
| 4 | Sem anulação de pagamento | Tabela `pagamento_fornecedor_anulacao`, e a soma do pago passa a saltá-los, também no trigger |
| 5 | Aprovar a própria requisição | Uma recusa em `decisao` |
| 6 | Um armazém por recepção; linhas sem produto sem stock | `armazem` passa para a linha; `Stock` recebe-o por linha e tranca saldos de vários |
| 7 | Sem contactos, documentos e avaliações | Tabelas do Núcleo à parte |
| 8 | Sessão indicada pelo Posto, recusa sem saldo | Nada a mudar na base |
| 9 | 211 cresce sem custo das vendas: **por confirmar pelo contabilista** | Só lançamentos futuros; os de um mês fechado não se corrigem |

## 9. O que a revisão trouxe: por recomendação nossa

Nenhuma destas tem resposta do utilizador. Os contratos seguem com a recomendação, e o coordenador leva-as. A 10 e a 13, como a 9 da secção 8, são de contabilidade: **por confirmar pelo contabilista**. A 6 ficou aceite com as nove; o que falta dela (a conta das linhas sem stock) é a 10.

| # | Pergunta | Recomendação, já escrita aqui | Desfazer |
| --- | --- | --- | --- |
| 10 | Linhas sem produto, e produtos sem stock, debitam 211 Mercadorias e 44311 no gespro (N-5). Um serviço fica no activo e acaba no custo das vendas | Manter a conta do gespro por agora e juntar à pergunta 9 do contabilista. Até lá, os serviços registam-se como conta à mão, com a conta de gasto certa, e o ecrã di-lo | Lançamentos só por estorno: decidir **antes** de o primeiro cliente receber um serviço |
| 11 | Uma cotação sem requisição converte-se as vezes que se quiser no gespro (N-2) | Uma cotação, um pedido (`UNIQUE`) | Fácil: tirar a restrição |
| 12 | Quem ficou por decidir num nível já aprovado ainda decide no gespro, e pode duplicar o nível seguinte ou rejeitar (N-1) | Só o nível corrente decide | Fácil |
| 13 | IVA a 5% numa conta à mão | Não mexer no pacote de taxas. Só se separa o IVA à taxa da categoria NORMAL, e fica em 44311; o das outras vai ao gasto. Guardam-se a base e o IVA de cada taxa | Uma conta paga não se cancela e um mês fechado não se corrige; mas `conta_pagar_iva` diz quanto faltou deduzir, e regulariza-se num mês aberto |
| 14 | Contas a debitar numa conta à mão: no gespro qualquer uma, até 421 ou 111 (N-8) | Recusar 11, 12, 42 e 443 | Fácil |
| 15 | As séries de Compras podem nascer no ano anterior | Sim | Os números emitidos ficam |
| 16 | Conferir o IVA de uma conta à mão com a taxa, e a que folga | 1,00 MT para cada lado, em cada taxa. Limite: numa factura muito pequena a folga não distingue 5% de 16% (base 9,00: 0,45 contra 1,44). O tratamento das linhas a 5% é o da 13, **por confirmar pelo contabilista** | Fácil |
