# Renovação da Licença pela internet: lado da Instalação

Estão feitas só a tabela `renovacao` (V31), o autor nulo (V32) e a porta das taxas, `contratos.ImportacaoDeTaxas`; as três operações estão em `api-v1.yaml` com `x-por-construir`. **[R]**: recomendação nossa. O contrato HTTP `renovacao-v1.yaml` é da equipa do Licenciador: aqui só está o que precisamos dele e o que fazemos. `licenca-v1.md` não muda.

## O que precisamos do serviço

1. Pedir um desafio: `{ id }` → `{ desafio, validoAte }`. 32 octetos ao acaso, uso único, 5 minutos.
2. Responder: `{ id, revisao, versao, desafio, assinatura }` → `{ licenca?, taxas?, ultimaVersao? }`.

- `assinatura` é Ed25519, com a chave da Instalação, sobre um texto com prefixo próprio, para nunca servir noutro sítio: `gestpro-renovacao-v1`, `id`, `revisao`, `versao` e `desafio`, um por linha, em UTF-8. Cada campo valida-se antes de assinar: nenhum pode ter mudanças de linha.
- Sem Licença própria, que só acontece com «Agora», `revisao` é `0`, no pedido e no texto assinado: nenhuma Licença tem essa Revisão.
- **Não vai mais nada**: nem nome, NUIT, Postos, utilizadores ou contagens, nem nos cabeçalhos. `User-Agent` fixo, sem sistema nem nome da máquina.
- O serviço precisa da chave pública da Instalação, que já vai no pedido de licença. **A confirmar com o Licenciador.**
- «Instalação que não existe», «assinatura errada» e «nada de novo» têm a **mesma** resposta, para não servir para descobrir clientes. Por isso não sabemos distingui-las, e o ecrã não finge que sabe.
- `licenca` e `taxas` são os ficheiros tal como se entregam à mão.

## O que fazemos

**A Instalação não confia no canal.** A Licença passa por `LicencaDaInstalacao.importar` e as taxas pela importação normal, com todas as verificações. Um serviço comprometido só consegue não responder. `ultimaVersao` é só informação: não descarrega nem instala nada, e só se aceita na forma `número.número.número`; outra coisa deita-se fora, para ninguém de fora escrever no nosso ecrã.

```sql
CREATE TABLE renovacao (
  unica boolean PRIMARY KEY DEFAULT true CHECK (unica),
  ligada boolean NOT NULL, mudada_por uuid, mudada_em timestamptz NOT NULL,
  tentada_em timestamptz, resultado text CHECK (resultado IN ('RENOVADA', 'NADA_DE_NOVO', 'SEM_LIGACAO', 'RECUSADA')),
  contacto_em timestamptz,                                  -- a última vez que o serviço respondeu
  CHECK ((tentada_em IS NULL) = (resultado IS NULL)));
INSERT INTO renovacao (ligada, mudada_em) VALUES (true, now());
```

Dono: `licenciamento`. `mudada_por` nulo quer dizer que nunca ninguém mexeu, e então `mudada_em` é o primeiro arranque com esta função: é de lá que `RENOVACAO_SEM_CONTACTO` conta enquanto o serviço não responder depois disso (`avisos.md`). Ligar e desligar vai para a Auditoria.

| Operação | Permissão | Classe |
| --- | --- | --- |
| `GET /licenca/renovacao` | a de consultar a Licença: nenhuma, basta a sessão | CONSULTA |
| `PUT /licenca/renovacao` `{ ligada }` | a de importar a Licença (`core_tenancy:configurar`) | MANUTENCAO |
| `POST /licenca/renovacao/agora` | a de importar a Licença | MANUTENCAO, `x-transaccao: propria` |

MANUTENCAO porque têm de passar em Leitura, que é quando mais fazem falta.

- As três respondem com a situação: `ligada`, `disponivel`, e da última tentativa `tentadaEm`, `resultado` e `contactoEm`. `agora` espera pelo fim e devolve-a já com o resultado: `SEM_LIGACAO` é uma resposta 200, e não uma recusa.
- `disponivel` é falso num pacote de teste e numa versão que não traga o endereço do serviço. **O endereço ainda não está escolhido**, e sem ele nenhuma versão pede nada.
- `agora` com a renovação desligada ou sem serviço recusa-se com `RENOVACAO_INDISPONIVEL`: desligada, nenhum pedido sai, nem a pedido.
- `ultimaVersao` vem só se o serviço a disse desde o último arranque: não se grava.

| Resultado | Quando |
| --- | --- |
| `RENOVADA` | importou-se uma Licença de Revisão maior, ou taxas mais novas |
| `NADA_DE_NOVO` | respondeu sem nada que nos sirva, ou com a mesma Revisão |
| `SEM_LIGACAO` | DNS, TLS, tempo esgotado, 5xx ou 429 |
| `RECUSADA` | o que veio não passou na verificação, ou a resposta não tem a forma do contrato. A Licença actual fica como estava |

A Licença e as taxas importam-se em separado, cada uma na sua transacção: uma recusada não impede a outra. Se uma entrou e a outra não, o resultado é `RECUSADA`, e os registos dizem qual.

**O rasto.** Cada importação que mude alguma coisa fica na Auditoria, na mesma transacção, com os mesmos dados da importação à mão: `IMPORTAR` em `licenca_revisao` e em `pacote_taxas`. Hoje quem audita a da Licença é o endpoint `importarLicenca`, e não `LicencaDaInstalacao.importar`: a renovação não passa por ele, e tem de a registar ela. O que não muda nada não se regista, senão havia uma linha por dia.

**O autor.** Com «Agora», é quem o pediu. Na automática é **nulo**, que quer dizer «o próprio Servidor, na renovação automática»: não se inventa um utilizador, nem se atribui a quem ligou a renovação. A base só aceita nulo na auditoria dessas duas importações (V32), e em `pacote_taxas.aplicado_por`. O ecrã mostra «Renovação automática».

## Quando

- Uma vez por dia, a uma hora tirada do `id` (os primeiros 4 octetos do SHA-256, módulo 86 400 segundos), para não irem todas juntas. De hora a hora nos últimos 7 dias da Licença, na Tolerância e na Leitura por Licença terminada. Um computador desligado a essa hora tenta 10 minutos depois de arrancar, se a última tentativa tem mais de um dia.
- Sem nenhuma Licença própria não tenta sozinha: só «Agora».
- Num fio próprio, em `SmartLifecycle`, como a `Vigia`. Pára com o servidor sem esperar pela rede.
- **O pedido à rede faz-se fora de qualquer transacção e sem nenhuma tranca.** Depois toma-se `licenciamento:licenca`, que `importar` já usa. Dois ao mesmo tempo (o relógio e «Agora»): o segundo devolve o resultado do primeiro.
- 10 s para cada passo, 1 MB de resposta (corta-se a ler, não pelo `Content-Length`), sem redireccionamentos. TLS com as autoridades do Java. **[R]** Não usa o proxy do sistema na primeira versão: uma loja com proxy importa à mão.
- Não corre em `EM_PROVA` de uma actualização nem num pacote de teste.

**O endereço fica fixo dentro de cada versão entregue.** É o que não se desfaz. **Por decidir, pelo dono do produto:** o domínio, antes do primeiro pacote ao cliente.

**Ligada por omissão [R]**, com o ecrã a dizer o que envia: «Envia ao nosso serviço o identificador desta Instalação, a revisão da Licença e a versão do programa. Como em qualquer ligação, o serviço vê também o endereço de internet da loja e a hora.»

## Provas

Servidor falso: sem rede, lento, resposta cortada, maior do que 1 MB, redireccionamento, forma errada, Licença de outra Instalação, Revisão menor, igual e repetida, taxas de outra chave. O corpo e os cabeçalhos capturados contêm **só** os campos combinados. Desligada, nenhum pedido sai. Uma venda a decorrer não espera por um serviço que não responde.

## Pedidos ao Licenciador (entrega o dono)

1. A forma exacta dos dois passos e do texto assinado. 2. Uma só resposta para os três casos. 3. De onde vem a chave pública de cada Instalação. 4. O domínio. 5. Limite de pedidos que aceite um por hora. 6. Aceitar `revisao` = `0` de uma Instalação que ainda não tem Licença, e devolver a que houver para ela. 7. Avisar antes de emitir, para a mesma Instalação, uma Revisão de `tipo` diferente da anterior (`licenca-v1.md`, «Tipo da licença»).
