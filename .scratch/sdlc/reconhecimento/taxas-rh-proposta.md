# IRPS e INSS no pacote de taxas: proposta

Rascunho para o coordenador passar a `docs/contratos/taxas-v1.md`. Bases: GestPro Desktop em `c103b99`, gespro em `4362766`, `rh.md`. Nada foi compilado nem corrido; o comportamento de hoje vem da leitura do código. Nenhuma lei foi lida no Boletim da República.

**Em resumo**

- Fica na versão 1. Uma versão 2 seria recusada pelos servidores da primeira versão, que perderiam também o IVA.
- Cada elemento de `irps` é uma tabela inteira, com os escalões dentro. Assim a tabela de 2026 ocupa cerca de 1 200 caracteres. Uma linha por escalão e por número de dependentes, como sugeria `rh.md`, ocupa 8 500, e a segunda tabela já não cabia no ficheiro.
- Há **três mudanças a fazer no servidor antes do primeiro pacote de produção** (secção 2). Ainda se vai a tempo: `servidor/src/main/resources/taxas/chaves-publicas.json` é `{}`, logo nenhum servidor aceita hoje um pacote.
- Os valores só entram num pacote de produção depois de conferidos por um contabilista (secção 5).

Caminhos abreviados: `cadastros/` = `servidor/src/main/java/mz/gestpro/nucleo/cadastros/`.

## 1. Texto para `taxas-v1.md`

### 1.1 Na tabela de «Conteúdo», a linha de `irps`, `inss` passa a duas

> | `irps` | lista | todas as tabelas de retenção já emitidas em pacotes, incluindo as que já acabaram. Vazia: este pacote nada diz do IRPS, e a Instalação mantém as tabelas que tem |
> | `inss` | lista | o mesmo, para as taxas do INSS |

### 1.2 Depois das linhas de `iva`, texto novo

> Cada elemento de `irps` é uma tabela mensal de retenção na fonte:
>
> | Campo | Tipo | Regra |
> | --- | --- | --- |
> | `desde`, `ate` | dia, dia ou `null` | como no `iva` |
> | `fonte` | texto | a lei e o Boletim da República de onde vem. De 1 a 255 caracteres (pontos de código Unicode), com pelo menos uma letra ou um algarismo |
> | `escaloes` | lista | de 1 a 50, por ordem crescente de `inferior` |
>
> Cada escalão:
>
> | Campo | Tipo | Regra |
> | --- | --- | --- |
> | `inferior` | texto | onde o escalão começa, incluído, em meticais. O do primeiro é `0`; cada um dos outros é maior do que o anterior |
> | `coeficiente` | texto | fracção com ponto, até 6 casas, menor do que 1. Aplica-se ao que passa de `inferior`. É `0` se `fixas` só tiver `null` |
> | `fixas` | lista | nunca `null`. Cada posição é um texto em meticais, ou `null` se não houver retenção. É a parte fixa do imposto por número de dependentes: a posição 0 é a de quem não tem nenhum, e a última serve também para quem tem mais. De 1 a 20 posições, as mesmas em todos os escalões da tabela |
>
> Um escalão acaba onde o seguinte começa, e o último não tem fim. Por isso não há limite superior no ficheiro, nem intervalos por cobrir. Na mesma posição, depois de um valor não volta a haver `null` nos escalões seguintes.
>
> Cada elemento de `inss`:
>
> | Campo | Tipo | Regra |
> | --- | --- | --- |
> | `desde`, `ate` | dia, dia ou `null` | como no `iva` |
> | `fonte` | texto | como no `irps` |
> | `trabalhador` | texto | a parte descontada ao trabalhador: fracção com ponto, até 6 casas, menor do que 1 |
> | `entidade` | texto | a parte paga pela entidade patronal: a mesma forma |
> | `teto` | texto ou `null` | o máximo da base mensal, em meticais, maior do que 0. `null`: sem máximo |
>
> Os valores em meticais são textos com a forma `(0|[1-9][0-9]{0,14})(\.[0-9]{1,2})?`: `20250`, `20250.5` ou `20250.50`. As fracções têm a forma `0(\.[0-9]{1,6})?`, como no `iva`. Nas regras compara-se o valor e não o texto: `0` e `0.00` são o mesmo.
>
> Em `irps` os períodos não se sobrepõem; em `inss` também não. Podem ter dias sem nenhuma tabela.
>
> ### Contas
>
> - **Tabela de um mês:** a que vigora no dia 1 desse mês. Sem nenhuma, a folha não se processa.
> - **IRPS:** escolhe-se o último escalão com `inferior` ≤ base e a posição min(dependentes, última). O imposto é `fixa + coeficiente × (base − inferior)`, arredondado a 2 casas, com a metade para cima. Com `null` é 0.
> - **INSS:** a base é a menor entre a remuneração e o `teto`. Cada parte calcula-se e arredonda-se em separado, da mesma forma.
>
> O que entra na base de cada um é regra do módulo Recursos Humanos, não do pacote.
>
> Todos os servidores verificam estas listas, mesmo os que não as usam. Um campo que mude a conta é uma versão nova deste contrato: os desconhecidos ignoram-se, e quem o ignorasse calcularia mal sem avisar.

### 1.3 Na tabela de «Verificação ao importar»

- **Regra 5:** não muda o texto; passa a abranger as tabelas novas.
- **Regra 8**, acrescentar:

> Em `irps` e em `inss`, se a lista não vier vazia, contém uma tabela com cada `desde` que a Instalação já tem. O resto da tabela pode mudar, para se corrigir um erro de transcrição.

- **Depois da tabela**, acrescentar:

> Uma versão do servidor que não use o IRPS ou o INSS diz, na resposta à importação e na consulta, quantas tabelas de cada um a Instalação tem guardadas: as da última lista não vazia, e não as do último pacote.

### 1.4 Exemplo completo (valores do gespro, por confirmar)

```json
"irps": [{"desde": "2026-01-01", "ate": null,
  "fonte": "Lei 11/2025, art. 65-A do CIRPS, BR n.º 248, I Série, Supl., 29/12/2025",
  "escaloes": [
    {"inferior": "0",      "coeficiente": "0",    "fixas": [null, null, null, null, null]},
    {"inferior": "20250",  "coeficiente": "0.1",  "fixas": ["0", null, null, null, null]},
    {"inferior": "20750",  "coeficiente": "0.1",  "fixas": ["50", "0", null, null, null]},
    {"inferior": "21000",  "coeficiente": "0.1",  "fixas": ["75", "25", "0", null, null]},
    {"inferior": "21250",  "coeficiente": "0.1",  "fixas": ["100", "50", "25", "0", null]},
    {"inferior": "21750",  "coeficiente": "0.1",  "fixas": ["150", "100", "75", "50", "0"]},
    {"inferior": "22250",  "coeficiente": "0.15", "fixas": ["200", "150", "125", "100", "50"]},
    {"inferior": "32750",  "coeficiente": "0.2",  "fixas": ["1775", "1725", "1700", "1675", "1625"]},
    {"inferior": "60750",  "coeficiente": "0.25", "fixas": ["7375", "7325", "7300", "7275", "7225"]},
    {"inferior": "144750", "coeficiente": "0.32", "fixas": ["28375", "28325", "28300", "28275", "28225"]}]}],
"inss": [{"desde": "2018-01-01", "ate": null, "fonte": "Lei 4/2007; Decreto 51/2017",
  "trabalhador": "0.03", "entidade": "0.04", "teto": null}]
```

Comparei este exemplo, por programa, com o CSV do gespro (`docs/tabela_irps_mocambique_2026.csv`): é igual nas dez linhas. Em nenhuma fronteira de escalão o imposto dá um salto.

### 1.5 Porquê assim

| Escolha | Razão |
| --- | --- |
| Parte fixa e coeficiente, em vez de taxa e parcela a abater | É como a tabela de 2026 está transcrita, e confere-se linha a linha. A parcela do gespro (`coef × inferior − fixa`) é uma conta nossa. O imposto é o mesmo. A tabela de 2024 também cabe nesta forma: comparei as duas em 2,9 milhões de bases até 200 000 MT, sem diferenças |
| Sem limite superior nem `ordem` | O gespro promete limites contíguos mas não os compara (`lib/validations/payroll.ts:145-151`). Aqui o erro não se consegue escrever |
| `null` diferente de `"0"` | A transcrição do gespro distingue «sem retenção» de «parte fixa zero»: a 20 250 MT sem dependentes já há coeficiente |
| `irps` e `inss` aceitam correcção com o mesmo `desde`; o `iva` não | São cerca de 55 valores transcritos à mão. Sem isto, um erro em Janeiro não se corrigia nunca, porque a folha usa o dia 1. Os recibos já processados guardam os seus valores e não mudam |
| Lista vazia = «nada diz» | Os pacotes só com IVA continuam válidos, antes e depois de haver RH |

**Tamanho.** O máximo é 16 384 caracteres (`licenca-v1.md`, secção «Ficheiro»; `contratos/EnvelopeAssinado.java:31,41`). Com o IVA de hoje e uma linha de INSS, o ficheiro fica com 1 953 caracteres com a tabela de 2026, e cabem 12 tabelas desse tamanho. No formato de linhas soltas, com os campos de `rh.md`, seriam cerca de 9 200 com uma tabela e 17 600 com duas.

## 2. Compatibilidade com um servidor sem RH

### O que faz hoje

| Situação | Comportamento | Onde |
| --- | --- | --- |
| `irps`/`inss` com linhas | **Aceita.** Só verifica que são listas | `cadastros/PacoteDeTaxas.java:29-30` |
| Linhas sem sentido (`"irps": [1, "x"]`) | **Aceita** também: não as lê | o mesmo |
| Guardar | O ficheiro inteiro, com essas listas. Nada se perde | `cadastros/TaxasDeIvaNaBase.java:154`; `V16__taxas.sql`, coluna `ficheiro` |
| Dizer ao utilizador | **Nada.** A resposta, a consulta, a Auditoria e o diagnóstico só falam do IVA, e o ecrã diz «Taxas aplicadas.» | `TaxasDeIvaNaBase.java:43,45,159`; `cadastros/DiagnosticoDasTaxas.java:28`; `cliente/src/Taxas.tsx:29` |
| Pacote seguinte sem uma tabela que o anterior trazia | **Aceita.** A regra 8 só vê o IVA | `TaxasDeIvaNaBase.java:137-144` |
| O mesmo pacote outra vez | Verifica outra vez as regras 1 a 5 e devolve o que já tinha, sem gravar nada | `TaxasDeIvaNaBase.java:127,132-134` |
| `versao` 2 | Recusa tudo, com o IVA incluído | `EnvelopeAssinado.java:60` |

Ou seja, não recusa, mas ignora em silêncio.

### O que mudar antes dos primeiros pacotes de produção

1. **Dizer o que ficou guardado (obrigatório).** Dois inteiros, `tabelasIrps` e `tabelasInss`, em `GET /taxas`, na resposta à importação, na Auditoria e no diagnóstico. Contam-se na última lista não vazia, de cada um em separado, entre os pacotes guardados; não é preciso migração. O ecrã mostra uma linha por cada um que seja maior do que 0: «Tabelas de IRPS guardadas: 1. Esta versão do GestPro não as usa.», e o mesmo para o INSS.
2. **Verificar a forma na regra 5 (recomendado).** Sem isto, um pacote mal feito entra hoje e só se descobre quando houver RH. Tem um custo: um erro nosso no IRPS faz recusar também o IVA desse pacote. Aceita-se, porque o Licenciador corre a mesma verificação antes de assinar e porque o erro aparece no dia em que se pode corrigir.
3. **Aplicar a regra 8 às duas listas (recomendado).** «As que a Instalação já tem» são as da última lista não vazia entre os pacotes guardados.

Se só se fizer a 1, os vectores inválidos da secção 3 só valem para servidores com RH, e o contrato tem de o dizer em vez de «todos os servidores verificam». O1 a O3 dependem da mudança 3.

**Zonas em série que isto toca** (não mexi em nenhuma): `taxas-v1.md` e `vectores/taxas-v1.json`; `api-v1.yaml:3388-3401` (`Taxas`) e os tipos gerados do cliente. Não há migração, código de erro novo nem jOOQ.

**Testes que mudam:** a lista exacta de campos em `ImportarTaxasTest.qualquerSessaoConsultaOPacote`, o texto exacto da Auditoria em `importaRegistaNaAuditoriaERepetirNaoAlteraNada`, o número de casos (37) em `PacoteDeTaxasTest` e o método `importar` desse teste, que só devolve `numero` e `iva`; e `TAXAS` em `cliente/src/testes/dados.ts`, que deixa de compilar sem os dois inteiros.

### Quando o RH chegar

- **Não depender de uma nova importação.** Repetir o pacote actual não faz nada (tabela acima). O mais simples é o Núcleo ler as tabelas do ficheiro guardado, na última lista não vazia, em vez de as copiar para tabelas novas. Dispensa `escalao_irps` e `taxa_inss`, previstas em `rh.md`.
- **Não trazer valores na migração.** Se o programa trouxesse tabelas suas, um pacote antigo passaria a falhar na regra 8. Sem pacote com IRPS, a folha não se processa e diz porquê.
- **Pacote atrasado.** A Lei 11/2025 saiu a 29/12/2025 para valer a 01/01/2026, logo vai haver folhas processadas com a tabela antiga. O RH deve listá-las, como se faz com os documentos afectados pelo IVA. Fica fora deste contrato.

## 3. Vectores a acrescentar

Só descritos: não gerei chaves nem assinaturas. As privadas dos 37 casos actuais não foram guardadas. Os novos precisam de uma chave efémera nova (por exemplo `taxas-3`), com a pública no ficheiro e a privada deitada fora no fim.

Nos casos com sucesso, `resultado` ganha `irps` e `inss` com as listas esperadas. É o estado da Instalação depois da importação, e não o conteúdo do pacote: em V5 não são iguais. Traz só os campos do contrato, com os textos tal como vieram (`0.00` fica `0.00`). A API só dá contagens, por isso o teste do servidor compara com a última lista não vazia de cada um, entre os pacotes guardados, depois de retirar os campos desconhecidos. Nos 37 antigos estes campos faltam, o que significa vazias.

**Válidos**

| # | Caso | Resultado |
| --- | --- | --- |
| V1 | O exemplo de 1.4 | aceita; 1 tabela de cada |
| V2 | Duas tabelas de IRPS seguidas: uma só com a posição 0, até 2025-12-31, e a de 2026 | aceita |
| V3 | Só `inss` preenchido, `irps` vazio | aceita |
| V4 | `inss` com `teto` `"100000.50"` | aceita |
| V5 | Último: V1. Novo: `irps` e `inss` vazios | aceita; **mantém** as de V1: 1 de cada |
| V6 | Último: V1. Novo: fecha a de 2026 e acrescenta outra | aceita; 2 tabelas |
| V7 | Último: V1. Novo: mesmo `desde`, uma parte fixa corrigida | aceita; fica o valor novo |
| V8 | Um campo desconhecido dentro de um escalão | aceita e ignora-o |
| V9 | Um intervalo sem tabela entre duas de `irps` | aceita |
| V10 | Um só escalão, com `inferior` `"0"` e `fixas` `["0"]` | aceita |
| V11 | `"0.00"` no primeiro `inferior`, e uma parte fixa `"50.5"` com uma só casa | aceita |
| V12 | Os máximos: 50 escalões, 20 posições, `fonte` com 255 caracteres, `teto` com 15 algarismos inteiros. Com valores curtos, para caber no ficheiro | aceita |

**Inválidos por `TAXAS_ILEGIVEIS`**, cada um com um só defeito sobre V1

| # | Defeito |
| --- | --- |
| I1 | `irps` com um número em vez de um objecto |
| I2 | tabela sem `ate` |
| I3 | `ate` anterior a `desde` |
| I4 | duas tabelas de `irps` que partilham um dia |
| I5 | duas linhas de `inss` que partilham um dia |
| I6 | `fonte` em falta |
| I7 | `fonte` só com espaços |
| I8 | `escaloes` vazio |
| I9 | o primeiro `inferior` não é `0` |
| I10 | dois escalões com o mesmo `inferior` |
| I11 | os escalões de 32 750 e 60 750 trocados entre si |
| I12 | `fixas` com 5 posições num escalão e 4 noutro |
| I13 | tabela de um só escalão, com `inferior` `"0"`, `coeficiente` `"0"` e `fixas` `[]` |
| I14 | `null` depois de um valor, na mesma posição |
| I15 | `coeficiente` em percentagem (`"10"`) |
| I16 | `coeficiente` com 7 casas |
| I17 | `coeficiente` `"0.1"` num escalão só com `null` |
| I18 | parte fixa em número JSON, e não em texto |
| I19 | parte fixa negativa |
| I20 | parte fixa com 3 casas |
| I21 | `inferior` com vírgula (`"20250,00"`) |
| I22 | `inss` sem `entidade` |
| I23 | `trabalhador` em número JSON, e não em texto |
| I24 | `teto` em falta, que não é o mesmo que `null` |
| I25 | `teto` `"0"` |
| I26 | `trabalhador` `"1"` |
| I27 | `fixas` `null` no primeiro escalão, em vez da lista |
| I28 | 51 escalões |
| I29 | 21 posições em todos os escalões |
| I30 | `fonte` com 256 caracteres |
| I31 | `teto` com 16 algarismos inteiros |
| I32 | `inss` sem `trabalhador` |

**Outros códigos**

| # | Caso | Código |
| --- | --- | --- |
| O1 | Último: V2. Novo: `irps` sem a primeira tabela | `TAXAS_INCOMPLETAS` |
| O2 | Último: V1. Novo: `inss` com outro `desde` em vez do que havia | `TAXAS_INCOMPLETAS` |
| O3 | Três pacotes: V1, depois V5, depois um com `irps` preenchido mas só com outro `desde` | `TAXAS_INCOMPLETAS` |

O3 não cabe no formato actual dos vectores, que só guarda um pacote anterior (`jwsDoUltimo`). Fica melhor como teste do servidor.

**Contas**, para os testes do RH com a tabela de 1.4 (não são vectores de importação). Calculadas por programa com a fórmula de 1.2:

| Base | Dependentes | IRPS | Prova |
| --- | --- | --- | --- |
| 20 249,99 | 0 | 0,00 | último cêntimo sem retenção |
| 20 250,00 | 0 | 0,00 | parte fixa zero |
| 21 000,00 | 0 | 75,00 | |
| 21 000,00 | 1 | 25,00 | outra coluna |
| 21 000,00 | 7 | 0,00 | a última posição serve para mais |
| 22 250,00 | 9 | 50,00 | o mesmo |
| 22 250,30 | 0 | 200,05 | 200,045: a metade vai para cima (para o par daria 200,04) |
| 32 749,99 | 0 | 1 775,00 | último cêntimo do escalão |
| 32 750,00 | 0 | 1 775,00 | fronteira |
| 53 100,00 | 2 | 5 770,00 | o caso A de `rh.md` |

E do INSS, com 0.03 e 0.04:

| Remuneração | `teto` | Trabalhador | Entidade | Prova |
| --- | --- | --- | --- | --- |
| 53 100,00 | `null` | 1 593,00 | 2 124,00 | o caso A de `rh.md` |
| 100,20 | `null` | 3,01 | 4,01 | arredondadas em separado somam 7,02; 7% de uma vez daria 7,01 |
| 53 100,00 | `50000` (inventado, só para o teste) | 1 500,00 | 2 000,00 | a base pára no `teto` |

## 4. Para entregar ao Licenciador

> 1. Passar a aceitar `irps` e `inss` na emissão de pacotes de taxas, com a forma de `taxas-v1.md`. A mesma verificação do servidor corre antes de assinar; com um erro, não assina.
> 2. Guardar as tabelas uma só vez, como dados, e pôr em cada pacote todas as que já foram emitidas. Recusar um pacote que deixe cair um `desde` já emitido ou que passe de 16 384 caracteres.
> 3. Antes de assinar, mostrar as diferenças para o pacote anterior e a tabela por extenso, para conferir à vista com a lei. Uma correcção de valores com o mesmo `desde` pede confirmação à parte.
> 4. Avisar, sem recusar, quando: o imposto dá um salto numa fronteira de escalão; desce ao subir a base; sobe com mais dependentes; há dias sem tabela; `desde` não é dia 1; uma taxa do INSS é 0.
> 5. Registar quem conferiu cada tabela e quando. Sem isso, não assina com a chave de produção.
> 6. Gerar os vectores novos com uma chave efémera, e não a guardar.
> 7. Não emitir nenhum pacote de produção com estas listas preenchidas antes de sair o servidor com as mudanças da secção 2.

## 5. O que só o contabilista pode confirmar

Nenhum valor deste documento está confirmado. Todos vêm do gespro, que cita as fontes; não as li.

| # | Pergunta | O que temos | Fonte citada no gespro |
| --- | --- | --- | --- |
| 1 | A tabela de IRPS de 2026 está bem transcrita? | as 10 linhas de 1.4 | Lei 11/2025, art. 65-A do CIRPS, BR n.º 248, I Série, Supl., 29/12/2025 (`seed/data/irps-2026.ts`) |
| 2 | Continua em vigor em 2027, ou já há outra? | `ate: null` é suposição | **falta** |
| 3 | O INSS é 3% do trabalhador e 4% da entidade? | 0.03 e 0.04 | Lei 4/2007, Decreto 51/2017, página do INSS (`seed/payroll.ts`) |
| 4 | Desde quando valem essas taxas do INSS? | 2018-01-01 | o gespro só diz «Decreto 51/2017 em vigor»; **falta** o artigo |
| 5 | O INSS tem máximo de base? E mínimo? | sem máximo | **falta**. Um mínimo não cabe no formato: saber **antes** de fechar o contrato |
| 6 | Há taxas de INSS diferentes por tipo de trabalhador ou sector? | uma só | **falta**. Também não cabe no formato: saber antes |
| 7 | Há tabelas de IRPS diferentes para não residentes, pensões ou segundo emprego? | uma só | **falta**. O mesmo |
| 8 | A tabela muda a meio do mês: que dia conta? | o dia 1 do mês da folha | regra do código do gespro, **sem fonte legal** |
| 9 | «4 ou mais» dependentes usa a última coluna? Quem conta como dependente? | sim; a definição falta | a coluna vem do CSV; a definição **falta** |
| 10 | O arredondamento é ao cêntimo, com a metade para cima, em cada parte? | sim | regra do código, **sem fonte legal** |
| 11 | O IRPS calcula-se sobre o bruto, sem tirar o INSS? | sim | o gespro cita o art. 65-A (`payroll-calculo.ts:269-271`) |
| 12 | É preciso a tabela de 2024-2025? | art. 54 do CIRPS dividido por 12 | Lei 20/2013. O início em 2024-01-01 é escolha do gespro. **Proponho não a incluir**: só serve para folhas anteriores a 2026 |
| 13 | As horas extra (divisor 208, mais 50%) e o divisor 30 são legais e mudam com o tempo? | valores por omissão no código do gespro | 208 e 50%: «prática da Lei do Trabalho (Lei 23/2007, art. 90)» (`payroll-calculo.ts:194-200`). 30: convenção do código, **sem fonte legal**. Fora deste formato |

**As perguntas 5, 6 e 7 decidem o formato.** Se alguma resposta for «sim», o campo tem de entrar antes do primeiro pacote com estas listas: depois disso, só com uma versão 2. As outras só mudam valores ou regras do RH.

Enquanto não houver respostas, os pacotes de produção podem sair só com o IVA e as duas listas vazias.

## 6. Decisões para o coordenador

| # | Decisão | Recomendo | Se for ao contrário |
| --- | --- | --- | --- |
| D1 | Versão 1 alargada ou versão 2 | versão 1 | os servidores antigos recusam também o IVA |
| D2 | Verificar a forma já na primeira versão | sim | os erros só aparecem quando houver RH |
| D3 | Permitir corrigir uma tabela com o mesmo `desde` | sim | um erro de transcrição nunca se corrige |
| D4 | Lista vazia mantém as tabelas que havia | sim | todos os pacotes têm de trazer as listas depois do primeiro |
| D5 | Juntar o texto ao contrato já, ou só depois das perguntas 5 a 7 | as mudanças 1 a 3 podem preparar-se; fechar o texto depois das respostas | arrisca-se uma versão 2 |
