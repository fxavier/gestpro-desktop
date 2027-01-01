# Renovação da Licença pela internet: lado da Instalação (rascunho)

Destino: secção de `docs/contratos/servidor.md`, ou ficheiro próprio. O contrato HTTP `renovacao-v1.yaml` é da equipa do Licenciador: aqui só está o que precisamos dele e o que fazemos. `licenca-v1.md` não muda.

## O que precisamos do serviço

1. Pedir um desafio: `{ id }` → `{ desafio, validoAte }`. 32 octetos ao acaso, uso único, 5 minutos.
2. Responder: `{ id, revisao, versao, desafio, assinatura }` → `{ licenca?, taxas?, ultimaVersao? }`.

- `assinatura` é Ed25519, com a chave da Instalação, sobre um texto com prefixo próprio, para nunca servir noutro sítio: `gestpro-renovacao-v1`, `id`, `revisao`, `versao` e `desafio`, um por linha, em UTF-8. Cada campo valida-se antes de assinar: nenhum pode ter mudanças de linha.
- **Não vai mais nada**: nem nome, NUIT, Postos, utilizadores ou contagens, nem nos cabeçalhos. `User-Agent` fixo, sem sistema nem nome da máquina.
- O serviço precisa da chave pública da Instalação, que já vai no pedido de licença. **A confirmar com o Licenciador.**
- «Instalação que não existe», «assinatura errada» e «nada de novo» têm a **mesma** resposta, para não servir para descobrir clientes. Por isso não sabemos distingui-las, e o ecrã não finge que sabe.
- `licenca` e `taxas` são os ficheiros tal como se entregam à mão.

## O que fazemos

**A Instalação não confia no canal.** A Licença passa por `LicencaDaInstalacao.importar` e as taxas pela importação normal, com todas as verificações. Um serviço comprometido só consegue não responder. `ultimaVersao` é só informação: não descarrega nem instala nada, e só se aceita na forma `número.número.número`; outra coisa deita-se fora, para ninguém de fora escrever no nosso ecrã.

```sql
CREATE TABLE renovacao (
  unica boolean PRIMARY KEY DEFAULT true CHECK (unica),
  ligada boolean NOT NULL, mudada_por uuid, mudada_em timestamptz,
  tentada_em timestamptz, resultado text CHECK (resultado IN ('RENOVADA', 'NADA_DE_NOVO', 'SEM_LIGACAO', 'RECUSADA')),
  contacto_em timestamptz,                                  -- a última vez que o serviço respondeu
  CHECK ((tentada_em IS NULL) = (resultado IS NULL)));
INSERT INTO renovacao (ligada) VALUES (true);
```

Dono: `licenciamento`. `mudada_por` nulo quer dizer que nunca ninguém mexeu. Ligar e desligar vai para a Auditoria.

| Operação | Permissão | Classe |
| --- | --- | --- |
| `GET /licenca/renovacao` | a de consultar a Licença | CONSULTA |
| `PUT /licenca/renovacao` `{ ligada }` | a de importar a Licença | MANUTENCAO |
| `POST /licenca/renovacao/agora` | a de importar a Licença | MANUTENCAO, `x-transaccao: propria` |

MANUTENCAO porque têm de passar em Leitura, que é quando mais fazem falta.

| Resultado | Quando |
| --- | --- |
| `RENOVADA` | importou-se uma Licença de Revisão maior, ou taxas mais novas |
| `NADA_DE_NOVO` | respondeu sem nada que nos sirva, ou com a mesma Revisão |
| `SEM_LIGACAO` | DNS, TLS, tempo esgotado, 5xx ou 429 |
| `RECUSADA` | o que veio não passou na verificação, ou a resposta não tem a forma do contrato. A Licença actual fica como estava |

A Licença e as taxas importam-se em separado, cada uma na sua transacção: uma recusada não impede a outra. Se uma entrou e a outra não, o resultado é `RECUSADA`, e os registos dizem qual.

## Quando

- Uma vez por dia, a uma hora tirada do `id` (os primeiros 4 octetos do SHA-256, módulo 86 400 segundos), para não irem todas juntas. De hora a hora nos últimos 7 dias da Licença, na Tolerância e na Leitura por Licença terminada. Um computador desligado a essa hora tenta 10 minutos depois de arrancar, se a última tentativa tem mais de um dia.
- Sem nenhuma Licença própria não tenta sozinha: só «Agora».
- Num fio próprio, em `SmartLifecycle`, como a `Vigia`. Pára com o servidor sem esperar pela rede.
- **O pedido à rede faz-se fora de qualquer transacção e sem nenhuma tranca.** Depois toma-se `licenciamento:licenca`, que `importar` já usa. Dois ao mesmo tempo (o relógio e «Agora»): o segundo devolve o resultado do primeiro.
- 10 s para cada passo, 1 MB de resposta (corta-se a ler, não pelo `Content-Length`), sem redireccionamentos. TLS com as autoridades do Java. **[R]** Não usa o proxy do sistema na primeira versão: uma loja com proxy importa à mão.
- Não corre em `EM_PROVA` de uma actualização nem num pacote de teste.

**O endereço fica fixo dentro de cada versão entregue.** É o que não se desfaz: escolher o domínio antes do primeiro pacote ao cliente.

**Ligada por omissão [R]**, com o ecrã a dizer o que envia: «Envia ao nosso serviço o identificador desta Instalação, a revisão da Licença e a versão do programa. Como em qualquer ligação, o serviço vê também o endereço de internet da loja e a hora.»

## Provas

Servidor falso: sem rede, lento, resposta cortada, maior do que 1 MB, redireccionamento, forma errada, Licença de outra Instalação, Revisão menor, igual e repetida, taxas de outra chave. O corpo e os cabeçalhos capturados contêm **só** os campos combinados. Desligada, nenhum pedido sai. Uma venda a decorrer não espera por um serviço que não responde.

## Pedidos ao Licenciador (entrega o dono)

1. A forma exacta dos dois passos e do texto assinado. 2. Uma só resposta para os três casos. 3. De onde vem a chave pública de cada Instalação. 4. O domínio. 5. Limite de pedidos que aceite um por hora.
