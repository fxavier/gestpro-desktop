# Pista B, entrega B2: ecrãs dos períodos

Lê primeiro `../comum.md` (regras, com as correcções abaixo) e, no teu worktree, `CLAUDE.md`, `GLOSSARY.md`, `docs/contratos/periodos.md` e as operações `/contabilidade/periodos*` de `docs/contratos/api-v1.yaml`, com os seus esquemas. Os contratos mandam.

- Worktree: `/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/fase3-periodos-ecras`. Ramo: `pista/fase3/periodos-ecras`. Base: `1f11ab0`, que já tem o servidor feito (em revisão).
- Escreves só em `cliente/src/**`, menos `cliente/src/api/`, `cliente/src/ligacao/`; e em `cliente/e2e/` se for preciso para a prova. Nada no servidor, em `docs/contratos/`, na CI nem nas dependências: se precisares, devolve o pedido com o texto exacto.
- `pnpm install --frozen-lockfile`, `pnpm lint`, `pnpm test`, `pnpm build` em `cliente/`, com Node 24. Passa `test` e `build` por `../pesado.sh`. Não compiles Tauri nem corras a suite do servidor.
- Não lances subagentes. Não uses as skills agentic-sdlc, agentic-engineering nem superpowers:*.

## O que fazes

Um ecrã com a lista dos meses e o detalhe de cada um, no estilo e com os componentes que já cá estão (`comum.tsx`, `Contabilidade.tsx`, `Integridade.tsx`, `Exportacao.tsx`, `DocumentosDoMes.tsx`). Entra no menu ao lado do Balancete.

1. **Lista:** mês, estado, e se está declarado. Um mês saltado aparece como fechado, com a razão por extenso. O contrato só lista meses com movimento ou apuramento, mas um mês sem movimento também existe: tem de se poder abrir.
2. **Detalhe:** apuramento com as linhas e a declaração, fecho com o balancete gravado, última reabertura, e quem fez cada coisa e quando.
3. **Apurar, estornar, declarar, fechar, reabrir**, e descarregar o mapa em CSV pelo caminho que as outras descargas já usam.
4. **Impedimentos** por extenso, um a um, com o que fazer e a ligação ao ecrã certo quando quem está a ver lá pode entrar. Os do detalhe e os que vierem na recusa `PERIODO_COM_IMPEDIMENTOS`. `INTEGRIDADE_POR_VERIFICAR` oferece fazer a verificação. `INTEGRIDADE_FALHADA`: só quem tem `financas:periodo:reabrir` pode aceitar, com motivo.
5. **Antes de fechar**, quem confirma lê que o fecho não tem custo das vendas e que falta o IVA das compras, e responde se há facturas em papel por registar.
6. «IVA liquidado nas vendas», nunca «a pagar». O saldo diz por extenso se é a favor do Estado ou da empresa. O aviso «não é o ficheiro oficial» fica junto da exportação dos documentos do mês, se a mostrares aqui.

## Regras

- Cada acção só aparece a quem tem a permissão do contrato. Em Leitura, consulta-se e exporta-se, e as acções seguem o que os outros ecrãs já fazem nesse estado. Por PIN, nada disto.
- O `id` do fecho é escolhido uma vez e repete-se se a resposta se perder: uma nova tentativa do mesmo fecho leva o mesmo `id`. Vê como os outros ecrãs o fazem (`emissao.tsx`).
- Estornar, declarar, fechar e reabrir pedem confirmação. Declarar é definitivo: di-lo.
- Depois de cada acção as consultas afectadas actualizam-se, também quando o servidor recusa.
- Acessibilidade como nos ecrãs existentes: títulos, rótulos, foco, `role`.
- Textos em português europeu, com os termos do `GLOSSARY.md`. Um termo que falte lá: propõe-no no relatório.

## Provas

Vitest com o `Simulador`, um teste com nome claro para: cada acção e a recusa mais provável dela; cada impedimento; o que cada permissão mostra e esconde; Leitura; mês saltado; mês sem movimento; o mesmo `id` depois de uma falha de rede; `integridadeAceite` enviado só quando foi aceite. Vermelho antes de verde.

Se `cliente/e2e/janela.mjs` permitir juntar um percurso curto pela API (apurar e fechar um mês), diz como; não o faças se obrigar a mexer no relógio do servidor real.

## Commits

Pequenos, verdes, em português, com a linha de co-autoria de `comum.md`. Push só para `origin pista/fase3/periodos-ecras`, sem força. Não abras PR. Indica a execução do CI leve; não fiques à espera dela.
