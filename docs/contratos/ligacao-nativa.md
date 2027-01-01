# Contrato entre a interface e a ligação nativa

Os tipos estão em `cliente/src/ligacao/contrato.ts` e o adaptador que chama os comandos em `cliente/src/ligacao/tauri.ts`; os dois só mudam na thread principal. A interface recebe uma `LigacaoNativa` e nos testes usa outra, sobre o servidor simulado. O Rust regista sete comandos Tauri com os mesmos campos:

| Comando | Argumentos | Resultado |
| --- | --- | --- |
| `pedir` | `{ pedido: Pedido }` | `Resposta` |
| `abrir_pdf` | `{ caminho: string, testemunho: string }` | `Resposta` |
| `guardar_diagnostico` | `{ testemunho: string }` | `Resposta` |
| `guardar_exportacao` | `{ testemunho: string }` | `Resposta` |
| `guardar_documentos_do_mes` | `{ testemunho: string, mes: string }` | `Resposta` |
| `obter_ligacao` | — | `Ligacao` ou `null` |
| `definir_ligacao` | `{ ligacao: Ligacao }` | nada |

Uma falha devolve `{ "codigo": CodigoFalhaLigacao }`:

| Código | Quando |
| --- | --- |
| `SEM_LIGACAO` | Ainda não se indicou o servidor |
| `LIGACAO_INVALIDA` | O endereço não é uma origem `https://`, ou a impressão digital não tem 64 algarismos hexadecimais. Ao definir, aceitam-se maiúsculas, espaços e «:», que se retiram |
| `SERVIDOR_INACESSIVEL` | Sem resposta: servidor em baixo, rede ou limite de tempo |
| `CERTIFICADO_INESPERADO` | O certificado apresentado não é o fixado. Nenhum dado chega a ser enviado |
| `RESPOSTA_INVALIDA` | O corpo passa de 10 MB ou não é JSON |
| `PEDIDO_RECUSADO` | O caminho sai de `/api/v1`, o método não é permitido, ou `mes` não tem a forma `AAAA-MM` |
| `DOCUMENTO_NAO_ABERTO` | O PDF chegou, mas não se conseguiu gravar ou abrir |
| `DOCUMENTO_NAO_GUARDADO` | O ficheiro chegou, mas não há pasta de Transferências ou não se conseguiu gravar lá |
| `LIGACAO_NAO_GUARDADA` | O certificado foi confirmado, mas não se conseguiu gravar a ligação no disco. A anterior, se havia, continua |

## Abrir um PDF

`abrir_pdf` faz um `GET` com as mesmas regras de `pedir`. Se a resposta for 200 com `application/pdf`, grava-a na pasta `documentos` da cache da aplicação, com um nome que não diz nada do documento, e abre-a no programa de PDF do sistema; devolve `{ estado: 200, corpo: null }`. Uma recusa do servidor volta como em `pedir`, com o corpo JSON. Um 200 de outro tipo é `RESPOSTA_INVALIDA`. A pasta `documentos` é esvaziada quando a aplicação arranca, porque tem dados de clientes. A janela não ganha acesso a ficheiros nem a processos.

## Guardar o diagnóstico

`guardar_diagnostico` faz `GET /diagnostico` com as mesmas regras de `pedir`; o caminho é fixo no Rust, e a interface não escolhe o que se descarrega nem onde. Se a resposta for 200 com `application/zip`, grava-a na pasta das Transferências num ficheiro novo, `gestpro-diagnostico-<segundos desde 1970>.zip`, sem nunca substituir um que exista, e devolve `{ estado: 200, corpo: { ficheiro: "<caminho completo>" } }`. Não o abre. Uma escrita que falhe a meio apaga o que criou. Uma recusa do servidor volta como em `pedir`; um 200 de outro tipo é `RESPOSTA_INVALIDA`. O pacote não tem dados pessoais (ver `servidor.md`, «Diagnóstico»), e por isso fica onde o utilizador o encontra para o enviar.

## Guardar os dados

`guardar_exportacao` (`GET /exportacao`, `gestpro-exportacao-<segundos>.zip`) e `guardar_documentos_do_mes` (`GET /faturacao/documentos-do-mes/csv?mes=…`, `gestpro-documentos-<mes>-nao-oficial-<segundos>.csv`) seguem as regras do diagnóstico, com três cuidados, que valem para os três comandos:

- **Gravam à medida que recebem**, sem limite de tamanho: em memória só há um bloco. O pedido pode durar 24 horas, e desiste se o servidor ficar 30 s calado.
- **O ficheiro acaba em `.parte` até estar inteiro.** Uma ligação cortada a meio é `SERVIDOR_INACESSIVEL`, e apaga-se o que se recebeu. Se a aplicação morrer a meio, fica um `.parte`, que não presta.
- **Têm dados pessoais** e não vão cifrados: em Ubuntu e macOS só a conta do utilizador os lê; em Windows valem as permissões da pasta.

## Regras

- O certificado reconhece-se só pelo SHA-256 do SubjectPublicKeyInfo. A cadeia, o nome e a validade não contam, porque é a própria Instalação que o cria. A posse da chave privada é provada no TLS.
- Nunca se aceita sozinho o primeiro certificado visto. É o utilizador que indica a impressão digital, lida no servidor em `impressao-digital.txt` (ver `servidor.md`).
- No caminho (não na consulta) recusam-se `//`, `;` e os códigos de `.`, `/`, `\`, `;` e `%`. Um identificador que os possa ter, como «FT 2026/1», vai na consulta ou no corpo.
- Não se seguem redireccionamentos nem se usa o proxy do sistema.
- Limites: 5 s para ligar, 30 s por pedido, 10 MB por resposta. Não contam para o que se grava nas Transferências.
- O testemunho da sessão vive na memória da interface. O Rust não o guarda nem o regista.
- A ligação guarda-se na pasta local da aplicação, com o segredo do Posto: ver a secção seguinte. `LIGACAO_NAO_GUARDADA` é só para uma mudança de endereço que não se conseguiu gravar, ou para o ficheiro que não se conseguiu trocar depois de confirmar o certificado.

## Posto (fase 2)

- É o Rust que cria o segredo do Posto: 32 bytes aleatórios do sistema, em base64url sem `=` (43 caracteres). Cria-o e guarda-o **antes** do primeiro pedido a um servidor, num ficheiro que só a conta do utilizador lê, na pasta local da aplicação (em Windows, a que não segue um perfil de domínio), e **nunca o entrega à interface**. O servidor só o aceita no Emparelhamento, no primeiro administrador e na recuperação, e guarda o SHA-256. Assim, uma resposta perdida não tranca ninguém: o Posto já tem o segredo.
- Se não o conseguir guardar, a promessa falha com `POSTO_NAO_GUARDADO` e **o pedido não sai**: nenhum código se gasta.
- `definir_ligacao` com a mesma impressão digital mantém o segredo; com outra, cria um novo. O segredo nunca se substitui por o servidor responder `POSTO_NAO_EMPARELHADO`: podia haver um Emparelhamento a caminho.
- Depois disso junta-o a todos os pedidos, incluindo `abrir_pdf` e `guardar_diagnostico`, em `X-GestPro-Posto`.
- `Pedido` ganha `aprovacao?: { utilizador: string; pin: string }`, que o Rust passa aos cabeçalhos `X-GestPro-Aprovador` e `X-GestPro-Aprovacao`. Não a guarda nem a regista.
- A interface não consegue dar cabeçalhos: só estes existem.

## Impressora (fase 2)

O servidor compõe os octetos ESC/POS; o Rust só os entrega. Não conhece talões, vias nem a gaveta.

| Comando | Argumentos | Resultado |
| --- | --- | --- |
| `listar_impressoras` | — | `string[]`: as filas do sistema |
| `obter_impressora` | — | `Impressora` ou `null` |
| `definir_impressora` | `{ impressora: Impressora \| null }` | nada |
| `estado_impressora` | — | `'PRONTA' \| 'SEM_PAPEL' \| 'TAMPA_ABERTA' \| 'INACESSIVEL' \| 'DESCONHECIDO'` |
| `imprimir` | `{ conteudo: string }`, base64, até 1 MB depois de descodificado | `'IMPRESSA' \| 'SEM_CONFIRMACAO'` |

`Impressora`: `{ ligacao: { tipo: 'REDE', endereco: string, porta: number } | { tipo: 'FILA', nome: string }, colunas: 32 | 42 | 48, paginaDeCodigo: { nome: 'windows-1252' | 'IBM00858' | 'IBM860' | 'IBM850', numero: number } }`. É deste Posto e guarda-se na pasta de configuração. A interface envia `colunas` e `paginaDeCodigo` ao servidor em cada pedido de impressão.

| Código de falha | Quando |
| --- | --- |
| `SEM_IMPRESSORA` | Ainda não se escolheu |
| `IMPRESSORA_INVALIDA` | Endereço, porta ou nome de fila que não servem |
| `IMPRESSORA_INACESSIVEL` | Não respondeu, ou a fila não existe. Nada foi enviado |
| `IMPRESSORA_NAO_GUARDADA` | Não se conseguiu gravar a escolha. A anterior continua |
| `SEM_PAPEL`, `TAMPA_ABERTA` | A impressora disse-o antes de se enviar. Nada foi enviado |
| `CONTEUDO_INVALIDO` | Está vazio, não é base64 ou passa de 1 MB |

- **Rede** (TCP, 9100 por omissão): pergunta o estado com `DLE EOT` antes de enviar; sem resposta a isso, envia na mesma. No fim manda `GS r 1`: com resposta em 10 s é `IMPRESSA`, sem ela `SEM_CONFIRMACAO`.
- **Fila do sistema**: Windows pelo spooler, em `RAW`; Ubuntu e macOS por `lp -o raw`, com o nome da fila num argumento próprio e nunca por uma shell. É sempre `SEM_CONFIRMACAO`: a fila só diz que aceitou. O estado de uma fila é `DESCONHECIDO`, ou `INACESSIVEL` se já não existir.
- Se a ligação cair depois de sair o primeiro octeto, é `SEM_CONFIRMACAO`: pode ter saído papel.
- Um trabalho de cada vez. O cliente nunca escreve os octetos num ficheiro nem nos registos. O sistema pode fazê-lo: o CUPS guarda o último trabalho em `/var/spool/cups`, que só o root e o grupo `lp` lêem. O instalador não lhe muda a configuração, porque é de todas as impressoras do computador.
