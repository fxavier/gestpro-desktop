# Exportação integral

Os dados são do cliente, e a lei manda conservá-los 10 anos. `GET /exportacao` dá-lhos todos num zip que se abre sem o GestPro: em Leitura, sem Licença, com o relógio recuado e com qualquer módulo desligado ou Indisponível. Só quem tem `core_tenancy:configurar` (o ADMIN), nunca por PIN.

Não é uma cópia de segurança: não serve para repor e **não vai cifrada**. Também não se volta a importar tal como sai, porque as colunas são as da base e não as de `importacao.md`.

## Pacote

| Caminho | O quê |
| --- | --- |
| `LEIA-ME.txt` | A empresa, a data, a versão, como se lê, e de cada ficheiro a descrição, as linhas, as colunas e as ligações. Os PDF com problemas. O que não vai, e porquê |
| `dados/<nome>.csv` | Uma tabela inteira por ficheiro, pela ordem em que a base a der |
| `documentos/<espécie>/<número>.pdf` | Os PDF fiscais guardados, com «-» no lugar de «/». Não se geram os que ninguém pediu, e por isso não gastam a primeira via |
| `manifesto.sha256` | O SHA-256 de todos os outros, no formato de `shasum -a 256 -c` |

Um PDF que falte no disco, ou que não se consiga ler, fica de fora; um que não bata com o SHA-256 vai na mesma. Os três casos vêm no `LEIA-ME.txt`.

## CSV

O mesmo formato serve o CSV dos documentos do mês. Escreve-o `contratos.Csv`.

- UTF-8 com BOM, separador `;`, linhas acabadas em CRLF. A primeira tem os nomes das colunas.
- Números com vírgula decimal e sem separador de milhares: é o que um Excel em português lê, e o que a importação aceita. Nunca levam aspas.
- Datas `AAAA-MM-DD`; instantes em ISO 8601, na hora de Maputo e com `+02:00`.
- `sim` ou `não`. Resumos SHA-256 em hexadecimal.
- O texto vai sempre entre aspas, com as de dentro a dobrar. Uma célula vazia é um nulo; `""` é um texto vazio.
- **Fórmulas:** um texto que comece por `=`, `+`, `-`, `@`, tabulação, CR, LF ou `'` leva um `'` antes. Tira-se esse, e só esse, para ter o original. Só se protege o texto: um número negativo continua um número.

## O que vai

Cada módulo entrega as suas tabelas em `contratos.DadosExportaveis`, ou diz em `deFora` porque não vão. `ExportacaoDasTabelasTest` falha com uma tabela nova que não esteja num dos lados, e com uma coluna que pareça segredo e não esteja em `semColunas`. Uma coluna nova com outro nome vai sem ninguém a decidir: quem a criar tem de ver se é um segredo.

Nunca vão palavras-passe, PIN, testemunhos, chaves, códigos nem o conteúdo da Licença, nem os resumos deles.

## Como se faz

- **Uma só fotografia da base**, em `REPEATABLE READ` e só leitura: não tranca nem espera por vendas. O que se emitir entretanto não aparece.
- **Em fluxo:** nem o pacote nem uma tabela estão inteiros em memória ou em disco. Em memória ficam um lote de linhas, um PDF e a lista dos ficheiros do zip.
- **Uma de cada vez**, em todos os Postos: `EXPORTACAO_EM_CURSO`. Prende uma ligação à base e a fotografia enquanto durar.
- **Na auditoria**, `EXPORTAR` em `exportacao`, antes de sair o primeiro octeto: quem ficou só com parte também levou dados. Por isso é `MANUTENCAO`, e não `CONSULTA`: um HEAD não a faz.
- **Uma falha a meio corta a ligação** (`contratos.Descarga`), porque o estado 200 já saiu. Quem recebe só pode dar por bom um corpo que acabe como deve ser.
- **Quem desiste ou deixa de ler não a prende:** se a ligação fechar, acaba na escrita seguinte; se ficar aberta sem ninguém a ler, o Servidor desiste no limite do Tomcat (`server.tomcat.connection-timeout`, que não mudamos).

## Documentos do mês

`GET /faturacao/documentos-do-mes/csv?mes=AAAA-MM` dá os documentos de `listarDocumentosDoMes` num CSV: uma linha por documento, com `base_<taxa>` e `iva_<taxa>` para cada taxa que o mês tenha. **Não é o ficheiro oficial da AT**, cujo formato não se conhece; o nome do ficheiro di-lo (`nao-oficial`). Segue as regras da Faturação: com o módulo desligado ou Indisponível não responde, e fica a exportação integral.

Por fazer: uma última coluna, `marca`, com «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO» em todas as linhas de uma base de ensaio, e vazia nas outras. **[R]** Vai sempre, para o ficheiro ter as mesmas colunas nas duas; e vai em cada linha, porque uma folha de cálculo ordena-se, filtra-se e junta-se a outras. Ver «Marca de ensaio» em `servidor.md`.

- Os valores são os do documento, sempre positivos. `efeito` é por quanto se multiplicam para somar o mês: `1`, `-1` numa nota de crédito e `0` num documento cancelado, mesmo que o cancelamento seja de outro mês.
- `data_emissao` e `cancelado_em` são só o dia, `AAAA-MM-DD`, em Maputo.
- **Compõe-se antes de sair**, num ficheiro temporário do Servidor (`temporarios/`, na pasta de dados), e a transacção fecha-se antes do primeiro octeto. Quem peça o ficheiro e não o leia não prende nenhuma ligação à base. O temporário desaparece ao fechar-se, e no arranque apaga-se o que um corte de energia tenha deixado.
- **Um de cada vez por utilizador:** `EXPORTACAO_EM_CURSO`. É o que limita o disco que se pode ocupar.
