# Pista C (operação): C1 avisos, C2 renovação, C3 diagnóstico

Lê primeiro `../comum.md` (com as correcções abaixo) e, no teu worktree, `CLAUDE.md`, `GLOSSARY.md` e, em `docs/contratos/`: `avisos.md`, `renovacao-cliente.md`, `servidor.md` e as operações em `api-v1.yaml`. Os contratos mandam.

- Worktree: `/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/fase3-operacao`. Ramo: `pista/fase3/operacao`. Base: `5961dd8`, o commit entregue da F1, ainda em revisão: se ela mudar, junta-se a mudança.
- Base de dados: `source ../env.sh` e `export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/gestpro_f3_operacao`.
- Nunca `rm -rf` com um caminho feito de variável sem ver primeiro o que lá está. Temporários só no scratchpad.
- Testes do servidor: `../suite.sh <worktree>/servidor --tests '…'`, em lotes curtos, um de cada vez. Confirma que a pasta existe. A suite completa só no CI leve. Cliente por `../pesado.sh`.
- Uma entrega de cada vez. Cada uma acaba com CI leve verde e a sua revisão, antes de começar a seguinte.
- Não lances subagentes. Não uses as skills agentic-sdlc, agentic-engineering nem superpowers:*. Push só para o teu ramo, sem força, sem PR.
- Testes de tempo com relógio controlado, sem esperas verdadeiras. Nenhum teste fabrica estado com INSERT. Vermelho antes de verde.

## Zonas em série: só isto está autorizado, no mesmo commit do código

| Ficheiro | Entrega | Mudança |
|---|---|---|
| `api-v1.yaml` (e o `esquema.d.ts` gerado) | C1 | tirar `x-por-construir` de `listarAvisos` |
| `api-v1.yaml` (e o `esquema.d.ts` gerado) | C2 | tirá-lo de `consultarRenovacao`, `configurarRenovacao` e `renovarAgora` |
| `avisos.md` | C1, C3 | a abertura diz o que ficou feito |
| `renovacao-cliente.md` | C2 | a abertura diz que as três operações estão feitas |
| `servidor.md` | C3 | uma linha sobre o registo filtrado |

Lista-as na entrega. Outra linha qualquer, ou migração, `CodigoErro`, `contratos/`, `api/`, `cliente/src/ligacao/`, CI, dependências e versão: pede-se com o texto exacto.

## C1: avisos

1. `GET /avisos` e as fontes de cópias, licenciamento, núcleo e faturação. Cada fonte com a sua transacção e 2 s.
2. **Não fazes** `ACTUALIZACAO_REPOSTA` nem a fonte `ARRANQUE`: são da A. Nada de uma fonte que não existe, nem `AVISO_INDISPONIVEL` por ela.
3. `RENOVACAO_SEM_CONTACTO` só com a renovação ligada **e** disponível. Até haver domínio não aparece.
4. Os avisos da Licença saem de `Avisos.tsx` no mesmo commit em que vêm do servidor. Nenhum aparece duas vezes nem desaparece: testa com o ADMIN e com o OPERADOR por PIN, antes e depois da mudança.
5. O cliente pede ao entrar e de 15 em 15 minutos. Mas hoje `useLicenca` muda a faixa à hora em que a Licença acaba, e importar uma Licença tira-a logo: isso não pode piorar. O que muda a situação (importar a Licença, decidir as séries, fazer uma cópia, verificar) volta a pedir os avisos.
6. Se o pedido falhar, diz-se, com «Tentar novamente», como hoje.
7. **Início (`Area.tsx`), decidido pelo coordenador: ninguém perde um aviso que hoje vê.**
   - Quem tem `core_tenancy:configurar` vê os do servidor, e o Início deixa de lhe mostrar os equivalentes (cópias, integridade). A numeração por confirmar vem do servidor para todos.
   - Quem não tem e hoje os vê no Início (cópias: `core_tenancy:ver` e sem PIN; integridade: a condição de `useVeIntegridade`) continua a vê-los lá, com a condição de hoje mais «não tem `configurar`». O texto diz-lhe que avise o administrador, se ainda não o disser.
   - `GET /avisos` continua a dar os de administração só a quem tem `configurar`. O contrato não muda.
   - Ficam como estão, para quem hoje os vê, também o ADMIN, os casos sem código no contrato: séries só com datas futuras (`RELOGIO_ADIANTADO`), verificação que não acabou, verificação com mais de quatro dias, código de recuperação por guardar, última cópia falhada ainda sem atraso, e destino das cópias que agora não se consegue usar. Hoje o Início junta todos os das cópias numa só frase: para o ADMIN, essa frase só aparece quando o motivo não é um que o servidor já avisa.
   - Teste por papel, antes e depois: ADMIN, GESTOR, FINANCEIRO, OPERADOR por palavra-passe, OPERADOR por PIN e LEITURA. Cada um vê cada aviso exactamente uma vez, ou nenhuma se hoje já não o via.
8. **O filtro em Leitura.** `PermissoesEfectivas` tira permissões aos módulos em Leitura. Prova com teste, pela API, que o ADMIN continua a receber os avisos de administração com a Instalação em Leitura, sem Licença e com o relógio recuado. Se falhar, pára e diz, com a correcção que propões.

Provas: cada aviso com um teste que o provoca por código de produção e outro que o faz desaparecer. Com todos provocados e uma fonte a falhar, um OPERADOR por PIN recebe só os que param a venda. Uma fonte lenta não atrasa as outras para lá dos 2 s.

## C2: renovação

- Sai só: id da Instalação, Revisão, versão, desafio e assinatura. Prova-se lendo o que o servidor falso recebeu, octeto a octeto, com linha do pedido e cabeçalhos.
- Sem domínio não há nenhum pedido à rede, **nem de nomes** (DNS).
- Importação automática na Auditoria com autor nulo, na mesma transacção. Um erro a meio não deixa meia importação.
- Um serviço lento ou parado não prende vendas nem o fecho do servidor.
- O resto das provas está em `renovacao-cliente.md`. `HttpClient` do Java, sem dependência nova.

## C3: diagnóstico com o servidor parado

- O registo filtrado, ligado no logback e não no Spring, e a leitura do que entra no zip.
- Nem palavras-passe, nem testemunhos, nem nomes ou NUIT de clientes. O teste planta antes valores conhecidos e procura-os em todo o zip.
- É da A, não tua: o comando `gestpro-instalacao diagnostico` e o `%e` em `log_line_prefix`. Diz na entrega o que a A tem de chamar.

## Relatório de cada entrega

Feito, com vermelho e verde de cada ponto; linhas em série mudadas; o que ficou por provar; commit e execução do CI leve.
