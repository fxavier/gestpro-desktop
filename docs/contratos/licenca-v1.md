# Contrato da licença, versão 1

Partilhado pelo servidor GestPro, que verifica, e pelo Licenciador, que emite. Uma alteração incompatível é uma versão nova, não uma edição deste ficheiro.

Os casos em [`vectores/licenca-v1.json`](vectores/licenca-v1.json) fazem parte do contrato: as duas implementações têm de dar os resultados lá indicados.

## Ficheiro

Um ficheiro de texto com extensão `.lic` (licença) ou `.desbloqueio`, com um único JWS em serialização compacta (RFC 7515): `cabeçalho.conteúdo.assinatura`, em base64url sem preenchimento. Espaços e mudanças de linha nas pontas ignoram-se. Máximo: 16 384 caracteres.

A assinatura é Ed25519 (RFC 8032) sobre os octetos ASCII de `cabeçalho.conteúdo`.

## Cabeçalho

Exactamente estes octetos UTF-8, sem espaços e por esta ordem, só com o `kid` a variar:

```
{"alg":"Ed25519","kid":"<kid>","typ":"gestpro-licenca+jws"}
{"alg":"Ed25519","kid":"<kid>","typ":"gestpro-desbloqueio+jws"}
```

O verificador compara o texto inteiro com o esperado para cada chave que conhece; não interpreta o JSON. Isto fecha a troca de algoritmo e de tipo. `kid`: `[a-z0-9-]{1,32}`. O produto traz duas chaves públicas embebidas, para se poder substituir uma sem reinstalar. Nada fora do pacote as altera.

## Conteúdo da licença

JSON em UTF-8. Instantes em RFC 3339, sempre em UTC com `Z`.

| Campo | Tipo | Regra |
| --- | --- | --- |
| `versao` | inteiro | `1` |
| `licencaId` | UUID | identifica esta emissão |
| `revisao` | inteiro ≥ 1 | cresce a cada emissão para a mesma Instalação |
| `tipo` | texto | `PRODUCAO` ou `DEMONSTRACAO`. Decide se a base é de ensaio: ver «Tipo da licença» |
| `edicao` | texto | Informativo. **Nenhuma decisão o usa** |
| `periodicidade` | texto | `SEMESTRAL` ou `ANUAL`. Informativo: quem manda é `validaAte` |
| `cliente` | objecto | `nome` e `nuit` (9 algarismos) |
| `instalacao` | objecto | `id` e `chavePublica` (Ed25519, SubjectPublicKeyInfo em base64 com preenchimento) |
| `modulos` | lista de textos | códigos do catálogo, sem `NUCLEO`, que está sempre incluído |
| `limites` | objecto | `utilizadores`, `postos` e `armazens`: inteiro ≥ 1, ou `null` para «sem limite» |
| `emitidaEm` | instante | |
| `validaAte` | instante | **obrigatório**: não há licenças perpétuas |

Todos são obrigatórios. Campos desconhecidos ignoram-se. Um código de módulo desconhecido não invalida a licença, mas não dá direito a nada: pode ser um módulo posterior a esta versão do servidor.

Códigos: `FATURACAO`, `INVENTARIO`, `ATIVOS`, `CAIXA`, `VENDAS_POS`, `COMPRAS`, `SERVICOS`, `TESOURARIA`, `RH`, `PROJETOS`, `PRODUCAO`, `TRANSPORTE`, `TICKETS`, `ANALYTICS`.

O Licenciador recusa emitir com dependências em falta (`VENDAS_POS` → `CAIXA`, `FATURACAO`, `INVENTARIO`; `ATIVOS`, `COMPRAS`, `PRODUCAO` → `INVENTARIO`). O servidor não recusa: o cálculo do estado já deixa inactivo um módulo sem as suas dependências.

## Verificação ao importar

Por esta ordem; a primeira falha decide o código:

| # | Regra | Código |
| --- | --- | --- |
| 1 | Três partes, tamanho e base64url válidos | `LICENCA_ILEGIVEL` |
| 2 | Cabeçalho igual ao esperado para uma chave conhecida | `CHAVE_DESCONHECIDA` |
| 3 | Assinatura válida; uma vazia ou de tamanho errado também é inválida, não ilegível | `ASSINATURA_INVALIDA` |
| 4 | `versao` = 1 | `VERSAO_NAO_SUPORTADA` |
| 5 | `validaAte` presente | `SEM_VALIDADE` |
| 6 | Restantes campos presentes e com a forma da tabela | `LICENCA_ILEGIVEL` |
| 7 | `instalacao.id` e `instalacao.chavePublica` iguais aos desta Instalação | `OUTRA_INSTALACAO` |
| 8 | `revisao` ≥ maior Revisão já aplicada **nesta Instalação** (`instalacao.id`) | `REVISAO_INFERIOR` |
| 9 | Se `revisao` = maior já aplicada, o JWS é idêntico | `REVISAO_EM_CONFLITO` |

Voltar a importar o mesmo ficheiro tem sucesso: repõe-no se tiver sido apagado e não altera mais nada. Uma licença já expirada importa-se: a situação calcula-se a seguir. A maior Revisão fica na base de dados, e não só no ficheiro.

## Situação da licença

Calcula-se a cada pedido, nunca se grava. «Agora» é o mais recente de dois instantes: a hora do servidor e o último instante visto (ver Relógio). Atrasar o relógio não ressuscita uma licença expirada.

| Situação | Quando |
| --- | --- |
| `VALIDA` | agora ≤ `validaAte` |
| `TOLERANCIA` | `validaAte` < agora ≤ `validaAte` + 15 × 24 h |
| `LEITURA` | depois disso, ou sem licença verificável |

Em `VALIDA` e `TOLERANCIA` o direito é a lista `modulos`. Em `LEITURA` não há direito a nenhum módulo além do Núcleo, e a Instalação inteira só consulta. A falta do ficheiro dá `LEITURA` de imediato, sem Tolerância.

O ficheiro guardado volta a ser verificado (regras 1 a 9) no arranque e sempre que muda.

## Tipo da licença

Uma base fica de ensaio, ou normal, com a primeira série que abre ou a primeira factura em papel que regista, pelo `tipo` da licença; mais do que ele mandam as séries abertas do Registo externo que já deram números. **Não volta a mudar.** As regras completas estão em [`servidor.md`](servidor.md), «Séries de ensaio» e «Marca de ensaio».

- Com `DEMONSTRACAO`, todos os números que o servidor dá começam por `ENS-` e os documentos dizem «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO».
- Depois disso, uma licença do outro tipo importa-se na mesma, e pode consultar-se e exportar-se. Emitir, registar facturas em papel e encerrar séries recusa-se com `NATUREZA_DIFERENTE`.
- Para passar do ensaio ao trabalho a sério é preciso outra Instalação, com base e pasta de dados novas, e por isso outra licença. Uma base nova na mesma pasta volta a ficar de ensaio pelo Registo externo, se o ensaio tiver lá séries abertas que já deram números. O Licenciador avisa antes de emitir, para a mesma Instalação, uma Revisão de tipo diferente da anterior.

O ficheiro, a verificação ao importar e os vectores não mudam com isto.

## Relógio

O servidor guarda o último instante visto, que nunca recua sozinho. `emitidaEm` de uma licença aceite também conta como instante visto. Com o relógio mais de **5 minutos** atrás dele, a emissão é recusada (`RELOGIO_RECUADO`). O resto depende da situação da licença, calculada com o último instante visto; consultar e exportar nunca param.

Se o relógio tiver estado errado no futuro, para lá da validade e da Tolerância, a Instalação fica em `LEITURA` mesmo depois de o acertar. Um ficheiro de desbloqueio, que se importa em Leitura, repõe a situação sem reiniciar.

## Conteúdo do desbloqueio

Para quando o próprio último instante visto está errado, por exemplo depois de um relógio em 2035.

| Campo | Tipo | Regra |
| --- | --- | --- |
| `versao` | inteiro | `1` |
| `desbloqueioId` | UUID | serve uma só vez: `DESBLOQUEIO_JA_USADO` |
| `instalacao` | objecto | como na licença |
| `instante` | instante | novo último instante visto |
| `emitidoEm` | instante | |

Regras 1 a 4, 6 e 7 da licença, com os mesmos códigos, e depois `DESBLOQUEIO_JA_USADO`. Só altera o último instante visto: não toca na licença nem na Revisão.

## Pedido de licença

O que a Instalação dá ao cliente para enviar (`GET /api/v1/instalacao`). Não é secreto nem assinado:

```json
{ "versao": 1, "id": "GP-7F3K-92QX", "chavePublica": "MCowBQYDK2VwAyEA..." }
```

`id`: `GP-` e dois grupos de quatro caracteres de `23456789ABCDEFGHJKLMNPQRSTUVWXYZ`, sem `I`, `O`, `0` nem `1`, para se ler ao telefone. O servidor calcula-o da chave pública: os primeiros 40 bits do SHA-256 do SubjectPublicKeyInfo, em oito grupos de 5 bits, do mais para o menos significativo, cada um a indexar esse alfabeto. Quem verifica compara o `id` e a chave tal como vêm, sem o recalcular; nos vectores não corresponde à chave.

## Chaves

As privadas de produção vivem fora deste repositório e do produto. Os vectores foram assinados por uma chave efémera, que não foi guardada: servem para verificar, não para assinar casos novos.
