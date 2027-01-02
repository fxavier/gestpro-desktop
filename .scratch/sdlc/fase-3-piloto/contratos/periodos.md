# Períodos: apuramento do IVA e fecho do mês (rascunho)

Destino: `docs/contratos/periodos.md`. Dono: `nucleo.contabilidade`. Regras R1 a R28: secção 3 de `../plano.md`. **O contabilista ainda não validou R20 a R24.** Marcas: **[D]** decidido pelo utilizador; **[R]** recomendação nossa, por confirmar.

## O que é e o que não é

- É o fecho do IVA e das receitas de um mês, **não um apuramento de resultado**. [D] Não há custo das vendas: o fecho grava `sem_custo_das_vendas`, e o ecrã e o mapa dizem-no por extenso. Se Compras chegar, os meses fechados não se corrigem para trás.
- O IVA apurado é o das vendas. [D] O mapa chama-lhe «IVA liquidado nas vendas», nunca «a pagar», porque falta o das compras, que o contabilista desconta fora do sistema.
- Não há exercícios nem período 13. Um mês não precisa de ser criado.

## Tabelas (migração V24 ou a que estiver livre)

```sql
CREATE TABLE apuramento_iva (
  id uuid PRIMARY KEY, periodo text NOT NULL CHECK (periodo ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  versao integer NOT NULL CHECK (versao >= 1),
  lancamento uuid UNIQUE REFERENCES lancamento,            -- nulo se não há partidas
  liquidado numeric(18,2) NOT NULL, dedutivel numeric(18,2) NOT NULL, regularizacoes numeric(18,2) NOT NULL, -- podem ser negativos
  credito_anterior numeric(18,2) NOT NULL CHECK (credito_anterior >= 0),
  saldo numeric(18,2) NOT NULL,                            -- positivo: a favor do Estado
  sem_iva_das_compras boolean NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL,
  UNIQUE (periodo, versao),
  CHECK (saldo = liquidado - dedutivel + regularizacoes - credito_anterior));
CREATE TABLE apuramento_iva_linha (
  apuramento uuid NOT NULL REFERENCES apuramento_iva, ordem integer NOT NULL, conta text NOT NULL REFERENCES conta_pgc,
  taxa numeric(9,6), base numeric(18,2), imposto numeric(18,2) NOT NULL, divergencia numeric(18,2),
  PRIMARY KEY (apuramento, ordem));
CREATE TABLE apuramento_iva_estorno (
  apuramento uuid PRIMARY KEY REFERENCES apuramento_iva, lancamento uuid UNIQUE REFERENCES lancamento,
  motivo text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
CREATE TABLE apuramento_iva_declaracao (
  apuramento uuid PRIMARY KEY REFERENCES apuramento_iva, entregue_em date NOT NULL, referencia text NOT NULL,
  por uuid NOT NULL, em timestamptz NOT NULL);
CREATE TABLE fecho_periodo (
  id uuid PRIMARY KEY, periodo text NOT NULL CHECK (periodo ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'), versao integer NOT NULL CHECK (versao >= 1),
  apuramento uuid NOT NULL REFERENCES apuramento_iva,
  balancete jsonb NOT NULL, sem_custo_das_vendas boolean NOT NULL,
  integridade_aceite text,                                  -- motivo de fechar com a verificação em falha; nulo no caso normal
  por uuid NOT NULL, em timestamptz NOT NULL,
  UNIQUE (periodo, versao));
CREATE TABLE reabertura_periodo (
  fecho uuid PRIMARY KEY REFERENCES fecho_periodo, motivo text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
```

- Todas só aceitam acréscimos (trigger `so_acrescimos`, como `lancamento`), e entram em `DonosDasTabelasTest`.
- **O estado calcula-se, não se grava.** `FECHADO`: há um fecho sem reabertura, desse mês **ou de um mês posterior**, senão um recebimento antigo mudava o saldo acumulado que já ficou gravado. `IVA_APURADO`: há um apuramento sem estorno. Senão, `ABERTO`. `DECLARADO` é um apuramento activo com declaração.
- Um trigger `BEFORE INSERT` em `lancamento` recusa um mês fechado. É a última barreira, não a regra: sem a tranca, dois pedidos cruzados passavam por ele.
- **Meses saltados.** Um mês sem apuramento próprio, anterior ao último apurado, vale como `FECHADO` para quem lança, e não se apura nem se fecha para trás. Sem isto, um papel de Fevereiro registado depois de apurar Março levava a gastar duas vezes o crédito de Janeiro. Estornar o último apuramento volta a abri-lo.
- Em relação ao plano, a mais: `fecho_periodo.apuramento`, para o mapa de um mês reaberto e fechado outra vez dizer sobre que apuramento assentou.

## Trancas

Duas consultivas, sempre por esta ordem:

| Tranca | Quem lança no mês corrente | Quem lança num mês que já passou | Apurar, estornar, declarar, fechar, reabrir |
| --- | --- | --- | --- |
| `periodos:passados` | — | partilhada | **exclusiva** |
| `periodo:AAAA-MM` | partilhada | partilhada, do mais antigo para o mais recente | **exclusiva**, só do mês dela |

- Porquê duas: fechar lê os meses anteriores e reabrir lê os seguintes. Só com a do próprio mês, fechar Março e reabrir Fevereiro ao mesmo tempo passavam os dois. Com uma única para tudo, as vendas de hoje esperavam pelo fecho do mês passado.
- Basta a do mês a quem lança no corrente, porque só se apura e fecha um mês acabado. Uma venda das 23:59 que ainda corra à meia-noite tem a partilhada desse mês, e quem fecha espera por ela.
- «Mês corrente» e o mês do documento tiram-se de **um só** instante, lido uma vez e usado até ao fim.
- Lugar: fim do nível 2 da ordem em `servidor.md`, a seguir a `nucleo:taxas` e antes da sessão de caixa, do stock e das séries. Assim ninguém espera pelo fecho com uma série ou um saldo presos.
- Quem fecha, apura ou estorna toma só estas duas e depois o diário `OP`. A lista dos diários passa a `VD`, `CP`, `CX`, `BN`; `OP` nunca se toma com outro.
- Nunca se pede a partilhada e depois a exclusiva na mesma transacção.
- O estado lê-se numa instrução **posterior** à tranca, em `READ COMMITTED`, o isolamento que temos.

`Lancamentos.exigirPeriodoAberto(Instant data, boolean fiscal)` toma as trancas e recusa. `fiscal` é verdadeiro para facturas, notas, vendas e o cancelamento delas, mesmo a 0%, e para qualquer lançamento em 4432x, 4433x ou 4434x; falso para recebimentos, sangrias e o que só use outras contas (4431x também, e por isso tudo o que Compras e as contas a pagar lançam). `boolean aceitaLancamento(Instant data, boolean fiscal)` toma as mesmas trancas e responde sem recusar: serve a quem tem outra data para usar (factura de fornecedor atrasada). Quem usa as duas datas toma primeiro o mês mais antigo.

| Estado do mês | `fiscal` | Resultado |
| --- | --- | --- |
| `FECHADO`, ou saltado | qualquer | `PERIODO_FECHADO` |
| `IVA_APURADO` | sim | `PERIODO_IVA_APURADO` |
| `IVA_APURADO` | não | passa |
| `ABERTO` | qualquer | passa |

Chama-se cedo, no seu lugar da ordem. `LancamentosNaBase.gravar` confirma que a transacção tem a tranca do mês (como já se faz onde outra é obrigatória, ou por `pg_locks`), volta a ler o estado, e falha como defeito (`IllegalStateException`) se faltar a tranca ou o mês não aceitar o lançamento; para isso confere também as contas, para um chamador que diga `false` por engano. **Excepção:** o lançamento do apuramento e o do estorno dele entram por um caminho próprio do pacote `nucleo.contabilidade`, que só exige o mês não fechado; sem ela, o estorno recusava-se a si próprio. 

**Onde se chama.** Nunca junto ao lançamento: aí o caixa, o stock e a série já estão presos, e um fecho à espera fazia um impasse. Os pontos são estes:

| Operação | Ponto |
| --- | --- |
| Venda e devolução no POS | `VendasNaBase.preparar` e `prepararCredito`, depois de `nucleo:taxas` |
| Factura, nota de débito, nota de crédito | `Faturas.emitir` e `NotasDeDebito.emitir`, depois das taxas; `NotasDeCredito.emitir(UUID, Conteudo, UUID)`, que não as toma. **Nunca** em `emitir(PorEmitir, UUID)`: o POS chama-a já com o caixa e o stock presos |
| Cancelar uma nota | no início, a seguir à linha do documento |
| Receber, anular um recebimento, liquidar | `Recebimentos.receber` e `anular`, `Liquidacoes.liquidar`, **antes** da sessão de caixa |
| Contingência | `Contingencia.registar`, antes de `exigirAberta`: o mês do papel e o de hoje, do mais antigo para o mais recente. O instante de «hoje» passa daqui a `receberFatura`: outro relógio, à meia-noite do fim do mês, pedia `periodos:passados` já com o caixa preso |

**A corrigir antes, no mesmo commit ou num anterior:** `VendasDoPos.devolver` tranca o caixa e só depois, em `stock.trancarDaVenda`, toma `nucleo:taxas`. `prepararCredito` passa a tomá-la primeiro; sem isso, «o período depois das taxas» é falso nessa operação. Prova: devolução em numerário, importação de taxas e recebimento no mesmo caixa, ao mesmo tempo, sem impasse.

## Apurar

1. O mês tem de ter acabado em Maputo (`PERIODO_POR_TERMINAR`), pelo maior entre o relógio e o último instante visto; com o relógio recuado, recusa-se.
2. Nem fechado (`PERIODO_FECHADO`) nem apurado (`PERIODO_JA_APURADO`).
3. **[R]** Depois do último apurado (`PERIODO_SEGUINTE_APURADO`), e sem nenhum mês anterior com **qualquer** movimento por apurar (`PERIODO_ANTERIOR_POR_APURAR`): um mês só com recebimentos também se apura, a zero, senão ficava sem se poder fechar. O gespro aceita meses fora de ordem, mas o crédito passa de um para o outro, e fora de ordem conta-se mal.
4. As partidas vêm de `ApuramentoDoIva.calcular` (ramo `pista/fase3/apuramento`), função pura. Recebe débitos e créditos do mês por conta, **por ordem de conta**, e o crédito anterior, que é o saldo devedor de 4438 **antes** do mês.
5. Diário `OP`, data no último instante do mês, tipo de documento `ApuramentoIva`. Sem partidas não há lançamento, mas grava-se o apuramento.
6. As linhas têm a base dos documentos por taxa (facturas + débitos − créditos), também negativa; `divergencia` só acima de 0,01. O Núcleo não lê tabelas da Faturação: `DocumentosComIva`, que ela já implementa, ganha `List<BasePorTaxa> basePorTaxa(YearMonth mes)`, com `BasePorTaxa(BigDecimal taxa, BigDecimal base, BigDecimal iva)`. Um documento cancelado noutro mês soma no mês dele e subtrai no do cancelamento, como os lançamentos.

**Diferença deliberada [R]:** uma conta 4432x, 4433x, 44341 ou 44342 com saldo do lado contrário salda-se também. O gespro ignora-a: num mês em que as devoluções passam as vendas, a empresa perdia o crédito (na bancada, 96,00). Aqui passa a 4438 e entra no mês seguinte.

**Operações isentas ou a 5%:** não impedem. O pro rata só reparte IVA dedutível, e aqui não há. Nenhuma operação lança em 4432x (ver a seguir); se mesmo assim alguma tiver saldo, `PRORATA_NAO_SUPORTADO`.

**Compras e contas a pagar (fase 4).** As contas a pagar são do Núcleo e existem em todas as Instalações, mesmo sem o módulo Compras. Por isso a regra vale já, e é uma só: **[R]**

- nada chega a 4432x. Nas recepções todo o IVA fica em 44311; nas contas à mão, só o da taxa NORMAL, e o das outras taxas vai ao gasto. Nenhum mês fica impossível de apurar, e o IVA não se perde: está no balancete, e por taxa em `conta_pagar_iva`;
- `ApuramentoDoIva` deixa passar 4431x com saldo, sem a saldar, como à 4436. Essa mudança, com teste, entra **antes** de qualquer operação lançar em 4431x;
- `sem_iva_das_compras` fica verdadeiro, e o contabilista desconta esse IVA fora do sistema;
- quando o contabilista responder sobre o pro rata e os 5%, uma entrega própria passa 44311 a 4432x, pelo `tipo_aquisicao` e pelas linhas de `conta_pagar_iva`. A base lê-se sempre nessas linhas, nunca do IVA a dividir pela taxa.

## Estornar e declarar

- Estornar: só o apuramento activo de um mês não fechado e não declarado; motivo de 10 ou mais caracteres; data no último instante do mês; pelo caminho próprio das «Trancas», com as mesmas partidas trocadas de `Lancamentos.estornar`, que aqui se recusava. **[R]** Só o do último mês apurado (`PERIODO_SEGUINTE_APURADO`): o seguinte já gastou o crédito dele.
- Declarar: apuramento activo; `entregue_em` não anterior ao fim do mês nem futura; definitivo. Pode fazer-se antes ou depois do fecho.

## Fechar e reabrir

Fechar devolve **todos** os impedimentos de uma vez (`PERIODO_COM_IMPEDIMENTOS`, 409, com a lista); `PERIODO_POR_TERMINAR` e `PERIODO_JA_FECHADO` vêm antes.

| Impedimento | Quem o diz |
| --- | --- |
| `IVA_POR_APURAR` | núcleo |
| `MES_ANTERIOR_ABERTO`: um mês anterior com movimento por fechar, também de outro ano. O primeiro com movimento não exige nada | núcleo |
| `BALANCETE_DESEQUILIBRADO` | núcleo |
| `SERIES_POR_CONFIRMAR` | núcleo |
| `INTEGRIDADE_POR_VERIFICAR`: não há verificação feita depois do fim do mês, nesta base (depois de uma reposição, a de antes não conta). O ecrã oferece fazê-la | faturação |
| `INTEGRIDADE_FALHADA`: essa verificação deu erro. **[R]** Um administrador pode fechar mesmo assim, com motivo, que fica em `integridade_aceite` e na Auditoria; senão uma falha sem reparação impedia fechar para sempre | faturação |
| `CAIXA_ABERTO`, com os terminais | caixa: sessões abertas nesse mês ou antes dele |

```java
/** O que um módulo tem por acabar num mês. Corre na transacção do fecho, com `periodo:` exclusiva; só lê, sem trancas. */
public interface ImpedimentosDoFecho { List<Impedimento> doMes(YearMonth mes); record Impedimento(String codigo, Map<String, Object> dados) {} }
```

- O Núcleo define-a; Faturação e Caixa implementam-na. Conta também com o módulo desligado ou em Leitura. Compras não tem nenhum.
- O balancete grava-se em `jsonb` na mesma transacção, com a auditoria: contas com débitos e créditos do mês e saldo acumulado, valores em texto com 2 casas.
- **O fecho é repetível:** o Posto escolhe o `id`; o mesmo `id` devolve o que existe.
- Reabrir: motivo, permissão própria, não declarado (`IVA_JA_DECLARADO`), e só o **último** mês fechado (`PERIODO_SEGUINTE_FECHADO`; o gespro deixa reabrir qualquer um). Reabrir não desfaz o apuramento: para emitir nesse mês é preciso também estorná-lo.
- **Facturas em papel (contingência)** com data de um mês fechado recusam-se. O ecrã pergunta, antes de fechar, se há papéis por registar. Num mês declarado já não entram: **pergunta ao contabilista**.

## Operações HTTP (prefixo `/contabilidade/periodos`)

| Operação | Permissão (já na V4) | Classe |
| --- | --- | --- |
| `GET /` ; `GET /{mes}`, com estado, apuramento e impedimentos | `financas:iva:mapas` | CONSULTA |
| `POST /{mes}/iva` | `financas:iva:apurar` | ESCRITA |
| `POST /{mes}/iva/estorno` | `financas:iva:apurar` | ESCRITA |
| `POST /{mes}/iva/declaracao` | `financas:iva:declarar` | ESCRITA |
| `POST /{mes}/fecho` | `financas:fechar_periodo` | ESCRITA |
| `POST /{mes}/reabertura` | `financas:periodo:reabrir` | ESCRITA |
| `GET /{mes}/iva/mapa` (CSV) | `financas:iva:mapas` | CONSULTA |

Em Leitura não se fecha nem se apura, mas consulta-se e exporta-se. O mapa sai do que ficou gravado, nunca de contas refeitas. O GESTOR apura mas não fecha: fecham ADMIN e FINANCEIRO (V4).

**Erros novos (409), a acrescentar a `CodigoErro`:** `PERIODO_FECHADO`, `PERIODO_IVA_APURADO`, `PERIODO_POR_TERMINAR`, `PERIODO_COM_IMPEDIMENTOS`, `PERIODO_JA_FECHADO`, `PERIODO_NAO_FECHADO`, `PERIODO_SEGUINTE_FECHADO`, `PERIODO_JA_APURADO`, `PERIODO_NAO_APURADO` (estornar ou declarar sem apuramento activo; o gespro diz `TRANSICAO_INVALIDA`), `PERIODO_ANTERIOR_POR_APURAR`, `PERIODO_SEGUINTE_APURADO`, `IVA_JA_DECLARADO`, `NC_PERIODO_IVA_APURADO`, `ND_PERIODO_IVA_APURADO`, `PRORATA_NAO_SUPORTADO`.

Cancelar uma nota de um mês **fechado** dá também `NC_PERIODO_IVA_APURADO` ou `ND_PERIODO_IVA_APURADO`, como no gespro. As recusas de `ApuramentoDoIva` por uma conta que não sabe tratar são defeitos: nenhum ecrã lança nessas contas. 4431x não é uma delas: deixa-se passar sem a saldar.

## Sem ficheiro da AT

Não impede o fecho. Exporta-se `GET /faturacao/documentos-do-mes`, com o aviso «não é o ficheiro oficial». O critério 4 da fase 3 não se dá por cumprido até haver formato.

## Perguntas ao contabilista

1. Aceita que um mês de devoluções dê crédito em 4438? E R20 a R24 em geral?
2. Crédito de IVA que a empresa traga do sistema anterior: por onde entra? Hoje não há lançamentos à mão, e sem isso o primeiro mês ignora-o.
3. Documento em papel encontrado depois de o mês estar declarado.
4. Pagamento do IVA ao Estado (saldar 4437): fora do sistema na primeira versão?
5. IVA das compras: fica em 44311 até haver resposta sobre o pro rata e os 5%. Aceita descontá-lo fora do sistema até lá? Numa factura que chega depois de o mês estar declarado, em que mês se deduz?
6. Uma empresa no regime `ISENTO` pode deduzir IVA das compras?

## Provas que não podem faltar

O papel de Fevereiro depois de apurar Março (o crédito de Janeiro gasta-se uma vez); fechar Março contra reabrir Fevereiro; um recebimento de Fevereiro, apurado e por fechar, depois de fechar Março; estornar; um mês só com recebimentos entre dois com vendas; Paridade com `fecho-so-16` e `fecho-com-isenta` (ramo `pista/fase3/paridade-fecho`); fechar com vendas e contingência a entrar (cada documento fica dentro ou é recusado, e o balancete gravado é igual ao recalculado); dois a fechar; um a apurar contra outro a estornar; uma venda às 23:59:59 de Maputo; um mês com recepções e contas à mão com IVA, que se apura, se fecha e deixa 44311 como estava; `SemFechoDePeriodosTest` sai no mesmo commit.
