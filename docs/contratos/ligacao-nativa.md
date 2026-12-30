# Contrato entre a interface e a ligação nativa

Os tipos estão em `cliente/src/ligacao/contrato.ts` e o adaptador que chama os comandos em `cliente/src/ligacao/tauri.ts`; os dois só mudam na thread principal. A interface recebe uma `LigacaoNativa` e nos testes usa outra, sobre o servidor simulado. O Rust regista quatro comandos Tauri com os mesmos campos:

| Comando | Argumentos | Resultado |
| --- | --- | --- |
| `pedir` | `{ pedido: Pedido }` | `Resposta` |
| `abrir_pdf` | `{ caminho: string, testemunho: string }` | `Resposta` |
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
| `PEDIDO_RECUSADO` | O caminho sai de `/api/v1` ou o método não é permitido |
| `DOCUMENTO_NAO_ABERTO` | O PDF chegou, mas não se conseguiu gravar ou abrir |
| `LIGACAO_NAO_GUARDADA` | O certificado foi confirmado, mas não se conseguiu gravar a ligação no disco. A anterior, se havia, continua |

## Abrir um PDF

`abrir_pdf` faz um `GET` com as mesmas regras de `pedir`. Se a resposta for 200 com `application/pdf`, grava-a na pasta `documentos` da cache da aplicação, com um nome que não diz nada do documento, e abre-a no programa de PDF do sistema; devolve `{ estado: 200, corpo: null }`. Uma recusa do servidor volta como em `pedir`, com o corpo JSON. Um 200 de outro tipo é `RESPOSTA_INVALIDA`. A pasta `documentos` é esvaziada quando a aplicação arranca, porque tem dados de clientes. A janela não ganha acesso a ficheiros nem a processos.

## Regras

- O certificado reconhece-se só pelo SHA-256 do SubjectPublicKeyInfo. A cadeia, o nome e a validade não contam, porque é a própria Instalação que o cria. A posse da chave privada é provada no TLS.
- Nunca se aceita sozinho o primeiro certificado visto. É o utilizador que indica a impressão digital, lida no servidor em `impressao-digital.txt` (ver `servidor.md`).
- No caminho (não na consulta) recusam-se `//`, `;` e os códigos de `.`, `/`, `\`, `;` e `%`. Um identificador que os possa ter, como «FT 2026/1», vai na consulta ou no corpo.
- Não se seguem redireccionamentos nem se usa o proxy do sistema.
- Limites: 5 s para ligar, 30 s por pedido, 10 MB por resposta.
- O testemunho da sessão vive na memória da interface. O Rust não o guarda nem o regista.
- A ligação guarda-se na pasta de configuração da aplicação. Não é secreta.
