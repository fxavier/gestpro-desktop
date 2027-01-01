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
  taxa numeric(5,4), base numeric(18,2), imposto numeric(18,2) NOT NULL, divergencia numeric(18,2),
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
  balancete jsonb NOT NULL, sem_custo_das_vendas boolean NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL,
  UNIQUE (periodo, versao));
CREATE TABLE reabertura_periodo (
  fecho uuid PRIMARY KEY REFERENCES fecho_periodo, motivo text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
```

- Todas só aceitam acréscimos (trigger `so_acrescimos`, como `lancamento`), e entram em `DonosDasTabelasTest`.
- **O estado calcula-se, não se grava.** `FECHADO`: há um fecho sem reabertura. `IVA_APURADO`: há um apuramento sem estorno. Senão, `ABERTO`. `DECLARADO` é um apuramento activo com declaração.
- Um trigger `BEFORE INSERT` em `lancamento` recusa um mês fechado. É a última barreira, não a regra: sem a tranca, dois pedidos cruzados passavam por ele.
- Em relação ao plano, a mais: `fecho_periodo.apuramento`, para o mapa de um mês reaberto e fechado outra vez dizer sobre que apuramento assentou.

## Trancas

Consultiva `periodo:AAAA-MM`. **Partilhada** para quem lança; **exclusiva** para apurar, estornar, declarar, fechar e reabrir.

- Lugar: fim do nível 2 da ordem em `servidor.md`, a seguir a `nucleo:taxas` e antes da sessão de caixa, do stock e das séries. Assim ninguém espera pelo fecho com uma série ou um saldo presos.
- Dois meses na mesma operação (cancelar uma nota de um mês anterior): por ordem crescente.
- Apurar lê o crédito do mês anterior e exige-o apurado: toma também `periodo:` do anterior, **partilhada** e primeiro.
- Quem fecha, apura ou estorna toma só `periodo:` e depois o diário `OP`. A lista dos diários passa a `VD`, `CP`, `CX`, `BN`; `OP` nunca se toma com outro.
- O estado lê-se numa instrução **posterior** à tranca.
- O mês de um documento é o dia civil de Maputo da data dele. Com a data de agora, a tranca é a do mês desse instante, lido **uma vez** e usado até ao fim: uma venda à meia-noite não tranca um mês e lança noutro.

`Lancamentos.exigirPeriodoAberto(Instant data, Set<String> contas)` toma a tranca e recusa com:

| Estado do mês | Contas | Resultado |
| --- | --- | --- |
| `FECHADO` | quaisquer | `PERIODO_FECHADO` |
| `IVA_APURADO` | alguma de 4432x, 4433x, 4434x; ou um documento fiscal, mesmo a 0% | `PERIODO_IVA_APURADO` |
| `IVA_APURADO` | só outras (um recebimento, uma sangria; 4431x também passa) | passa |
| `ABERTO` | quaisquer | passa |

Chama-se cedo, no seu lugar da ordem. `LancamentosNaBase.gravar` volta a verificar, e falha como defeito (`IllegalStateException`) se a tranca não tiver sido tomada. Chamadores: `faturacao/{Documentos,Liquidacoes,Recebimentos,NotasDeDebito,NotasDeCredito}`, e quem passa por eles (POS, contingência).

## Apurar

1. O mês tem de ter acabado em Maputo (`PERIODO_POR_TERMINAR`), pelo maior entre o relógio e o último instante visto; com o relógio recuado, recusa-se.
2. Nem fechado (`PERIODO_FECHADO`) nem apurado (`PERIODO_JA_APURADO`).
3. **[R]** Nenhum mês anterior com movimento de IVA por apurar (`PERIODO_ANTERIOR_POR_APURAR`). O gespro aceita meses fora de ordem, mas o crédito passa de um para o outro, e fora de ordem conta-se mal.
4. As partidas vêm de `ApuramentoDoIva.calcular` (ramo `pista/fase3/apuramento`), função pura. Recebe débitos e créditos do mês por conta, **por ordem de conta**, e o crédito anterior, que é o saldo devedor de 4438 **antes** do mês.
5. Diário `OP`, data no último instante do mês, tipo de documento `ApuramentoIva`. Sem partidas não há lançamento, mas grava-se o apuramento.
6. As linhas têm a base dos documentos por taxa (facturas + débitos − créditos), também negativa; `divergencia` só acima de 0,01.

**Diferença deliberada [R]:** uma conta 4432x, 4433x, 44341 ou 44342 com saldo do lado contrário salda-se também. O gespro ignora-a: num mês em que as devoluções passam as vendas, a empresa perdia o crédito (na bancada, 96,00). Aqui passa a 4438 e entra no mês seguinte.

**Operações isentas ou a 5%:** não impedem. O pro rata só reparte IVA dedutível, e aqui não há. Se alguma 4432x tiver saldo, `PRORATA_NAO_SUPORTADO`.

**Quando Compras estiver ligado (fase 4).** A regra tem de estar escrita antes do primeiro cliente:

- a base de uma conta a pagar lê-se em `conta_pagar` como `base - fora_da_taxa`; nunca `base`, nem o IVA a dividir pela taxa;
- 4431x (recebido sem factura do fornecedor) não entra no apuramento. A função pura **recusa** hoje uma 4431x com saldo: nessa altura tem de passar a deixá-la, como à 4436;
- com 4432x, ou se lê e se resolve o pro rata, ou se recusa o mês. `sem_iva_das_compras` passa a falso só no primeiro caso.

## Estornar e declarar

- Estornar: só o apuramento activo de um mês não fechado e não declarado; motivo de 10 ou mais caracteres; data no último instante do mês; por `Lancamentos.estornar`. **[R]** Só o do último mês apurado (`PERIODO_SEGUINTE_APURADO`): o seguinte já gastou o crédito dele.
- Declarar: apuramento activo; `entregue_em` não anterior ao fim do mês nem futura; definitivo. Pode fazer-se antes ou depois do fecho.

## Fechar e reabrir

Fechar devolve **todos** os impedimentos de uma vez (`PERIODO_COM_IMPEDIMENTOS`, 409, com a lista); `PERIODO_POR_TERMINAR` e `PERIODO_JA_FECHADO` vêm antes.

| Impedimento | Quem o diz |
| --- | --- |
| `IVA_POR_APURAR` | núcleo |
| `MES_ANTERIOR_ABERTO`: um mês anterior com movimento por fechar, também de outro ano. O primeiro com movimento não exige nada | núcleo |
| `BALANCETE_DESEQUILIBRADO` | núcleo |
| `SERIES_POR_CONFIRMAR` | núcleo |
| `INTEGRIDADE_FALHADA`: a última verificação deu erro | faturação |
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

Cancelar uma nota de um mês **fechado** dá também `NC_PERIODO_IVA_APURADO` ou `ND_PERIODO_IVA_APURADO`, como no gespro. As recusas de `ApuramentoDoIva` por uma conta que não sabe tratar são defeitos: nenhum ecrã da primeira versão lança nessas contas.

## Sem ficheiro da AT

Não impede o fecho. Exporta-se `GET /faturacao/documentos-do-mes`, com o aviso «não é o ficheiro oficial». O critério 4 da fase 3 não se dá por cumprido até haver formato.

## Perguntas ao contabilista

1. Aceita que um mês de devoluções dê crédito em 4438? E R20 a R24 em geral?
2. Crédito de IVA que a empresa traga do sistema anterior: por onde entra? Hoje não há lançamentos à mão, e sem isso o primeiro mês ignora-o.
3. Documento em papel encontrado depois de o mês estar declarado.
4. Pagamento do IVA ao Estado (saldar 4437): fora do sistema na primeira versão?

## Provas que não podem faltar

Paridade com `fecho-so-16` e `fecho-com-isenta` (ramo `pista/fase3/paridade-fecho`); fechar com vendas e contingência a entrar (cada documento fica dentro ou é recusado, e o balancete gravado é igual ao recalculado); dois a fechar; um a apurar contra outro a estornar; uma venda às 23:59:59 de Maputo; `SemFechoDePeriodosTest` sai no mesmo commit.
