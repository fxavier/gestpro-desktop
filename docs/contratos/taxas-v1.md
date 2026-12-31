# Contrato do pacote de taxas, versão 1

Partilhado pelo servidor GestPro, que verifica, e pelo Licenciador, que emite. Uma alteração incompatível é uma versão nova, não uma edição deste ficheiro.

Os casos em [`vectores/taxas-v1.json`](vectores/taxas-v1.json) fazem parte do contrato.

## Ficheiro

Um ficheiro de texto com extensão `.taxas`, com um JWS como o da licença: mesma forma, mesmo tamanho máximo, mesma assinatura Ed25519 e as mesmas regras de base64url e de espaços nas pontas (ver [`licenca-v1.md`](licenca-v1.md)). O cabeçalho é exactamente este, só com o `kid` a variar:

```
{"alg":"Ed25519","kid":"<kid>","typ":"gestpro-taxas+jws"}
```

**A chave é outra.** As públicas das taxas estão embebidas à parte das chaves das licenças, e nenhuma serve para as duas coisas. O pacote não diz respeito a nenhum cliente: serve em qualquer Instalação.

## Conteúdo

JSON em UTF-8. Todos os campos são obrigatórios; os desconhecidos ignoram-se.

| Campo | Tipo | Regra |
| --- | --- | --- |
| `versao` | inteiro | `1` |
| `numero` | inteiro ≥ 1 | cresce a cada pacote. As taxas que vêm com o programa contam como 0 |
| `emitidoEm` | instante | RFC 3339, em UTC com `Z` |
| `iva` | lista | a tabela inteira, incluindo as taxas que já acabaram. Não pode ser vazia |
| `irps`, `inss` | lista | guardam-se sem se interpretar. Vazias nesta versão |

Cada linha de `iva`:

| Campo | Tipo | Regra |
| --- | --- | --- |
| `categoria` | texto | `NORMAL`, `REDUZIDA` ou `ISENTA` |
| `taxa` | texto | fracção com ponto, até 6 casas: `0.16`. Em `ISENTA` é `0`; nas outras, maior do que 0 e menor do que 1 |
| `desde` | dia | `AAAA-MM-DD`, dia de Maputo, incluído |
| `ate` | dia ou `null` | último dia em que vale, incluído. `null`: sem fim marcado |

Em cada categoria os períodos não se sobrepõem.

## Verificação ao importar

Por esta ordem; a primeira falha decide o código. Ou entra tudo, ou nada.

| # | Regra | Código |
| --- | --- | --- |
| 1 | Três partes, tamanho e base64url válidos | `TAXAS_ILEGIVEIS` |
| 2 | Cabeçalho igual ao esperado para uma chave de taxas conhecida | `CHAVE_DESCONHECIDA` |
| 3 | Assinatura válida | `ASSINATURA_INVALIDA` |
| 4 | `versao` = 1 | `VERSAO_NAO_SUPORTADA` |
| 5 | Campos presentes e com a forma das tabelas, sem sobreposições | `TAXAS_ILEGIVEIS` |
| 6 | `numero` ≥ o do último pacote aplicado | `PACOTE_ANTERIOR` |
| 7 | Se `numero` é o do último aplicado, o JWS é idêntico | `PACOTE_EM_CONFLITO` |
| 8 | Contém todas as linhas que a Instalação já tem: mesma `categoria`, `taxa` e `desde`. Só `ate` pode mudar | `TAXAS_INCOMPLETAS` |
| 9 | Aviso, não recusa: conta os documentos afectados | nenhum |

Voltar a importar o mesmo ficheiro tem sucesso e não altera nada. Importa-se também com a Instalação em Leitura.

## Documentos afectados

Um pacote pode chegar depois da data da lei, quando já se facturou com a taxa antiga. Entra na mesma, e nenhum documento se altera: os fiscais são imutáveis. A resposta diz quantos ficaram afectados, a Auditoria da importação guarda esse número, e `GET /taxas/documentos-afectados` lista-os.

Um documento está afectado se tiver uma linha com uma taxa que a tabela não tem em vigor, em nenhuma categoria, no dia de Maputo da data dele. As notas de crédito não contam: levam a taxa da fatura que corrigem, mesmo depois de ela acabar.

Não se grava sinal nenhum: calcula-se com a tabela em uso. Se um pacote posterior voltar a prolongar a taxa, o sinal desaparece sozinho.

A lista diz a taxa usada e a que vigorava na mesma categoria. A linha do documento guarda a taxa e não a categoria: se a taxa for de mais de uma categoria na tabela, ou se a categoria não tiver nenhuma nesse dia, a que vigorava não se indica.

Se é preciso corrigir estes documentos, e como, confirma-se com o contabilista. O programa não propõe nem faz correcções.

## Como chega

Nesta fase chega só por ficheiro. A internet vem com a renovação online.

## Mudar uma taxa

Um pacote que passa a taxa normal de 16% para 17% a 1 de Janeiro fecha a linha antiga em 31 de Dezembro e acrescenta outra da mesma categoria. O produto guarda a categoria, por isso não se altera.

## Chaves

As privadas de produção vivem fora deste repositório e do produto. Os vectores foram assinados por chaves efémeras, que não foram guardadas.
