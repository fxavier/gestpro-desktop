# Importação por CSV e Excel

O cliente traz os seus cadastros e o stock inicial. É tudo ou nada: com um só erro não se grava nada, e a resposta traz os erros todos, por linha.

## Ficheiro

- `.csv` em UTF-8 (com ou sem BOM) ou, se não for UTF-8 válido, Windows-1252. Separador `;`, vírgula ou tabulação, escolhido pelo cabeçalho. Campos entre aspas podem ter o separador, aspas a dobrar e mudanças de linha.
- `.xlsx`: só a primeira folha, lida sem dependências novas. Uma fórmula vale o resultado guardado. Um ficheiro que descomprimido passe de 50 MB é recusado antes de se ler, porque um zip pequeno pode encher a memória. O XML não carrega entidades nem DTD.
- Até 5 MB e 20 000 linhas. Fora disto, ou ilegível: `FICHEIRO_ILEGIVEL`.
- A primeira linha é o cabeçalho. Os nomes comparam-se sem acentos, maiúsculas, espaços nem pontuação. A ordem não interessa. Uma coluna obrigatória em falta ou uma desconhecida é um só erro, na linha 1. As linhas vazias saltam-se. Uma linha com mais campos do que o cabeçalho é um erro, mesmo que o campo a mais esteja vazio: `1500,50` sem aspas num ficheiro separado por vírgulas são dois campos.
- Números: o último de `.` e `,` é o decimal. `1.234` sozinho é recusado por ser ambíguo. Uma célula numérica do Excel lê-se pelo valor, não pelo que se vê. Uma célula com formato de data ou de hora é um erro em qualquer coluna: escrever `1.5` num Excel em português dá 1 de Maio, e o número que lá fica é o do dia.
- Códigos: `5,60123E+12` num código ou código de barras de produto é um erro. É o que o Excel escreve em CSV quando a coluna não está em formato Texto, e perde os últimos algarismos.
- Sim ou não: `sim`, `não`, `s`, `n`, `1`, `0`.

## Colunas

As obrigatórias estão a negrito. Cada linha cumpre as regras de quem cria à mão.

| Ficheiro | Colunas | Chave, que não se pode repetir no ficheiro nem na base |
| --- | --- | --- |
| Produtos | **codigo**, **nome**, **unidade**, **preco**, **iva** (`normal`, `reduzida` ou `isenta`; também aceita a percentagem que uma delas tem hoje, como `16` ou `16%`; no Excel essa célula guarda `0,16`, que vale o mesmo), categoria (pelo nome tal e qual ou, se não houver, sem ligar a maiúsculas; cria-se se faltar), codigo de barras, stock minimo, controla stock | codigo; codigo de barras |
| Clientes | **nome**, **tipo** (`singular`, `empresa`, `revendedor`), **nuit**, email, telefone, endereco, cidade, dias de pagamento, limite de credito | nuit |
| Fornecedores | **codigo**, **nome**, **tipo** (`singular`, `empresa`), **nuit**, email, telefone, endereco, cidade, dias de pagamento | codigo; nuit |
| Stock inicial | **codigo**, **armazem** (código), **quantidade**, custo unitario | codigo com armazem |

Um produto só tem stock inicial uma vez em cada armazém, venha de um ficheiro ou à mão: voltar a gravar o Excel muda o ficheiro, e o stock entrava a dobrar. Corrige-se com uma contagem.

O stock inicial entra como movimento `StockInicial`, sem lançamento contabilístico. O custo guarda-se e ainda não entra em nenhuma conta: o ecrã di-lo.

O mesmo ficheiro (mesmo SHA-256 e mesmo tipo) não entra duas vezes: `IMPORTACAO_REPETIDA`. Simular não conta.
