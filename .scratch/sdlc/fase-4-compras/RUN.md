# RUN: fase 4, Compras (frente F4, só preparação)

Orquestrador: `orq-compras`. Base: c103b99 (`origin/fase-2/integracao`). Início: 2027-01-01.
Âmbito: rever `regras/compras.md`, cenário de paridade e contratos em rascunho. **Sem código do produto.** A implementação espera que a fase 2 feche, e a integração espera pela pista B da fase 3.

## Pistas
| Pista | Agente | Ramo | Pasta | Base | Estado |
| --- | --- | --- | --- | --- | --- |
| Revisão de `compras.md` | rev-regras-compras (opus, só lê) | — | — | c103b99 | a correr |
| Cenário de paridade | exec-paridade-compras (opus) | pista/fase4/paridade-compras | .claude/worktrees/fase4-paridade | c103b99 | a correr |
| Contratos em rascunho | orq-compras | fase-2/planos | fase-4-compras/contratos/ | — | a escrever |
