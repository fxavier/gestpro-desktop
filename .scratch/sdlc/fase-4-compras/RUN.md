# RUN: fase 4, Compras (frente F4, só preparação)

Orquestrador: `orq-compras`. Base: c103b99. Início: 2027-01-01. **Sem código do produto.** A implementação espera que a fase 2 feche; a integração, pela pista B da fase 3.

| Pista | Agente | Ramo e pasta | Estado |
| --- | --- | --- | --- |
| Regras (`regras/compras.md`) | revisor ae6e91c23b8c4ff4b | fase-2/planos | fechada: revista contra o gespro e corrigida (d361672) |
| Contratos (`contratos/`) | revisor a93633e02581668ad | fase-2/planos | volta 1 CHANGES NEEDED, corrigida em 69dd1aa; **volta 2 a correr, sem veredicto** |
| Cenário de paridade | executor ac695f5b10e4a48fd, revisor a2c59c6b03f3b7106 | pista/fase4/paridade-compras, `.claude/worktrees/fase4-paridade` | 144e17f e d118d0c provados pelo executor; volta 1 CHANGES NEEDED; **correcções a meio, por gravar em commit, sem push** |

## Retomar
1. Ler o veredicto da volta 2 dos contratos e corrigir.
2. Receber o executor do cenário (9 correcções), ver as provas, mandar rever (volta 2), e só então push do ramo para o CI leve. `gerar.novo.sh` e `gerar.so-compras.sh` são temporários e não entram em commit.
3. Pedir ao coordenador a alteração de `paridade/gerar.sh`: copiar `compras.test.ts` e `bancada-compras.ts` e juntar `compras` aos dois ciclos.

## Decisões
- 1 a 9 da secção 7: aceites pelo utilizador. A 9 falta confirmar com o contabilista.
- 10 a 15 (`contratos/compras.md`, secção 9): por responder.
