# Pista F, entrega F1: séries e marca de ensaio

Lê primeiro `../comum.md` (regras, com as correcções abaixo) e, no teu worktree, `CLAUDE.md`, `GLOSSARY.md` e, em `docs/contratos/`: `servidor.md` (parágrafo «Séries de ensaio» e secção «Marca de ensaio», e a parte da reposição e do Registo externo), `exportacao.md`, `instalacao.md` («A Licença das provas»), `licenca-v1.md` (só para ler: não se toca) e `GET /saude` em `api-v1.yaml`. Os contratos mandam.

- Worktree: `/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/fase3-ensaio`. Ramo: `pista/fase3/ensaio`. Base: `d808f96`, aprovada, com a matriz ainda a correr.
- Base de dados: `source ../env.sh` e `export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/gestpro_f3_ensaio`.
- Testes do servidor: `../suite.sh <worktree>/servidor --tests '…'`. Confirma que a pasta existe: com um caminho errado corre a suite completa. **Nunca a suite completa nesta máquina**: corre no CI leve, com o teu push. Cliente: `test` e `build` por `../pesado.sh`.
- Não lances subagentes. Não uses as skills agentic-sdlc, agentic-engineering nem superpowers:*.

## O que fazes

Tudo o que os contratos dão «por fazer» nestes dois temas, porque entra junto na mesma versão:

1. Quem abre a primeira série da base escreve em `natureza`, pelo tipo da Licença, na mesma transacção; a primeira factura em papel numa base sem séries também. `ENS-` em todos os tipos numa base de ensaio. `NATUREZA_DIFERENTE` e `LICENCA_EM_FALTA` nos casos do contrato. A regra do Registo externo com séries abertas, em `ENCERRAR` e `CONTINUAR`. `TipoDaLicenca` implementada pelo licenciamento, sem ciclo entre módulos.
2. A marca em todos os sítios da tabela do contrato: PDF guardado (dentro do ficheiro, todas as folhas, título), talão, resumo de caixa, CSV dos documentos do mês, `LEIA-ME.txt` da exportação, faixa em todos os ecrãs.
3. `ensaio` em `GET /saude`, e o cliente a lê-lo, também antes da sessão.
4. As Licenças das provas: `instaladores/provar.mjs`, `carga/carga.mjs` e a prova `cliente/e2e/`, se usar `DEMONSTRACAO`. Só chaves efémeras, nunca guardadas.

O mapa do IVA (`GET /contabilidade/periodos/{mes}/iva/mapa`) está noutro ramo e ainda não está na tua base: não o procures. A marca dele faz-se quando a pista B se integrar. Escreve a marca num só sítio, para ele a poder usar.

## Zonas em série: não tocas, pedes

- **Migração.** A que grava `false` nas bases sem linha em `natureza` que já tenham alguma série ou factura foi pedida ao coordenador. Faz tudo o resto sem ela, e diz que provas ficam à espera dela.
- `api-v1.yaml`, `CodigoErro`, `docs/contratos/`, `GLOSSARY.md`, `api/` do ponto único, `cliente/src/api/`, `cliente/src/ligacao/`, `cliente/src-tauri/`, CI, dependências e o número da versão (o contrato diz que sobe a menor): devolve o pedido com o texto exacto. Os esquemas e os códigos que precisas já lá devem estar: confirma.

Diz à parte se alteraste `Series`, `SeriesNaBase` ou `RegistoDeSeries`: a frente de Compras trabalha em cima deles. Se a ordem das trancas mudar, mesmo que pouco, pára e pergunta.

## Provas

Todas as que os dois textos pedem, uma por teste com nome claro. E ainda:
- duas primeiras emissões ao mesmo tempo numa base vazia: uma só linha em `natureza`, sem impasse;
- uma primeira emissão que falha não deixa a natureza fixada;
- numa base normal nenhum octeto muda: PDF e talões de referência iguais, e as referências não se alteram;
- a marca lê-se mesmo no PDF: extrai o texto de cada folha e confere que as três marcas não se sobrepõem. Gera também uma imagem e olha para ela; guarda-a fora do repositório.

Vermelho antes de verde. Nenhum teste fabrica o estado com `INSERT`: chega-se lá por código de produção.

## Commits

Pequenos, verdes, em português, com a linha de co-autoria de `comum.md`. Nenhum commit pode deixar uma base de ensaio a emitir sem marca: a marca entra antes de quem escreve em `natureza`, ou no mesmo commit. Push só para `origin pista/fase3/ensaio`, sem força. Não abras PR. Indica a execução do CI leve; não fiques à espera dela.
